package com.careerdb.search;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping({"/api/search", "/search"})
public class SearchController {

    private final SearchService searchService;

    public SearchController(SearchService searchService) {
        this.searchService = searchService;
    }

    @GetMapping
    public List<Map<String, Object>> search(
            @RequestParam String q,
            @RequestParam(defaultValue = "company") String type
    ) {
        String normalizedType = type.trim().toLowerCase(Locale.ROOT);
        return switch (normalizedType) {
            case "company" -> searchService.searchCompanies(q);
            case "role" -> searchService.searchRoles(q);
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported search type: " + type + ". Expected 'company' or 'role'."
            );
        };
    }

    @GetMapping("/companies")
    public List<Map<String, Object>> searchCompanies(@RequestParam String q) {
        return searchService.searchCompanies(q);
    }

    @GetMapping("/roles")
    public List<Map<String, Object>> searchRoles(@RequestParam String q) {
        return searchService.searchRoles(q);
    }
}