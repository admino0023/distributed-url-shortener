package com.shortener.service;

import com.shortener.cache.UrlCacheService;
import com.shortener.dto.CreateUrlRequest;
import com.shortener.dto.UrlResponse;
import com.shortener.entity.ShortUrl;
import com.shortener.exception.DuplicateAliasException;
import com.shortener.exception.ResourceNotFoundException;
import com.shortener.exception.UnauthorizedAccessException;
import com.shortener.repository.ShortUrlRepository;
import com.shortener.util.SnowflakeIdGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UrlShortenerServiceTest {

    @Mock
    private ShortUrlRepository shortUrlRepository;
    @Mock
    private SnowflakeIdGenerator idGenerator;
    @Mock
    private UrlCacheService urlCacheService;

    @InjectMocks
    private UrlShortenerService service;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "shortCodeLength", 7);
        ReflectionTestUtils.setField(service, "baseUrl", "http://short.local");
    }

    @Test
    void createShortUrl_withNoCustomAlias_generatesRandomCode() {
        when(idGenerator.nextId()).thenReturn(1001L);
        when(shortUrlRepository.existsByShortCode(anyString())).thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateUrlRequest request = new CreateUrlRequest("https://example.com/very/long/path", null, null, null);

        UrlResponse response = service.createShortUrl(request, 42L);

        assertThat(response.shortCode()).hasSize(7);
        assertThat(response.longUrl()).isEqualTo("https://example.com/very/long/path");
        assertThat(response.shortUrl()).isEqualTo("http://short.local/" + response.shortCode());
        verify(urlCacheService).warmUp(response.shortCode(), request.longUrl());
    }

    @Test
    void createShortUrl_withCustomAlias_usesIt() {
        when(idGenerator.nextId()).thenReturn(2002L);
        when(shortUrlRepository.existsByShortCode("my-alias")).thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateUrlRequest request = new CreateUrlRequest("https://example.com", "my-alias", null, null);

        UrlResponse response = service.createShortUrl(request, 42L);

        assertThat(response.shortCode()).isEqualTo("my-alias");
    }

    @Test
    void createShortUrl_withTakenCustomAlias_throwsDuplicateAliasException() {
        when(shortUrlRepository.existsByShortCode("taken")).thenReturn(true);

        CreateUrlRequest request = new CreateUrlRequest("https://example.com", "taken", null, null);

        assertThatThrownBy(() -> service.createShortUrl(request, 42L))
                .isInstanceOf(DuplicateAliasException.class);

        verify(shortUrlRepository, never()).save(any());
    }

    @Test
    void createShortUrl_dbUniqueConstraintRace_isTranslatedToDuplicateAliasException() {
        when(idGenerator.nextId()).thenReturn(3003L);
        when(shortUrlRepository.existsByShortCode("race")).thenReturn(false);
        when(shortUrlRepository.save(any(ShortUrl.class)))
                .thenThrow(new DataIntegrityViolationException("unique violation"));

        CreateUrlRequest request = new CreateUrlRequest("https://example.com", "race", null, null);

        assertThatThrownBy(() -> service.createShortUrl(request, 42L))
                .isInstanceOf(DuplicateAliasException.class);
    }

    @Test
    void createShortUrl_withIdempotencyKeyAlreadyUsed_returnsExistingUrl() {
        ShortUrl existing = ShortUrl.builder()
                .id(999L)
                .shortCode("existing")
                .longUrl("https://example.com/original")
                .userId(42L)
                .idempotencyKey("retry-key-1")
                .createdAt(Instant.now())
                .build();

        when(shortUrlRepository.findByUserIdAndIdempotencyKey(42L, "retry-key-1"))
                .thenReturn(Optional.of(existing));

        CreateUrlRequest request = new CreateUrlRequest(
                "https://example.com/different-if-it-were-new", null, null, "retry-key-1");

        UrlResponse response = service.createShortUrl(request, 42L);

        assertThat(response.shortCode()).isEqualTo("existing");
        verify(shortUrlRepository, never()).save(any());
    }

    @Test
    void deleteUrl_ownedByCaller_deletesAndEvictsCache() {
        ShortUrl entity = ShortUrl.builder().id(1L).shortCode("abc1234").userId(42L).build();
        when(shortUrlRepository.findById(1L)).thenReturn(Optional.of(entity));

        service.deleteUrl(1L, 42L);

        verify(shortUrlRepository).delete(entity);
        verify(urlCacheService).evict("abc1234");
    }

    @Test
    void deleteUrl_notOwnedByCaller_throwsUnauthorized() {
        ShortUrl entity = ShortUrl.builder().id(1L).shortCode("abc1234").userId(42L).build();
        when(shortUrlRepository.findById(1L)).thenReturn(Optional.of(entity));

        assertThatThrownBy(() -> service.deleteUrl(1L, 99L))
                .isInstanceOf(UnauthorizedAccessException.class);

        verify(shortUrlRepository, never()).delete(any());
    }

    @Test
    void deleteUrl_notFound_throwsResourceNotFoundException() {
        when(shortUrlRepository.findById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deleteUrl(1L, 42L))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
