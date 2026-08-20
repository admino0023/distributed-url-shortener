package com.shortener.controller;

import com.shortener.dto.AnalyticsResponse;
import com.shortener.entity.User;
import com.shortener.service.AnalyticsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/analytics")
@RequiredArgsConstructor
@Tag(name = "Analytics", description = "Per-URL click analytics: totals, unique visitors, browser/OS/device/country/referrer breakdowns")
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    @GetMapping("/{code}")
    @Operation(summary = "Get analytics for a short URL", description = "Owner-only. Returns totals plus breakdowns by browser, OS, device, country, referrer, and a daily time series.")
    public ResponseEntity<AnalyticsResponse> getAnalytics(
            @PathVariable String code,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(analyticsService.getAnalytics(code, user.getId()));
    }
}
