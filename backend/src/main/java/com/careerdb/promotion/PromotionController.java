package com.careerdb.promotion;

import com.careerdb.promotion.PromotionService.PromotionBenchmarkResponse;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
public class PromotionController {

    private final PromotionService promotionService;

    public PromotionController(PromotionService promotionService) {
        this.promotionService = promotionService;
    }

    @GetMapping({
            "/api/companies/{id}/promotion",
            "/companies/{id}/promotion",
            "/api/analytics/companies/{id}/promotion",
            "/analytics/companies/{id}/promotion"
    })
    public PromotionBenchmarkResponse getPromotionBenchmark(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "1") int fromLevel,
            @RequestParam(defaultValue = "3") int toLevel
    ) {
        return promotionService.getPromotionBenchmark(id, fromLevel, toLevel);
    }
}
