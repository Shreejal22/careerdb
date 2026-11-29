package com.careerdb.analytics;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    public AnalyticsController(AnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @GetMapping("/companies/{companyId}/headcount")
    public List<Map<String, Object>> getHeadcount(@PathVariable UUID companyId) {
        return analyticsService.getHeadcount(companyId);
    }

    @GetMapping("/companies/{companyId}/hires-exits")
    public List<Map<String, Object>> getHiresExits(@PathVariable UUID companyId) {
        return analyticsService.getHiresExits(companyId);
    }

    @GetMapping("/companies/{companyId}/alumni-flow")
    public List<Map<String, Object>> getAlumniFlow(@PathVariable UUID companyId) {
        return analyticsService.getAlumniFlow(companyId);
    }

    @GetMapping("/companies/{companyId}/tenure-boomerang")
    public Map<String, Object> getTenureAndBoomerang(@PathVariable UUID companyId) {
        return analyticsService.getTenureAndBoomerang(companyId);
    }
}