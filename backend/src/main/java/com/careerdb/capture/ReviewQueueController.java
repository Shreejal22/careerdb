package com.careerdb.capture;

import com.careerdb.auth.UserPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/applications/review")
public class ReviewQueueController {

    private final ReviewQueueService reviewQueueService;

    public ReviewQueueController(ReviewQueueService reviewQueueService) {
        this.reviewQueueService = reviewQueueService;
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> getReviewQueue(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(reviewQueueService.getPendingItems(requireUser(principal)));
    }

    @PostMapping("/{id}/resolve")
    public ResponseEntity<Void> resolveReviewItem(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody ResolveReviewRequest body
    ) {
        reviewQueueService.resolveItem(
                requireUser(principal),
                id,
                body.outcome(),
                body.applicationId(),
                body.companyName(),
                body.roleName()
        );
        return ResponseEntity.noContent().build();
    }

    private static UUID requireUser(UserPrincipal principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return principal.id();
    }

    public record ResolveReviewRequest(
            @NotBlank String outcome,
            UUID applicationId,
            String companyName,
            String roleName
    ) {}
}
