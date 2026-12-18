package com.urlshortener.service;

import com.urlshortener.dto.UrlShortenRequest;
import com.urlshortener.exception.AliasAlreadyExistsException;
import com.urlshortener.exception.UrlNotFoundException;
import com.urlshortener.model.Url;
import com.urlshortener.repository.UrlRepository;
import com.urlshortener.util.Base62Encoder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UrlServiceImplTest {
    private static final String DESTINATION = "https://example.com/path";
    private static final String CACHE_KEY = "url:v2:alias";

    @Mock private UrlRepository repository;
    @Mock private Base62Encoder encoder;
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @InjectMocks private UrlServiceImpl service;

    @BeforeEach
    void configureDomain() {
        ReflectionTestUtils.setField(service, "domain", "https://snip.example");
    }

    @Test
    void retriesGeneratedCollisionWithoutWritingToRedis() {
        when(encoder.encode(anyLong())).thenReturn("occupied", "available");
        when(repository.insertIfAvailable(anyString(), eq(DESTINATION), any(), isNull())).thenReturn(0, 1);

        assertEquals("https://snip.example/available", service.shortenUrl(request(null)).getShortUrl());
        verify(repository).insertIfAvailable(eq("occupied"), eq(DESTINATION), any(), isNull());
        verifyNoInteractions(redis);
    }

    @Test
    void stopsRetryingAfterGeneratedCodesAreExhausted() {
        when(encoder.encode(anyLong())).thenReturn("occupied");

        assertEquals(503, assertThrows(ResponseStatusException.class, () -> service.shortenUrl(request(null)))
                .getStatusCode().value());
        verify(repository, times(UrlServiceImpl.CODE_ATTEMPTS))
                .insertIfAvailable(eq("occupied"), eq(DESTINATION), any(), isNull());
    }

    @Test
    void reportsDuplicateAliasWithoutWritingToRedis() {
        assertThrows(AliasAlreadyExistsException.class, () -> service.shortenUrl(request("alias")));
        verifyNoInteractions(redis);
    }

    @Test
    void cacheHitUsesOneAtomicDatabaseUpdate() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(CACHE_KEY)).thenReturn(DESTINATION);
        when(repository.incrementClick(eq("alias"), any())).thenReturn(1);

        assertEquals(DESTINATION, service.getOriginalUrl("alias"));
        verify(repository).incrementClick(eq("alias"), any());
        verifyNoMoreInteractions(repository);
    }

    @Test
    void cacheMissWarmsRedisFromDatabase() {
        when(redis.opsForValue()).thenReturn(values);
        when(repository.findByShortCode("alias")).thenReturn(Optional.of(link()));
        when(repository.incrementClick(eq("alias"), any())).thenReturn(1);

        assertEquals(DESTINATION, service.getOriginalUrl("alias"));
        verify(values).set(CACHE_KEY, DESTINATION, Duration.ofDays(7));
    }

    @Test
    void redirectSucceedsWhenRedisReadFails() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(CACHE_KEY)).thenThrow(new RedisConnectionFailureException("offline"));
        when(repository.findByShortCode("alias")).thenReturn(Optional.of(link()));
        when(repository.incrementClick(eq("alias"), any())).thenReturn(1);

        assertEquals(DESTINATION, service.getOriginalUrl("alias"));
        verifyNoMoreInteractions(values);
    }

    @Test
    void redirectSucceedsWhenRedisWriteFails() {
        when(redis.opsForValue()).thenReturn(values);
        when(repository.findByShortCode("alias")).thenReturn(Optional.of(link()));
        when(repository.incrementClick(eq("alias"), any())).thenReturn(1);
        doThrow(new RedisConnectionFailureException("offline"))
                .when(values).set(CACHE_KEY, DESTINATION, Duration.ofDays(7));

        assertEquals(DESTINATION, service.getOriginalUrl("alias"));
    }

    @Test
    void expiredLinkIsRejectedEvenWithCachedDestination() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(CACHE_KEY)).thenReturn(DESTINATION);

        assertThrows(UrlNotFoundException.class, () -> service.getOriginalUrl("alias"));
        verify(repository).incrementClick(eq("alias"), any());
    }

    private UrlShortenRequest request(String alias) {
        UrlShortenRequest request = new UrlShortenRequest();
        request.setOriginalUrl(DESTINATION);
        request.setCustomAlias(alias);
        return request;
    }

    private Url link() {
        return Url.builder().shortCode("alias").originalUrl(DESTINATION).createdAt(LocalDateTime.now()).build();
    }
}
