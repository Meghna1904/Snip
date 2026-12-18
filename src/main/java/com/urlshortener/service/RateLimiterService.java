package com.urlshortener.service;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.ConsumptionProbe;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
public class RateLimiterService {
    private final Cache<String, Bucket> buckets = Caffeine.newBuilder()
            .maximumSize(100_000)
            .expireAfterAccess(Duration.ofMinutes(5))
            .build();

    private final long shortenPerMinute;
    private final long analyticsPerMinute;

    public RateLimiterService(@Value("${app.rate-limit.shorten-per-minute:10}") long shortenPerMinute,
                              @Value("${app.rate-limit.analytics-per-minute:60}") long analyticsPerMinute) {
        if (shortenPerMinute < 1 || analyticsPerMinute < 1) {
            throw new IllegalArgumentException("API rate limits must be positive");
        }
        this.shortenPerMinute = shortenPerMinute;
        this.analyticsPerMinute = analyticsPerMinute;
    }

    public ConsumptionProbe consume(String clientIp, boolean shorten) {
        String key = (shorten ? "shorten:" : "analytics:") + clientIp;
        long quota = shorten ? shortenPerMinute : analyticsPerMinute;
        return buckets.get(key, ignored -> newBucket(quota)).tryConsumeAndReturnRemaining(1);
    }

    private Bucket newBucket(long quota) {
        Bandwidth limit = Bandwidth.builder()
                .capacity(quota)
                .refillGreedy(quota, Duration.ofMinutes(1))
                .build();
                
        return Bucket.builder()
                .addLimit(limit)
                .build();
    }
}
