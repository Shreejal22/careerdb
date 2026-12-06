package com.careerdb.trajectory;

import com.careerdb.trajectory.dto.TrajectoryDtos.EvaluationResponse;
import com.careerdb.trajectory.dto.TrajectoryDtos.PredictRequest;
import com.careerdb.trajectory.dto.TrajectoryDtos.PredictResponse;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@RestController
@RequestMapping({"/api/trajectory", "/trajectory"})
public class TrajectoryController {

    private final TrajectoryService trajectoryService;

    public TrajectoryController(TrajectoryService trajectoryService) {
        this.trajectoryService = trajectoryService;
    }

    /**
     * Spec Section 10: POST /api/trajectory/predict with roleId and optional industry.
     */
    @PostMapping("/predict")
    public PredictResponse predictPost(@Valid @RequestBody PredictRequest request) {
        int limit = request.limit() != null ? request.limit() : 3;
        return trajectoryService.predictNextRoles(request.roleId(), request.industry(), limit);
    }

    /**
     * Query-by-name endpoint supporting GET /api/trajectory/predict?currentRole=...&industry=...
     */
    @GetMapping("/predict")
    public PredictResponse predictGet(
            @RequestParam String currentRole,
            @RequestParam(required = false) String industry,
            @RequestParam(defaultValue = "3") int limit
    ) {
        return trajectoryService.predictNextRolesByName(currentRole, industry, limit);
    }

    @GetMapping("/evaluation")
    public EvaluationResponse evaluate(
            @RequestParam(defaultValue = "2023-01-01")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate splitDate
    ) {
        return trajectoryService.evaluateTimeSplit(splitDate);
    }
}
