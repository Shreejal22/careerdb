package com.careerdb.trajectory.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

public final class TrajectoryDtos {

    private TrajectoryDtos() {}

    public record PredictRequest(
            @NotNull UUID roleId,
            String industry,
            @Min(1) @Max(10) Integer limit
    ) {}

    public record NextRolePrediction(
            UUID roleId,
            String roleName,
            String family,
            int level,
            long transitionCount,
            double probability,
            double probabilityPercent
    ) {}

    public record PredictResponse(
            UUID currentRoleId,
            String currentRoleName,
            String currentFamily,
            int currentLevel,
            String requestedIndustry,
            String backoffLevel,
            long sampleSize,
            boolean suppressed,
            List<NextRolePrediction> predictions,
            String explanation,
            String explanationSource,
            boolean groundedCheckPassed
    ) {}

    public record EvaluationResponse(
            String splitDate,
            long trainTransitions,
            long testTransitions,
            double top1Accuracy,
            double top3Accuracy,
            double baselineTop1Accuracy,
            double baselineTop3Accuracy,
            String baselineRoleName
    ) {}
}
