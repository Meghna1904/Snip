package com.urlshortener.controller;

import com.urlshortener.dto.AnalyticsResponse;
import com.urlshortener.dto.UrlShortenRequest;
import com.urlshortener.dto.UrlShortenResponse;
import com.urlshortener.service.UrlService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class UrlController {

    private final UrlService urlService;
    @PostMapping("/shorten")
    @Operation(summary = "Create a short link")
    @ApiResponse(responseCode = "201", description = "Link created", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request", content = @Content)
    @ApiResponse(responseCode = "409", description = "Alias already exists", content = @Content)
    @ApiResponse(responseCode = "429", description = "Rate limit exceeded", content = @Content,
            headers = @Header(name = "Retry-After", description = "Seconds until another request can be accepted"))
    @ApiResponse(responseCode = "503", description = "Could not allocate a short code", content = @Content)
    public ResponseEntity<UrlShortenResponse> shortenUrl(@Valid @RequestBody UrlShortenRequest request) {
        UrlShortenResponse response = urlService.shortenUrl(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/analytics/{shortCode}")
    @Operation(summary = "Get link details and click count")
    @ApiResponse(responseCode = "200", description = "Link analytics", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Short code not found", content = @Content)
    @ApiResponse(responseCode = "429", description = "Rate limit exceeded", content = @Content,
            headers = @Header(name = "Retry-After", description = "Seconds until another request can be accepted"))
    public ResponseEntity<AnalyticsResponse> getAnalytics(@PathVariable("shortCode") String shortCode) {
        return ResponseEntity.ok(urlService.getAnalytics(shortCode));
    }
}
