package com.urlshortener.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class UrlResponse {
    private String shortUrl;
    private String longUrl;
    private String shortCode;
    private LocalDateTime createdAt;
    private LocalDateTime expiryDate;
}
