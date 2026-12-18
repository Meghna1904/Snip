package com.urlshortener.service;

import com.urlshortener.dto.AnalyticsResponse;
import com.urlshortener.dto.UrlShortenRequest;
import com.urlshortener.dto.UrlShortenResponse;
import com.urlshortener.exception.AliasAlreadyExistsException;
import com.urlshortener.exception.UrlNotFoundException;
import com.urlshortener.model.Url;
import com.urlshortener.repository.UrlRepository;
import com.urlshortener.util.Base62Encoder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Slf4j
public class UrlServiceImpl implements UrlService {

    private final UrlRepository urlRepository;
    private final Base62Encoder base62Encoder;
    private final StringRedisTemplate redisTemplate;

    @Value("${app.shortener.domain}")
    private String domain;

    // Older releases could cache uncommitted destinations. Ignore those keys.
    private static final String CACHE_PREFIX = "url:v2:";
    static final int CODE_ATTEMPTS = 5;
    private static final long FIRST_EIGHT_CHARACTER_CODE = 3_521_614_606_208L; // 62^7
    private static final long FIRST_NINE_CHARACTER_CODE = 218_340_105_584_896L; // 62^8
    private final SecureRandom random = new SecureRandom();

    @Override
    public UrlShortenResponse shortenUrl(UrlShortenRequest request) {
        LocalDateTime createdAt = LocalDateTime.now();
        String alias = request.getCustomAlias();
        boolean customAlias = alias != null && !alias.isEmpty();
        for (int attempt = 0; attempt < CODE_ATTEMPTS; attempt++) {
            String code = customAlias ? alias : base62Encoder.encode(
                    random.nextLong(FIRST_EIGHT_CHARACTER_CODE, FIRST_NINE_CHARACTER_CODE));
            if (urlRepository.insertIfAvailable(code, request.getOriginalUrl(), createdAt, request.getExpiry()) == 1) {
                String baseUrl = domain.endsWith("/") ? domain : domain + "/";
                return UrlShortenResponse.builder()
                        .shortUrl(baseUrl + code)
                        .createdAt(createdAt)
                        .expiry(request.getExpiry())
                        .build();
            }
            if (customAlias) {
                throw new AliasAlreadyExistsException("Alias '" + alias + "' already exists");
            }
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not allocate a short code. Try again.");
    }

    @Override
    public String getOriginalUrl(String shortCode) {
        String key = CACHE_PREFIX + shortCode;
        String destination = null;
        boolean cacheAvailable = true;
        try {
            destination = redisTemplate.opsForValue().get(key);
        } catch (DataAccessException ex) {
            cacheAvailable = false;
            log.debug("Redis read failed during redirect", ex);
        }
        Url url = null;
        if (destination == null) {
            url = urlRepository.findByShortCode(shortCode)
                    .orElseThrow(() -> new UrlNotFoundException("Short URL not found"));
            destination = url.getOriginalUrl();
        }
        if (urlRepository.incrementClick(shortCode, LocalDateTime.now()) == 0) {
            throw new UrlNotFoundException("Short URL not found or expired");
        }
        if (cacheAvailable && url != null) {
            cacheUrl(key, url);
        }
        return destination;
    }

    @Override
    public AnalyticsResponse getAnalytics(String shortCode) {
        Url url = urlRepository.findByShortCode(shortCode)
                .orElseThrow(() -> new UrlNotFoundException("Short URL not found"));

        return AnalyticsResponse.builder()
                .originalUrl(url.getOriginalUrl())
                .createdAt(url.getCreatedAt())
                .expiresAt(url.getExpiresAt())
                .clickCount(url.getClickCount())
                .build();
    }

    private void cacheUrl(String key, Url url) {
        Duration maxTtl = Duration.ofDays(7);
        Duration ttl = url.getExpiresAt() == null ? maxTtl : Duration.between(LocalDateTime.now(), url.getExpiresAt());
        if (ttl.toMillis() > 0) {
            try {
                redisTemplate.opsForValue().set(key, url.getOriginalUrl(), ttl.compareTo(maxTtl) > 0 ? maxTtl : ttl);
            } catch (DataAccessException ex) {
                log.debug("Redis write failed during redirect", ex);
            }
        }
    }
}
