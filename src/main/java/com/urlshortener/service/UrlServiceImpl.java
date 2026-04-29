package com.urlshortener.service;

import com.urlshortener.dto.CreateShortUrlRequest;
import com.urlshortener.dto.UrlResponse;
import com.urlshortener.exception.*;
import com.urlshortener.model.Url;
import com.urlshortener.repository.UrlRepository;
import com.urlshortener.util.Base62Encoder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.net.MalformedURLException;
import java.net.URL;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class UrlServiceImpl implements UrlService {

    private final UrlRepository urlRepository;
    private final RedisTemplate<String, String> redisTemplate;
    private final Base62Encoder base62Encoder;

    @Value("${app.base-url}")
    private String baseUrl;

    @Value("${app.redis.ttl-hours:24}")
    private long redisTtlHours;

    @Value("${app.rate-limit.max-requests:50}")
    private int rateLimitMaxRequests;

    @Value("${app.rate-limit.window-seconds:60}")
    private long rateLimitWindowSeconds;

    private static final String CACHE_PREFIX      = "url:";
    private static final String RATE_LIMIT_PREFIX = "rate:";

    @Override
    @Transactional
    public UrlResponse createShortUrl(CreateShortUrlRequest request, String clientIp) {
        enforceRateLimit(clientIp);
        validateUrl(request.getUrl());

        String shortCode;
        if (StringUtils.hasText(request.getCustomAlias())) {
            shortCode = request.getCustomAlias();
            if (urlRepository.existsByShortCode(shortCode)) {
                throw new AliasAlreadyExistsException(shortCode);
            }
        } else {
            shortCode = null;
        }

        LocalDateTime expiryDateTime = request.getExpiryDate() != null
            ? request.getExpiryDate().atStartOfDay() : null;

        Url url = Url.builder()
            .longUrl(request.getUrl())
            .shortCode(shortCode)
            .expiryDate(expiryDateTime)
            .build();

        url = urlRepository.save(url);

        if (!StringUtils.hasText(url.getShortCode())) {
            url.setShortCode(base62Encoder.encode(url.getId()));
            url = urlRepository.save(url);
        }

        log.info("Created short URL: {} -> {}", url.getShortCode(), url.getLongUrl());
        return toResponse(url);
    }

    @Override
    @Transactional
    public String getOriginalUrl(String shortCode) {
        String cacheKey = CACHE_PREFIX + shortCode;
        String cachedUrl = redisTemplate.opsForValue().get(cacheKey);

        if (cachedUrl != null) {
            log.debug("Cache HIT for shortCode={}", shortCode);
            urlRepository.incrementClickCount(shortCode);
            return cachedUrl;
        }

        Url url = urlRepository.findByShortCode(shortCode)
            .orElseThrow(() -> new UrlNotFoundException(shortCode));

        if (url.getExpiryDate() != null && LocalDateTime.now().isAfter(url.getExpiryDate())) {
            redisTemplate.delete(cacheKey);
            throw new UrlExpiredException(shortCode);
        }

        urlRepository.incrementClickCount(shortCode);
        redisTemplate.opsForValue().set(cacheKey, url.getLongUrl(), redisTtlHours, TimeUnit.HOURS);
        return url.getLongUrl();
    }

    @Override
    public UrlResponse getUrlInfo(String shortCode) {
        Url url = urlRepository.findByShortCode(shortCode)
            .orElseThrow(() -> new UrlNotFoundException(shortCode));

        if (url.getExpiryDate() != null && LocalDateTime.now().isAfter(url.getExpiryDate())) {
            throw new UrlExpiredException(shortCode);
        }
        return toResponse(url);
    }

    private void enforceRateLimit(String clientIp) {
        String key = RATE_LIMIT_PREFIX + clientIp;
        Long count = redisTemplate.opsForValue().increment(key);
        if (count != null && count == 1) {
            redisTemplate.expire(key, rateLimitWindowSeconds, TimeUnit.SECONDS);
        }
        if (count != null && count > rateLimitMaxRequests) {
            throw new RateLimitExceededException(clientIp);
        }
    }

    private void validateUrl(String rawUrl) {
        if (!StringUtils.hasText(rawUrl)) throw new InvalidUrlException(rawUrl);
        try {
            URL parsed = new URL(rawUrl);
            String protocol = parsed.getProtocol();
            if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
                throw new InvalidUrlException(rawUrl);
            }
        } catch (MalformedURLException e) {
            throw new InvalidUrlException(rawUrl);
        }
    }

    private UrlResponse toResponse(Url url) {
        return UrlResponse.builder()
            .shortUrl(baseUrl + "/" + url.getShortCode())
            .longUrl(url.getLongUrl())
            .shortCode(url.getShortCode())
            .createdAt(url.getCreatedAt())
            .expiryDate(url.getExpiryDate())
            .build();
    }
}
