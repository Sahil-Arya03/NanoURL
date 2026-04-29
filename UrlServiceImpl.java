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

/**docker-compose up --build
 * Core business logic for the URL Shortener service.
 *
 * Key design decisions:
 *
 * 1. SHORT CODE GENERATION
 *    We use a two-step save: insert the row to obtain the auto-increment ID,
 *    then encode that ID to Base62 and write it back. This guarantees
 *    uniqueness without a distributed ID service or UUIDs.
 *
 * 2. REDIS AS WRITE-THROUGH CACHE
 *    On every successful redirect, the long URL is written to Redis with a
 *    24-hour TTL. Subsequent redirects never touch MySQL until the key expires.
 *    This means MySQL only handles cache misses and cold starts.
 *
 * 3. RATE LIMITING
 *    Uses Redis INCR + EXPIRE to implement a fixed-window counter per IP.
 *    The counter key auto-expires after the window, so no cleanup job is needed.
 *
 * 4. ATOMIC CLICK COUNTING
 *    clickCount is incremented via a JPQL UPDATE to avoid a read-modify-write
 *    race under concurrent requests.
 */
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

    // Redis key prefixes
    private static final String CACHE_PREFIX      = "url:";
    private static final String RATE_LIMIT_PREFIX = "rate:";

    // ── Create Short URL ───────────────────────────────────────────────────────

    @Override
    @Transactional
    public UrlResponse createShortUrl(CreateShortUrlRequest request, String clientIp) {
        // 1. Rate limit check
        enforceRateLimit(clientIp);

        // 2. Validate URL format
        validateUrl(request.getUrl());

        String shortCode;

        if (StringUtils.hasText(request.getCustomAlias())) {
            // 3. Custom alias path: verify it's not already taken
            shortCode = request.getCustomAlias();
            if (urlRepository.existsByShortCode(shortCode)) {
                throw new AliasAlreadyExistsException(shortCode);
            }
        } else {
            shortCode = null; // will be set after DB insert
        }

        // 4. Persist the URL (shortCode may be null for auto-generated codes)
        LocalDateTime expiryDateTime = request.getExpiryDate() != null
            ? request.getExpiryDate().atStartOfDay()
            : null;

        Url url = Url.builder()
            .longUrl(request.getUrl())
            .shortCode(shortCode)
            .expiryDate(expiryDateTime)
            .build();

        url = urlRepository.save(url);

        // 5. Auto-generate short code from DB ID (if not a custom alias)
        if (!StringUtils.hasText(url.getShortCode())) {
            url.setShortCode(base62Encoder.encode(url.getId()));
            url = urlRepository.save(url);
        }

        log.info("Created short URL: {} → {}", url.getShortCode(), url.getLongUrl());

        return UrlResponse.builder()
            .shortUrl(baseUrl + "/" + url.getShortCode())
            .longUrl(url.getLongUrl())
            .shortCode(url.getShortCode())
            .createdAt(url.getCreatedAt())
            .expiryDate(url.getExpiryDate())
            .build();
    }

    // ── Get Original URL ───────────────────────────────────────────────────────

    @Override
    @Transactional
    public String getOriginalUrl(String shortCode) {
        // 1. Check Redis cache first (hot path)
        String cacheKey = CACHE_PREFIX + shortCode;
        String cachedUrl = redisTemplate.opsForValue().get(cacheKey);

        if (cachedUrl != null) {
            log.debug("Cache HIT for shortCode={}", shortCode);
            // Still increment click count asynchronously on cache hit
            urlRepository.incrementClickCount(shortCode);
            return cachedUrl;
        }

        log.debug("Cache MISS for shortCode={}", shortCode);

        // 2. Query database on cache miss
        Url url = urlRepository.findByShortCode(shortCode)
            .orElseThrow(() -> new UrlNotFoundException(shortCode));

        // 3. Check expiry
        if (url.getExpiryDate() != null && LocalDateTime.now().isAfter(url.getExpiryDate())) {
            // Remove from cache if it was somehow cached (defensive)
            redisTemplate.delete(cacheKey);
            throw new UrlExpiredException(shortCode);
        }

        // 4. Increment click count atomically
        urlRepository.incrementClickCount(shortCode);

        // 5. Warm the cache for subsequent requests
        redisTemplate.opsForValue().set(cacheKey, url.getLongUrl(), redisTtlHours, TimeUnit.HOURS);

        return url.getLongUrl();
    }

    // ── Rate Limiting ──────────────────────────────────────────────────────────

    /**
     * Fixed-window rate limiter using Redis INCR.
     *
     * On first request in a window: INCR creates key with value 1, then EXPIRE
     * sets the TTL. On subsequent requests: INCR bumps the counter. When the
     * counter exceeds the limit, a 429 is returned.
     *
     * Note: There is a small race window between INCR and EXPIRE on the first
     * request. For stricter guarantees, a Lua script can be used to make it
     * atomic. This implementation is sufficient for most production use-cases.
     */
    private void enforceRateLimit(String clientIp) {
        String key = RATE_LIMIT_PREFIX + clientIp;

        Long count = redisTemplate.opsForValue().increment(key);

        if (count != null && count == 1) {
            // First request in this window — set expiry
            redisTemplate.expire(key, rateLimitWindowSeconds, TimeUnit.SECONDS);
        }

        if (count != null && count > rateLimitMaxRequests) {
            log.warn("Rate limit exceeded for IP={}, count={}", clientIp, count);
            throw new RateLimitExceededException(clientIp);
        }
    }

    // ── URL Validation ─────────────────────────────────────────────────────────

    /**
     * Validates that the supplied string is a syntactically correct HTTP/HTTPS URL.
     * Does NOT perform DNS resolution or HTTP reachability checks.
     */
    private void validateUrl(String rawUrl) {
        if (!StringUtils.hasText(rawUrl)) {
            throw new InvalidUrlException(rawUrl);
        }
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
}
