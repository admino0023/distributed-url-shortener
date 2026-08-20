package com.shortener.dto;

import java.util.List;
import java.util.Map;

public record AnalyticsResponse(
        String shortCode,
        long totalClicks,
        long uniqueVisitors,
        Map<String, Long> clicksByBrowser,
        Map<String, Long> clicksByOs,
        Map<String, Long> clicksByDevice,
        Map<String, Long> clicksByCountry,
        Map<String, Long> clicksByReferrer,
        List<TimeSeriesPoint> clicksOverTime
) {
    public record TimeSeriesPoint(String date, long clicks) {
    }
}
