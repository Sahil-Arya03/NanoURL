package com.urlshortener.service;

import com.urlshortener.dto.CreateShortUrlRequest;
import com.urlshortener.dto.UrlResponse;

public interface UrlService {
    UrlResponse createShortUrl(CreateShortUrlRequest request, String clientIp);
    String getOriginalUrl(String shortCode);
    UrlResponse getUrlInfo(String shortCode);
}
