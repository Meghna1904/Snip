package com.urlshortener.controller;

import com.urlshortener.dto.UrlShortenRequest;
import com.urlshortener.exception.AliasAlreadyExistsException;
import com.urlshortener.exception.UrlNotFoundException;
import com.urlshortener.service.UrlService;
import com.urlshortener.util.Base62Encoder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class UrlStorageIT {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void storageProperties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.data.redis.host", REDIS::getHost);
        properties.add("spring.data.redis.port", REDIS::getFirstMappedPort);
        properties.add("spring.data.redis.password", () -> "");
    }

    @Autowired private UrlService urls;
    @Autowired private StringRedisTemplate redis;
    @Autowired private MockMvc mvc;
    @SpyBean private Base62Encoder encoder;

    @Test
    void concurrentAliasRequestsLeaveExactlyOneCommittedDestination() throws Exception {
        String code = "concurrentAlias";
        List<String> accepted = concurrently(12, attempt -> () -> {
            String destination = "https://example.com/attempt/" + attempt;
            try {
                urls.shortenUrl(request(code, destination));
                return destination;
            } catch (AliasAlreadyExistsException conflict) {
                return "";
            }
        }).stream().filter(destination -> !destination.isEmpty()).toList();

        assertThat(accepted).hasSize(1);
        String destination = accepted.get(0);
        assertThat(redis.opsForValue().get(cacheKey(code))).isNull();
        mvc.perform(get("/{code}", code)).andExpect(status().isFound()).andExpect(redirectedUrl(destination));
        assertThat(redis.opsForValue().get(cacheKey(code))).isEqualTo(destination);
        assertThat(urls.getAnalytics(code).getOriginalUrl()).isEqualTo(destination);
        assertThatThrownBy(() -> urls.shortenUrl(request(code, "https://example.org/rejected")))
                .isInstanceOf(AliasAlreadyExistsException.class);
        assertThat(redis.opsForValue().get(cacheKey(code))).isEqualTo(destination);
    }

    @Test
    void generatedCodeRetriesARealUniqueConstraintConflict() {
        urls.shortenUrl(request("occupied", "https://example.com/existing"));
        doReturn("occupied", "generated").when(encoder).encode(anyLong());

        assertThat(urls.shortenUrl(request(null, "https://example.com/new")).getShortUrl()).endsWith("/generated");
        assertThat(urls.getOriginalUrl("occupied")).isEqualTo("https://example.com/existing");
        assertThat(urls.getOriginalUrl("generated")).isEqualTo("https://example.com/new");
    }

    @Test
    void concurrentRedirectsKeepEveryClick() throws Exception {
        String code = "counted";
        String destination = "https://example.com/counted";
        urls.shortenUrl(request(code, destination));
        List<String> results = concurrently(48, attempt -> () -> urls.getOriginalUrl(code));

        assertThat(results).containsOnly(destination);
        assertThat(redis.opsForValue().get(cacheKey(code))).isEqualTo(destination);
        assertThat(urls.getAnalytics(code).getClickCount()).isEqualTo(48);
    }

    @Test
    void postgresExpiryWinsEvenIfRedisStillHasTheDestination() {
        String code = "expired";
        String destination = "https://example.com/expired";
        UrlShortenRequest request = request(code, destination);
        request.setExpiry(LocalDateTime.now().minusMinutes(1));
        urls.shortenUrl(request);
        redis.opsForValue().set(cacheKey(code), destination, Duration.ofMinutes(1));

        assertThatThrownBy(() -> urls.getOriginalUrl(code)).isInstanceOf(UrlNotFoundException.class);
        assertThat(urls.getAnalytics(code).getClickCount()).isZero();
    }

    @Test
    void publishesOpenApiSpec() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/shorten'].post.responses['201']").exists())
                .andExpect(jsonPath("$.paths['/api/analytics/{shortCode}'].get.responses['429']").exists());
    }

    private static String cacheKey(String code) {
        return "url:v2:" + code;
    }

    private static UrlShortenRequest request(String alias, String destination) {
        UrlShortenRequest request = new UrlShortenRequest();
        request.setCustomAlias(alias);
        request.setOriginalUrl(destination);
        return request;
    }

    private static <T> List<T> concurrently(int count, java.util.function.IntFunction<Callable<T>> work)
            throws Exception {
        var pool = Executors.newFixedThreadPool(12);
        var start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int attempt = 0; attempt < count; attempt++) {
                Callable<T> task = work.apply(attempt);
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(15, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
