package com.careerdb.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Provider-agnostic Spring AI wrapper with llm_cache lookup, bounded timeout, and graceful fallback.
 */
@Service
public class LlmClientService {

    private static final Logger log = LoggerFactory.getLogger(LlmClientService.class);
    private static final long DEFAULT_TIMEOUT_SECONDS = 5L;
    private static final long COOLDOWN_MILLIS = 30_000L;

    private final ChatClient chatClient;
    private final JdbcTemplate jdbcTemplate;
    private final String modelName;
    private volatile long cooldownUntilMs = 0L;

    public LlmClientService(
            ObjectProvider<ChatClient.Builder> chatClientBuilderProvider,
            JdbcTemplate jdbcTemplate,
            @Value("${spring.ai.ollama.chat.model:llama3.2}") String modelName
    ) {
        ChatClient.Builder builder = chatClientBuilderProvider.getIfAvailable();
        this.chatClient = builder != null ? builder.build() : null;
        this.jdbcTemplate = jdbcTemplate;
        this.modelName = modelName;
    }

    public boolean isAvailable() {
        return chatClient != null;
    }

    public String getModelName() {
        return modelName;
    }

    /**
     * Generates a text completion using llm_cache first, then Spring AI ChatClient with a bounded timeout.
     */
    public Optional<LlmCallResult> generateText(String task, String normalizedInput, String systemPrompt, String userPrompt) {
        String key = sha256(task + ":" + normalizedInput);
        Optional<String> cached = readCache(key);
        if (cached.isPresent()) {
            log.info("LLM cache hit for task={} key={}", task, key.substring(0, 12));
            return Optional.of(new LlmCallResult(cached.get(), modelName, true, 0L));
        }

        if (chatClient == null || System.currentTimeMillis() < cooldownUntilMs) {
            return Optional.empty();
        }

        long start = System.currentTimeMillis();
        try {
            String response = CompletableFuture.supplyAsync(() ->
                    chatClient.prompt()
                            .system(systemPrompt)
                            .user(userPrompt)
                            .call()
                            .content()
            ).get(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            long latency = System.currentTimeMillis() - start;
            if (response != null && !response.isBlank()) {
                writeCache(key, response.trim(), modelName);
                log.info("LLM call succeeded task={} model={} latencyMs={}", task, modelName, latency);
                return Optional.of(new LlmCallResult(response.trim(), modelName, false, latency));
            }
            return Optional.empty();
        } catch (Exception ex) {
            long latency = System.currentTimeMillis() - start;
            if (isConnectionRefused(ex)) {
                cooldownUntilMs = System.currentTimeMillis() + COOLDOWN_MILLIS;
            }
            log.warn("LLM call unavailable/failed task={} model={} latencyMs={} reason={}",
                    task, modelName, latency, ex.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Executes a tool-calling prompt against fixed validated tool beans (no caching on live queries).
     */
    public Optional<LlmCallResult> callWithTools(String systemPrompt, String userPrompt, Object... toolBeans) {
        if (chatClient == null || System.currentTimeMillis() < cooldownUntilMs) {
            return Optional.empty();
        }

        long start = System.currentTimeMillis();
        try {
            String response = CompletableFuture.supplyAsync(() ->
                    chatClient.prompt()
                            .system(systemPrompt)
                            .user(userPrompt)
                            .tools(toolBeans)
                            .call()
                            .content()
            ).get(15L, TimeUnit.SECONDS);

            long latency = System.currentTimeMillis() - start;
            if (response != null && !response.isBlank()) {
                log.info("LLM tool-call succeeded model={} latencyMs={}", modelName, latency);
                return Optional.of(new LlmCallResult(response.trim(), modelName, false, latency));
            }
            return Optional.empty();
        } catch (Exception ex) {
            long latency = System.currentTimeMillis() - start;
            if (isConnectionRefused(ex)) {
                cooldownUntilMs = System.currentTimeMillis() + COOLDOWN_MILLIS;
            }
            log.warn("LLM tool-call failed model={} latencyMs={} reason={}", modelName, latency, ex.getMessage());
            return Optional.empty();
        }
    }

    private static boolean isConnectionRefused(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof java.net.ConnectException) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private Optional<String> readCache(String key) {
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT response_json->>'text' AS text FROM llm_cache WHERE cache_key = ?",
                    key
            );
            if (!rows.isEmpty() && rows.get(0).get("text") != null) {
                return Optional.of(rows.get(0).get("text").toString());
            }
        } catch (Exception ex) {
            log.debug("Skipping llm_cache read: {}", ex.getMessage());
        }
        return Optional.empty();
    }

    private void writeCache(String key, String text, String model) {
        try {
            jdbcTemplate.update(
                    """
                    INSERT INTO llm_cache (cache_key, response_json, model)
                    VALUES (?, jsonb_build_object('text', ?), ?)
                    ON CONFLICT (cache_key) DO UPDATE SET response_json = EXCLUDED.response_json, model = EXCLUDED.model
                    """,
                    key, text, model
            );
        } catch (RuntimeException ex) {
            log.debug("Skipping llm_cache write: {}", ex.getMessage());
        }
    }

    private static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public record LlmCallResult(String content, String model, boolean fromCache, long latencyMs) {}
}
