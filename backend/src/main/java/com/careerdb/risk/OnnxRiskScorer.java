package com.careerdb.risk;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.Map;

/**
 * Loads the offline-trained scikit-learn TF-IDF + LogisticRegression ONNX model
 * and runs deterministic in-process inference via Microsoft ONNX Runtime.
 */
@Service
public class OnnxRiskScorer {

    private final OrtEnvironment environment;
    private final OrtSession session;
    private final String inputName;
    private final String modelVersion;

    public OnnxRiskScorer(
            ResourceLoader resourceLoader,
            @Value("${careerdb.risk.onnx-resource:classpath:models/listing_risk_v1.onnx}") String onnxResourcePath,
            @Value("${careerdb.risk.model-version:listing-risk-v1}") String modelVersion
    ) {
        this.modelVersion = modelVersion;
        try {
            Resource resource = resourceLoader.getResource(onnxResourcePath);
            byte[] modelBytes;
            try (InputStream is = resource.getInputStream()) {
                modelBytes = is.readAllBytes();
            }
            this.environment = OrtEnvironment.getEnvironment();
            this.session = environment.createSession(modelBytes, new OrtSession.SessionOptions());
            this.inputName = session.getInputNames().iterator().next();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to initialize ONNX risk model from " + onnxResourcePath, ex);
        }
    }

    public String getModelVersion() {
        return modelVersion;
    }

    /**
     * Returns probability of high-risk class in [0.0, 1.0].
     */
    public double scoreProbability(String listingText) {
        String safeText = listingText == null ? "" : listingText.trim();
        try (OnnxTensor inputTensor = OnnxTensor.createTensor(environment, new String[][]{{safeText}});
             OrtSession.Result result = session.run(Map.of(inputName, inputTensor))) {
            Object probValue = result.get(1).getValue();
            if (probValue instanceof float[][] probs && probs.length > 0 && probs[0].length >= 2) {
                return Math.max(0.0, Math.min(1.0, probs[0][1]));
            }
            if (probValue instanceof double[][] dProbs && dProbs.length > 0 && dProbs[0].length >= 2) {
                return Math.max(0.0, Math.min(1.0, dProbs[0][1]));
            }
            throw new IllegalStateException("Unexpected ONNX probability tensor type: "
                    + (probValue != null ? probValue.getClass().getName() : "null"));
        } catch (Exception ex) {
            throw new IllegalStateException("ONNX inference failed", ex);
        }
    }

    @PreDestroy
    public void close() {
        try {
            session.close();
        } catch (Exception ignored) {
        }
    }
}
