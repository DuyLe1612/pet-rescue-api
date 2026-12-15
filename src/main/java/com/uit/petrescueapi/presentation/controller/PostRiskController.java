package com.uit.petrescueapi.presentation.controller;

import com.uit.petrescueapi.application.dto.scam.PostRiskDto;
import com.uit.petrescueapi.application.dto.scam.ScamReviewRequestDto;
import com.uit.petrescueapi.application.dto.scam.ScamRiskMetricsDto;
import com.uit.petrescueapi.application.port.command.ScamRiskCommandPort;
import com.uit.petrescueapi.domain.valueobject.ScamRiskLevel;
import com.uit.petrescueapi.presentation.dto.ApiResponse;
import com.uit.petrescueapi.presentation.dto.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.UUID;

/**
 * Admin review of posts that may be scams. The system only flags; an admin clears the flag or
 * confirms the scam (the post is then removed and its author told).
 */
@RestController
@RequestMapping("/api/v1/admin/posts")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@io.swagger.v3.oas.annotations.tags.Tag(name = "Scam review", description = "Posts flagged as possible scams, with evidence")
public class PostRiskController {

    private final ScamRiskCommandPort scamRisk;

    @GetMapping("/risk")
    @Operation(summary = "Flagged posts, highest risk first",
            description = "levels defaults to MEDIUM,HIGH. reviewed=false (default) is the queue of undecided posts; true lists past decisions.")
    public ResponseEntity<ApiResponse<PageResponse<PostRiskDto>>> list(@RequestParam(required = false) Set<ScamRiskLevel> levels,
                                                               @RequestParam(defaultValue = "false") boolean reviewed,
                                                               @RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "20") int size) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100));
        return ResponseEntity.ok(ApiResponse.ok(PageResponse.from(scamRisk.list(levels, reviewed, pageable))));
    }

    @GetMapping("/risk/metrics")
    @Operation(summary = "Posts per risk level, signals seen, and how often admins agreed with a flag")
    public ResponseEntity<ApiResponse<ScamRiskMetricsDto>> metrics() {
        return ResponseEntity.ok(ApiResponse.ok(scamRisk.metrics()));
    }

    @GetMapping("/{id}/risk")
    @Operation(summary = "Risk of one post with every signal and its evidence")
    public ResponseEntity<ApiResponse<PostRiskDto>> get(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.ok(scamRisk.get(id)));
    }

    @PostMapping("/{id}/risk/reassess")
    @Operation(summary = "Compute the risk again from the current post, AI reading, photos and author")
    public ResponseEntity<ApiResponse<PostRiskDto>> reassess(@PathVariable UUID id) {
        scamRisk.assess(id);
        return ResponseEntity.ok(ApiResponse.ok(scamRisk.get(id)));
    }

    @PatchMapping("/{id}/risk")
    @Operation(summary = "Decide on a flagged post",
            description = "CLEARED: not a scam, the reader notice is hidden. CONFIRMED: the post is removed and the author notified.")
    public ResponseEntity<ApiResponse<PostRiskDto>> review(@PathVariable UUID id,
                                                           @Valid @RequestBody ScamReviewRequestDto body,
                                                           Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.ok(scamRisk.review(id, body, UUID.fromString(authentication.getName()))));
    }
}
