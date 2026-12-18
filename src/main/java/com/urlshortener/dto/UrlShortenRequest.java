package com.urlshortener.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import lombok.Data;

import java.net.URI;
import java.time.LocalDateTime;

@Data
public class UrlShortenRequest {
    @NotBlank(message = "Original URL is required")
    @Pattern(regexp = "^(https?://).*$", message = "URL must start with http or https")
    @Size(max = 2048, message = "Original URL must be at most 2048 characters")
    private String originalUrl;

    @Pattern(regexp = "^[a-zA-Z0-9]+$", message = "Alias must be alphanumeric")
    @Size(max = 20, message = "Alias must be at most 20 characters")
    private String customAlias;

    private LocalDateTime expiry;

    @AssertTrue(message = "Provide a valid URL with a hostname")
    @JsonIgnore
    public boolean isDestinationValid() {
        if (originalUrl == null || originalUrl.isBlank()) {
            return true;
        }
        try {
            return URI.create(originalUrl).getHost() != null;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
