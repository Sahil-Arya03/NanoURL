# URL Shortener — Production Backend

A production-style URL shortening service built with **Java 17**, **Spring Boot**, **MySQL**, and **Redis**.

---

## Architecture Overview

```
Client
  │
  ├── POST /api/v1/urls        ──►  UrlController
  │                                     │
  │                                     ▼
  │                               UrlServiceImpl
  │                              /              \
  │                         MySQL            Redis Cache
  │
  └── GET /{shortCode}       ──►  RedirectController
                                       │
                                       ▼
                               UrlServiceImpl
                              /              \
                        Redis (HIT)      MySQL (MISS)
                              \              /
                               └────┬────────┘
                                    ▼
                             HTTP 302 Redirect
```

### Key Design Decisions

| Decision | Rationale |
|---|---|
| **Base62 from DB ID** | Guaranteed uniqueness, no distributed ID service needed |
| **Two-step save** | Insert first to get `id`, encode to Base62, write `short_code` back |
| **Redis write-through** | Cache warmed on every DB hit; subsequent redirects never touch MySQL |
| **HTTP 302 (not 301)** | Prevents browser caching; keeps click counting accurate |
| **Atomic `UPDATE` for clicks** | Avoids read-modify-write race under high concurrency |
| **Fixed-window rate limiter** | Redis `INCR` + `EXPIRE` — no cleanup cron job needed |

---

## Quick Start

### With Docker Compose

```bash
# Clone and start
git clone <repo>
cd url-shortener
docker-compose up --build

# The app is now running at http://localhost:8080
```

### Local Development

Prerequisites: Java 17, Maven, MySQL 8, Redis 7

```bash
# Start MySQL and Redis locally, then:
mvn spring-boot:run
```

---

## API Reference

### Create a Short URL

```http
POST /api/v1/urls
Content-Type: application/json

{
  "url": "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
  "customAlias": "rickroll",          // optional, 3-20 alphanumeric chars
  "expiryDate": "2026-12-31"          // optional, ISO date
}
```

**Response 201 Created:**
```json
{
  "shortUrl":  "https://myapp.com/rickroll",
  "longUrl":   "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
  "shortCode": "rickroll",
  "createdAt": "2025-01-15T10:30:00",
  "expiryDate": "2026-12-31T00:00:00"
}
```

### Redirect

```http
GET /{shortCode}
```

Returns `302 Found` with `Location` header pointing to the original URL.

### Get URL Metadata

```http
GET /api/v1/urls/{shortCode}
```

Returns URL info without redirecting.

---

## Error Responses

All errors return a consistent JSON envelope:

```json
{
  "timestamp": "2025-01-15T10:30:00",
  "status": 404,
  "error": "Not Found",
  "message": "Short URL not found: ghost"
}
```

| HTTP Code | Trigger |
|---|---|
| `400 Bad Request` | Invalid URL format or failed validation |
| `404 Not Found` | Short code doesn't exist |
| `409 Conflict` | Custom alias is already taken |
| `410 Gone` | Short URL has expired |
| `429 Too Many Requests` | Rate limit exceeded (50 req/min per IP) |

---

## Configuration

All settings are in `application.properties` and can be overridden with environment variables:

| Property | Env Var | Default | Description |
|---|---|---|---|
| `app.base-url` | `APP_BASE_URL` | `https://myapp.com` | Prefix for short URLs |
| `app.redis.ttl-hours` | — | `24` | Redis cache TTL |
| `app.rate-limit.max-requests` | — | `50` | Max requests per window |
| `app.rate-limit.window-seconds` | — | `60` | Rate limit window size |
| `spring.datasource.url` | `MYSQL_HOST/PORT/DB` | localhost | MySQL connection |
| `spring.data.redis.host` | `REDIS_HOST` | localhost | Redis host |

---

## Project Structure

```
src/main/java/com/urlshortener/
├── UrlShortenerApplication.java     # Entry point
├── config/
│   └── RedisConfig.java             # RedisTemplate with String serializers
├── controller/
│   ├── UrlController.java           # POST /api/v1/urls, GET /api/v1/urls/{code}
│   └── RedirectController.java      # GET /{shortCode} → 302 redirect
├── service/
│   ├── UrlService.java              # Interface
│   └── UrlServiceImpl.java          # Business logic: encode, cache, rate-limit
├── repository/
│   └── UrlRepository.java           # JPA + atomic click-count UPDATE
├── model/
│   └── Url.java                     # @Entity mapping to `urls` table
├── dto/
│   ├── CreateShortUrlRequest.java   # Inbound payload with @Valid annotations
│   └── UrlResponse.java             # Outbound payload
├── util/
│   └── Base62Encoder.java           # ID → Base62 encoding/decoding
└── exception/
    ├── GlobalExceptionHandler.java  # @RestControllerAdvice
    ├── AliasAlreadyExistsException.java
    ├── InvalidUrlException.java
    ├── RateLimitExceededException.java
    ├── UrlExpiredException.java
    └── UrlNotFoundException.java
```

---

## Running Tests

```bash
mvn test
```

Tests use H2 (in-memory MySQL-mode) and Mockito mocks for Redis — no external services needed.

---

## Scalability Notes

- **Stateless app servers** — add more instances behind a load balancer at any time
- **Redis as shared cache** — all app instances share one Redis, so a cache warm-up on instance A benefits instance B
- **MySQL** — use a read replica for analytics queries; write path is minimal (one insert + one update per short URL creation)
- **Click counting** — for very high throughput, consider buffering clicks in Redis and flushing to MySQL in batches

---

## Future Improvements

- [ ] QR code generation endpoint (`GET /api/v1/urls/{code}/qr`)
- [ ] Async click-analytics via Kafka / RabbitMQ
- [ ] Analytics dashboard (top URLs, clicks per day)
- [ ] Sliding-window rate limiter with Lua script for atomicity
- [ ] JWT-based user authentication and URL ownership
- [ ] Bulk URL creation API
