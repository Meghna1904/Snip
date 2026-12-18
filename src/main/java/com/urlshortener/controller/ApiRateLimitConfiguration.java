package com.urlshortener.controller;

import com.urlshortener.service.RateLimiterService;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;

@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class ApiRateLimitConfiguration implements WebMvcConfigurer, HandlerInterceptor {
    private final RateLimiterService limiter;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (!(handler instanceof HandlerMethod method) || method.getBeanType() != UrlController.class) {
            return true;
        }

        ConsumptionProbe probe = limiter.consume(request.getRemoteAddr(), "POST".equals(request.getMethod()));
        if (probe.isConsumed()) {
            return true;
        }

        long retrySeconds = Math.max(1, (long) Math.ceil(probe.getNanosToWaitForRefill() / 1_000_000_000.0));
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retrySeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (!"HEAD".equals(request.getMethod())) {
            response.getWriter().write("{\"message\":\"Rate limit exceeded. Try again later.\"}");
        }
        return false;
    }
}
