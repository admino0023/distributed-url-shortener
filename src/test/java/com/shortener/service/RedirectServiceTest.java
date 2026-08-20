package com.shortener.service;

import com.shortener.cache.UrlCacheService;
import com.shortener.entity.ShortUrl;
import com.shortener.exception.ResourceNotFoundException;
import com.shortener.repository.ShortUrlRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RedirectServiceTest {

    @Mock private ShortUrlRepository shortUrlRepository;
    @Mock private UrlCacheService urlCacheService;
    @Mock private AnalyticsService analyticsService;
    @Mock private HttpServletRequest request;

    private RedirectService redirectService() {
        return new RedirectService(shortUrlRepository, urlCacheService, analyticsService);
    }

    @Test
    void resolve_cacheHit_returnsUrlWithoutHittingDb() {
        when(urlCacheService.getLongUrl("abc1234")).thenReturn("https://example.com/cached");

        String result = redirectService().resolve("abc1234", request);

        assertThat(result).isEqualTo("https://example.com/cached");
        verifyNoInteractions(shortUrlRepository);
        verify(analyticsService).recordClick(eq("abc1234"), any(), any(), any());
    }

    @Test
    void resolve_cacheMiss_dbHit_populatesCacheAndReturnsUrl() {
        when(urlCacheService.getLongUrl("xyz9999")).thenReturn(null);
        when(urlCacheService.isKnownMissing("xyz9999")).thenReturn(false);

        ShortUrl entity = ShortUrl.builder()
                .id(1L).shortCode("xyz9999").longUrl("https://example.com/db")
                .active(true).build();
        when(shortUrlRepository.findByShortCode("xyz9999")).thenReturn(Optional.of(entity));

        String result = redirectService().resolve("xyz9999", request);

        assertThat(result).isEqualTo("https://example.com/db");
        verify(urlCacheService).cacheUrl("xyz9999", "https://example.com/db");
    }

    @Test
    void resolve_knownMissing_shortCircuitsWithoutDbCall() {
        when(urlCacheService.getLongUrl("nope000")).thenReturn(null);
        when(urlCacheService.isKnownMissing("nope000")).thenReturn(true);

        assertThatThrownBy(() -> redirectService().resolve("nope000", request))
                .isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(shortUrlRepository);
    }

    @Test
    void resolve_dbMiss_cachesNegativeResultAndThrows() {
        when(urlCacheService.getLongUrl("gone0000")).thenReturn(null);
        when(urlCacheService.isKnownMissing("gone0000")).thenReturn(false);
        when(shortUrlRepository.findByShortCode("gone0000")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> redirectService().resolve("gone0000", request))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(urlCacheService).cacheMissing("gone0000");
    }

    @Test
    void resolve_expiredUrl_treatedAsNotFound() {
        when(urlCacheService.getLongUrl("exp0000")).thenReturn(null);
        when(urlCacheService.isKnownMissing("exp0000")).thenReturn(false);

        ShortUrl expired = ShortUrl.builder()
                .id(2L).shortCode("exp0000").longUrl("https://example.com/expired")
                .active(true)
                .expiresAt(Instant.now().minus(1, ChronoUnit.DAYS))
                .build();
        when(shortUrlRepository.findByShortCode("exp0000")).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> redirectService().resolve("exp0000", request))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(urlCacheService).cacheMissing("exp0000");
        verify(urlCacheService, never()).cacheUrl(anyString(), anyString());
    }
}
