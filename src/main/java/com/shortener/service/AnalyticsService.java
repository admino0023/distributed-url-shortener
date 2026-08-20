package com.shortener.service;

import com.shortener.dto.AnalyticsResponse;
import com.shortener.entity.ClickEvent;
import com.shortener.entity.ShortUrl;
import com.shortener.exception.ResourceNotFoundException;
import com.shortener.repository.ClickEventRepository;
import com.shortener.repository.ShortUrlRepository;
import com.shortener.util.GeoIpMockService;
import com.shortener.util.SnowflakeIdGenerator;
import com.shortener.util.UserAgentParser;
import com.shortener.util.VisitorHasher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class AnalyticsService {

    private final ShortUrlRepository shortUrlRepository;
    private final ClickEventRepository clickEventRepository;
    private final SnowflakeIdGenerator idGenerator;
    private final UserAgentParser userAgentParser;
    private final GeoIpMockService geoIpMockService;
    private final VisitorHasher visitorHasher;

    /**
     * Runs on the "analyticsExecutor" pool (see CacheConfig), off the
     * redirect request thread. Failures here are logged and swallowed - a
     * lost analytics event is acceptable; a slowed-down or failed redirect
     * because analytics persistence hiccupped is not.
     */
    @Async("analyticsExecutor")
    @Transactional
    public void recordClick(String shortCode, String ipAddress, String userAgent, String referrer) {
        try {
            ShortUrl shortUrl = shortUrlRepository.findByShortCode(shortCode).orElse(null);
            if (shortUrl == null) {
                return; // race with a delete between cache hit and this async write; safe to drop
            }

            UserAgentParser.ParsedAgent agent = userAgentParser.parse(userAgent);

            ClickEvent event = ClickEvent.builder()
                    .id(idGenerator.nextId())
                    .shortUrlId(shortUrl.getId())
                    .visitorHash(visitorHasher.hash(ipAddress, userAgent))
                    .browser(agent.browser())
                    .os(agent.os())
                    .device(agent.device())
                    .country(geoIpMockService.resolveCountry(ipAddress))
                    .referrer(truncateReferrer(referrer))
                    .build();

            clickEventRepository.save(event);

            // Atomic UPDATE ... SET click_count = click_count + 1, no lost updates
            // even with many nodes incrementing the same row concurrently.
            shortUrlRepository.incrementClickCount(shortUrl.getId(), 1);

        } catch (Exception e) {
            log.warn("Failed to record click for shortCode={}: {}", shortCode, e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public AnalyticsResponse getAnalytics(String shortCode, Long requestingUserId) {
        ShortUrl shortUrl = shortUrlRepository.findByShortCode(shortCode)
                .orElseThrow(() -> new ResourceNotFoundException("Short URL not found: " + shortCode));

        // Analytics are only visible to the owner (anonymous URLs have no owner,
        // so their analytics are effectively unreachable via this endpoint,
        // which is an acceptable, simple default).
        if (shortUrl.getUserId() == null || !shortUrl.getUserId().equals(requestingUserId)) {
            throw new ResourceNotFoundException("Short URL not found: " + shortCode);
        }

        List<ClickEvent> events = clickEventRepository.findByShortUrlId(shortUrl.getId());

        long totalClicks = events.size();
        long uniqueVisitors = events.stream().map(ClickEvent::getVisitorHash).distinct().count();

        Map<String, Long> byBrowser = groupCount(events, ClickEvent::getBrowser);
        Map<String, Long> byOs = groupCount(events, ClickEvent::getOs);
        Map<String, Long> byDevice = groupCount(events, ClickEvent::getDevice);
        Map<String, Long> byCountry = groupCount(events, ClickEvent::getCountry);
        Map<String, Long> byReferrer = groupCount(events, e ->
                e.getReferrer() == null || e.getReferrer().isBlank() ? "Direct" : e.getReferrer());

        DateTimeFormatter dayFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);
        Map<String, Long> byDay = new LinkedHashMap<>();
        events.stream()
                .sorted((a, b) -> a.getClickedAt().compareTo(b.getClickedAt()))
                .forEach(e -> {
                    String day = dayFormatter.format(e.getClickedAt());
                    byDay.merge(day, 1L, Long::sum);
                });

        List<AnalyticsResponse.TimeSeriesPoint> timeSeries = byDay.entrySet().stream()
                .map(en -> new AnalyticsResponse.TimeSeriesPoint(en.getKey(), en.getValue()))
                .toList();

        return new AnalyticsResponse(
                shortCode, totalClicks, uniqueVisitors,
                byBrowser, byOs, byDevice, byCountry, byReferrer, timeSeries
        );
    }

    private Map<String, Long> groupCount(List<ClickEvent> events, java.util.function.Function<ClickEvent, String> keyFn) {
        Map<String, Long> result = new LinkedHashMap<>();
        for (ClickEvent e : events) {
            String key = keyFn.apply(e);
            result.merge(key == null ? "Unknown" : key, 1L, Long::sum);
        }
        return result;
    }

    private String truncateReferrer(String referrer) {
        if (referrer == null) return null;
        return referrer.length() > 512 ? referrer.substring(0, 512) : referrer;
    }
}
