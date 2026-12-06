package com.careerdb.analytics;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping({"/api/compare", "/compare"})
public class ComparisonController {

    private final CompanyComparisonService comparisonService;

    public ComparisonController(CompanyComparisonService comparisonService) {
        this.comparisonService = comparisonService;
    }

    @GetMapping
    public Map<String, Object> compare(
            @RequestParam UUID a,
            @RequestParam UUID b
    ) {
        return comparisonService.compareCompanies(a, b);
    }
}
