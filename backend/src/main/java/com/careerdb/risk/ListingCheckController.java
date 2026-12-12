package com.careerdb.risk;

import com.careerdb.auth.UserPrincipal;
import com.careerdb.risk.ListingCheckService.ListingCheckResult;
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
@RequestMapping("/api/listings")
public class ListingCheckController {

    private final ListingCheckService listingCheckService;

    public ListingCheckController(ListingCheckService listingCheckService) {
        this.listingCheckService = listingCheckService;
    }

    @PostMapping("/check")
    public ResponseEntity<ListingCheckResult> checkListing(
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody CheckListingRequest body
    ) {
        UUID userId = requireUser(principal);
        return ResponseEntity.ok(listingCheckService.checkListing(
                userId,
                body.listingText(),
                body.companyName(),
                body.contactEmail(),
                body.applyUrl()
        ));
    }

    @GetMapping("/history")
    public ResponseEntity<List<Map<String, Object>>> getHistory(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(listingCheckService.getHistory(requireUser(principal)));
    }

    private static UUID requireUser(UserPrincipal principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return principal.id();
    }

    public record CheckListingRequest(
            @NotBlank String listingText,
            String companyName,
            String contactEmail,
            String applyUrl
    ) {}
}
