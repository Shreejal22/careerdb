package com.careerdb.capture;

import com.careerdb.ai.LlmClientService;
import com.careerdb.capture.GmailApiClient.GmailMessageContent;
import com.careerdb.capture.GmailApiClient.GmailMessageMetadata;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Three-stage email signal classifier:
 * Stage 0: metadata sender/subject pre-filter before inspecting bodies or calling LLM.
 * Stage 1: deterministic rules for known ATS domains and unmistakable hiring templates.
 * Stage 2: PII-stripped LLM classification fallback returning structured JSON.
 */
@Service
public class EmailClassifierService {

    private static final Set<String> NON_JOB_DOMAINS = Set.of(
            "zomato.com", "swiggy.in", "amazon.in", "amazon.com", "flipkart.com",
            "uber.com", "netflix.com", "spotify.com", "bookmyshow.com", "irctc.co.in"
    );

    private static final Set<String> ATS_DOMAINS = Set.of(
            "greenhouse.io", "lever.co", "myworkdayjobs.com", "ashbyhq.com",
            "smartrecruiters.com", "icims.com", "jobvite.com", "bamboohr.com",
            "linkedin.com", "naukri.com", "indeed.com", "wellfound.com", "rippling.com"
    );

    private static final Pattern STAGE0_SKIP_SUBJECT = Pattern.compile(
            "\\b(otp|one[- ]time password|verification code|invoice|receipt|order #|delivery|newsletter|digest|statement)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern STAGE0_JOB_KEYWORDS = Pattern.compile(
            "\\b(application|applied|candidate|interview|offer|shortlisted|recruiter|hiring|position|role|opportunity|career|assessment)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern INTERVIEW_PATTERN = Pattern.compile(
            "\\b(interview invitation|schedule (?:an?|your) interview|invite you to interview|technical round|coding round|hiring manager call|interview slot)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern OFFER_PATTERN = Pattern.compile(
            "\\b(offer of employment|pleased to offer|job offer|formal offer letter|compensation package)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern REJECTION_PATTERN = Pattern.compile(
            "\\b(unfortunately|not moving forward|decided not to proceed|other candidates|regret to inform|not been selected|will not be advancing)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern ACKNOWLEDGED_PATTERN = Pattern.compile(
            "\\b(thank you for applying|we have received your application|application has been received|received your resume|confirming receipt of your application)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern APPLIED_PATTERN = Pattern.compile(
            "\\b(your application (?:to|for) .+ was submitted|successfully applied|application confirmation)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern COMPANY_AFTER_PREP = Pattern.compile(
            "(?i:appl(?:ying|ication)\\s+(?:to|at|for)|interview\\s+(?:with|at)|offer\\s+from|role\\s+at)\\s+([A-Z][A-Za-z0-9&.' -]{1,45}?)(?:\\s+(?:for|was|team|careers|hiring|recruiting)|[,.!\\n]|$)"
    );

    private static final Pattern ROLE_FOR_PREP = Pattern.compile(
            "(?:position of|role of|for the|for)\\s+([A-Za-z0-9/+ .-]{3,50}?)\\s+(?:role|position|at|with|was|\\(|$|\\.)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern EMAIL_PII = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE_PII = Pattern.compile("(?:\\+?\\d{1,3}[\\s-]?)?(?:\\d[\\s-]?){8,12}");
    private static final Pattern URL_QUERY_PII = Pattern.compile("(https?://[^\\s?]+)\\?[^\\s]+");

    private final LlmClientService llmClientService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public EmailClassifierService(LlmClientService llmClientService) {
        this.llmClientService = llmClientService;
    }

    /**
     * Stage 0: Fast sender/subject check before fetching email bodies or calling the LLM.
     */
    public boolean passesStage0MetadataFilter(GmailMessageMetadata meta) {
        String domain = meta.senderDomain() == null ? "" : meta.senderDomain().toLowerCase(Locale.ROOT);
        String subject = meta.subject() == null ? "" : meta.subject();
        if (NON_JOB_DOMAINS.stream().anyMatch(domain::endsWith)) {
            return false;
        }
        if (STAGE0_SKIP_SUBJECT.matcher(subject).find()) {
            return false;
        }
        if (ATS_DOMAINS.stream().anyMatch(domain::endsWith)) {
            return true;
        }
        return STAGE0_JOB_KEYWORDS.matcher(subject).find();
    }

    /**
     * Stage 1 + Stage 2 classification. Never persists raw body/subject.
     */
    public ClassifiedSignal classify(GmailMessageContent msg) {
        String combined = (safe(msg.subject()) + "\n" + safe(msg.bodyText())).trim();
        Optional<ClassifiedSignal> stage1 = classifyDeterministic(msg.senderDomain(), msg.subject(), combined);
        if (stage1.isPresent()) {
            return stage1.get();
        }
        return classifyWithPiiStrippedLlm(msg.senderDomain(), msg.subject(), msg.bodyText())
                .orElse(new ClassifiedSignal(
                        "other",
                        extractCompanyHint(msg.senderDomain(), msg.subject(), combined),
                        extractRoleHint(msg.subject(), combined),
                        0.35
                ));
    }

    Optional<ClassifiedSignal> classifyDeterministic(String senderDomain, String subject, String combined) {
        boolean knownAts = senderDomain != null
                && ATS_DOMAINS.stream().anyMatch(d -> senderDomain.toLowerCase(Locale.ROOT).endsWith(d));
        double boost = knownAts ? 0.05 : 0.0;

        String company = extractCompanyHint(senderDomain, subject, combined);
        String role = extractRoleHint(subject, combined);

        if (OFFER_PATTERN.matcher(combined).find()) {
            return Optional.of(new ClassifiedSignal("offer", company, role, Math.min(0.98, 0.90 + boost)));
        }
        if (INTERVIEW_PATTERN.matcher(combined).find()) {
            return Optional.of(new ClassifiedSignal("interview_invite", company, role, Math.min(0.98, 0.89 + boost)));
        }
        if (REJECTION_PATTERN.matcher(combined).find()) {
            return Optional.of(new ClassifiedSignal("rejection", company, role, Math.min(0.96, 0.88 + boost)));
        }
        if (ACKNOWLEDGED_PATTERN.matcher(combined).find()) {
            return Optional.of(new ClassifiedSignal("acknowledged", company, role, Math.min(0.95, 0.87 + boost)));
        }
        if (APPLIED_PATTERN.matcher(combined).find()) {
            return Optional.of(new ClassifiedSignal("applied_confirmation", company, role, Math.min(0.93, 0.85 + boost)));
        }
        return Optional.empty();
    }

    private Optional<ClassifiedSignal> classifyWithPiiStrippedLlm(String senderDomain, String subject, String body) {
        String redactedSubject = stripPii(safe(subject));
        String fullRedacted = stripPii(safe(body));
        String redactedBody = fullRedacted.length() > 1200 ? fullRedacted.substring(0, 1200) : fullRedacted;

        String systemPrompt = """
                You classify job-application emails into JSON only. Never include prose or markdown fences.
                Allowed signalType values: applied_confirmation, acknowledged, rejection, interview_invite, offer, other.
                Return strictly: {"signalType":"...","companyName":"...","roleTitle":"...","confidence":0.0}
                """;
        String userPrompt = "Sender domain: " + safe(senderDomain)
                + "\nSubject: " + redactedSubject
                + "\nBody excerpt: " + redactedBody;

        return llmClientService.generateText(
                "email_signal_v1",
                senderDomain + "|" + redactedSubject + "|" + redactedBody.hashCode(),
                systemPrompt,
                userPrompt
        ).flatMap(res -> parseLlmJson(res.content(), senderDomain, redactedSubject, redactedBody));
    }

    private Optional<ClassifiedSignal> parseLlmJson(String raw, String domain, String subject, String body) {
        try {
            int start = raw.indexOf('{');
            int end = raw.lastIndexOf('}');
            if (start < 0 || end <= start) {
                return Optional.empty();
            }
            JsonNode node = objectMapper.readTree(raw.substring(start, end + 1));
            String type = node.path("signalType").asText("other").trim().toLowerCase(Locale.ROOT);
            if (!Set.of("applied_confirmation", "acknowledged", "rejection", "interview_invite", "offer", "other").contains(type)) {
                type = "other";
            }
            String company = node.path("companyName").asText("").trim();
            if (company.isBlank()) {
                company = extractCompanyHint(domain, subject, body);
            }
            String role = node.path("roleTitle").asText("").trim();
            if (role.isBlank()) {
                role = extractRoleHint(subject, body);
            }
            double conf = Math.max(0.0, Math.min(1.0, node.path("confidence").asDouble(0.60)));
            return Optional.of(new ClassifiedSignal(type, company, role, conf));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    static String stripPii(String input) {
        String noEmails = EMAIL_PII.matcher(input).replaceAll("[EMAIL]");
        String noUrls = URL_QUERY_PII.matcher(noEmails).replaceAll("$1");
        return PHONE_PII.matcher(noUrls).replaceAll("[PHONE]");
    }

    private static String extractCompanyHint(String senderDomain, String subject, String combined) {
        Matcher m = COMPANY_AFTER_PREP.matcher(subject + "\n" + combined);
        if (m.find()) {
            String candidate = m.group(1).replaceAll("\\s+(team|careers|hiring|recruiting).*$", "").trim();
            if (!candidate.isBlank() && candidate.length() <= 45) {
                return candidate;
            }
        }
        if (senderDomain != null && !senderDomain.isBlank()
                && ATS_DOMAINS.stream().noneMatch(d -> senderDomain.toLowerCase(Locale.ROOT).endsWith(d))) {
            String label = senderDomain.split("\\.")[0];
            if (!label.isBlank()) {
                return Character.toUpperCase(label.charAt(0)) + label.substring(1);
            }
        }
        return "";
    }

    private static String extractRoleHint(String subject, String combined) {
        Matcher m = ROLE_FOR_PREP.matcher(subject + "\n" + combined);
        if (m.find()) {
            return m.group(1).trim();
        }
        return "";
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    public record ClassifiedSignal(String signalType, String companyName, String roleTitle, double confidence) {}
}
