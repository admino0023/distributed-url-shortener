# Distributed URL Shortener

A production-oriented Bit.ly-style URL shortener: Java 21, Spring Boot 3, PostgreSQL,
Redis, JWT auth, Docker Compose, Testcontainers-backed tests.

> **Sandbox disclaimer:** this codebase was written in an environment without access to
> Maven Central, so it could not be `mvn compile`'d or `mvn test`'d here. The code is
> written carefully against real Spring Boot 3.3 / jjwt 0.12 / Testcontainers 1.20 APIs,
> but run `mvn clean verify` yourself as the first step before trusting it further, and
> treat this as a strong first draft rather than something already proven green in CI.

---

## 1. Project Structure

```
url-shortener/
├── pom.xml
├── Dockerfile
├── docker-compose.yml
├── nginx.conf
├── postman/url-shortener.postman_collection.json
└── src/
    ├── main/java/com/shortener/
    │   ├── UrlShortenerApplication.java
    │   ├── config/          # SecurityConfig, RedisConfig, OpenApiConfig, CacheConfig (async executor)
    │   ├── security/        # JwtService, JwtAuthFilter, CustomUserDetailsService
    │   ├── entity/           # User, ShortUrl, ClickEvent
    │   ├── repository/       # Spring Data JPA repositories
    │   ├── dto/               # Request/response records
    │   ├── service/          # AuthService, UrlShortenerService, RedirectService, AnalyticsService
    │   ├── cache/            # UrlCacheService (Redis), RateLimiterService (Redis token bucket)
    │   ├── controller/       # AuthController, UrlController, RedirectController, AnalyticsController
    │   ├── exception/        # Domain exceptions + GlobalExceptionHandler
    │   └── util/              # SnowflakeIdGenerator, Base62Encoder, UserAgentParser, GeoIpMockService, VisitorHasher
    ├── main/resources/
    │   ├── application.yml, application-docker.yml
    │   └── db/migration/V1__init_schema.sql   (Flyway)
    └── test/java/com/shortener/
        ├── util/          (SnowflakeIdGeneratorTest, Base62EncoderTest)
        ├── service/       (UrlShortenerServiceTest, RedirectServiceTest — Mockito)
        └── integration/   (UrlShortenerIntegrationTest — Testcontainers, real Postgres+Redis)
```

---

## 2. Setup Instructions

### Option A — Docker Compose (recommended, shows the distributed design)

```bash
export JWT_SECRET="a-real-256-bit-minimum-secret-change-this"
docker compose up --build
```

This starts: Postgres, Redis, **two** app replicas (`app1`, `app2`, distinct `NODE_ID`s
so Snowflake IDs never collide), and an Nginx load balancer on `:8080`. Kill either app
container mid-traffic — the other keeps serving, because neither holds session state.

Swagger UI: `http://localhost:8080/swagger-ui.html`

### Option B — Local dev

```bash
docker run -d -p 5432:5432 -e POSTGRES_DB=urlshortener \
  -e POSTGRES_USER=shortener_app -e POSTGRES_PASSWORD=changeme postgres:16-alpine
docker run -d -p 6379:6379 redis:7-alpine

export JWT_SECRET="a-real-256-bit-minimum-secret-change-this"
mvn spring-boot:run
```

### Running tests

```bash
mvn test                 # unit tests (Mockito) - no external services needed
mvn verify                # + integration tests (Testcontainers spins up real Postgres/Redis;
                           #   requires Docker running locally)
```

---

## 3. High-Level Architecture (ASCII)

```
                                   ┌──────────────┐
                                   │   Clients    │
                                   │ (browsers,   │
                                   │  apps, curl) │
                                   └──────┬───────┘
                                          │ HTTPS
                                          ▼
                                 ┌─────────────────┐
                                 │  Load Balancer   │  (Nginx / ALB)
                                 │  least_conn      │
                                 └───────┬─────────┘
                        ┌────────────────┼────────────────┐
                        ▼                ▼                ▼
                 ┌─────────────┐  ┌─────────────┐  ┌─────────────┐
                 │  App Node 1  │  │  App Node 2  │  │  App Node N  │
                 │ (stateless)  │  │ (stateless)  │  │ (stateless)  │
                 │ Spring Boot  │  │ Spring Boot  │  │ Spring Boot  │
                 │ NODE_ID=1    │  │ NODE_ID=2    │  │ NODE_ID=N    │
                 └──────┬───────┘  └──────┬───────┘  └──────┬───────┘
                        │                 │                 │
                        └────────┬────────┴────────┬────────┘
                                 ▼                  ▼
                        ┌─────────────────┐  ┌──────────────────┐
                        │  Redis Cluster   │  │  PostgreSQL       │
                        │  - URL cache     │  │  (primary +       │
                        │  - rate limiter  │  │   read replicas   │
                        │    token buckets │  │   at scale)       │
                        └─────────────────┘  └──────────────────┘
                                 ▲
                                 │  async, off request path
                        ┌─────────────────┐
                        │ Analytics writer │  (thread pool inside each
                        │ (in-process)     │   app node; see §6)
                        └─────────────────┘
```

Key property: **every app node is interchangeable.** No sticky sessions, no local
in-memory state that matters for correctness. Auth is a signed JWT the client holds;
rate limiting and the URL cache live in shared Redis; the ID generator only needs a
locally-unique `NODE_ID` (an env var), not coordination.

---

## 4. Low-Level Design (LLD)

### Entities

- **User** — `id (Snowflake), username, email, password_hash (BCrypt), enabled`.
  Implements `UserDetails` directly (no adapter class) so Spring Security wiring stays thin.
- **ShortUrl** — `id, short_code (unique), long_url, user_id (nullable), click_count
  (denormalized), expires_at, idempotency_key, version (optimistic lock)`.
- **ClickEvent** — `id, short_url_id, clicked_at, visitor_hash (salted, not raw IP),
  browser, os, device, country, referrer`. Append-only.

### Why Snowflake IDs instead of `SERIAL`/`IDENTITY`

A DB sequence is a single point of write contention and a round trip per insert. A
Snowflake-style ID (41-bit timestamp + 10-bit node id + 12-bit sequence) lets every
stateless node mint globally unique, roughly time-ordered 64-bit IDs **locally**, with
zero coordination and ~4M IDs/sec/node headroom. This is the standard building block
behind Twitter's Snowflake, Discord's IDs, Instagram's sharded ID scheme, etc.

### Why short codes are random, not `encode(id)`

`Base62Encoder` supports both a deterministic `encode(long)` and `randomCode(length)`.
The service uses **random** codes for the public-facing short code: encoding the
Snowflake ID directly would let anyone decode a short link back into (roughly) its
creation timestamp and node, and let them enumerate neighboring IDs to scrape other
users' links. 62^7 ≈ 3.5 trillion codes — collision probability at 10M+ URLs is
negligible, and the DB unique index + bounded retry-on-collision in
`UrlShortenerService.generateUniqueCode()` is the real safety net regardless.

### Idempotent creation

`CreateUrlRequest.idempotencyKey` + a unique `(user_id, idempotency_key)` index means a
client that times out and retries a "create URL" call gets the **same** short URL back
instead of a duplicate — checked first in `UrlShortenerService.createShortUrl()`.

### Optimistic locking

`ShortUrl.version` (`@Version`) protects concurrent edits to the same row. Click-count
increments, however, deliberately **bypass** optimistic locking and use a single atomic
`UPDATE ... SET click_count = click_count + :delta` (`ShortUrlRepository.incrementClickCount`)
— using `@Version` for a high-frequency counter would cause constant
`OptimisticLockException` retries under concurrent redirects; a DB-level atomic
increment is the correct tool for a counter, optimistic locking is the correct tool for
"don't clobber a concurrent edit to expiry/active-status."

### Rate limiting (Redis token bucket, Lua script)

`RateLimiterService` implements a token bucket per `(subject, endpoint)` key
(`ratelimit:create:user:42`, `ratelimit:redirect:203.0.113.7`), refilled over time. The
read-check-decrement happens inside a single **Lua script** executed atomically by
Redis — without this, two concurrent requests could both read "1 token left" and both
be allowed through, a classic TOCTOU race in naive rate limiters. On Redis failure, the
limiter **fails open** (allows the request) — an unavailable rate limiter should degrade
availability, not take down URL creation or redirects.

### Redirect hot path

See `RedirectService.resolve()` and the sequence diagram in §5. Cache-first, DB
fallback, negative caching for repeated misses (blunts scraping/typo storms), cache
warm-up on write so the very first redirect after creation is already a hit.

---

## 5. Sequence Diagram — `GET /{shortCode}` (the redirect hot path)

```
Client          Nginx/LB      App Node        Redis            Postgres      Analytics(async)
  │                │              │              │                 │                │
  │ GET /aB3xQ9z   │              │              │                 │                │
  ├───────────────>│              │              │                 │                │
  │                │ round-robin  │              │                 │                │
  │                ├─────────────>│              │                 │                │
  │                │              │ GET url:aB3xQ9z                │                │
  │                │              ├─────────────>│                 │                │
  │                │              │              │                 │                │
  │                │              │◄─── HIT: longUrl ───────────────│                │
  │                │              │              │                 │                │
  │                │              │ fire-and-forget recordClick()  │                │
  │                │              ├─────────────────────────────────────────────────>│
  │                │              │ (does NOT wait for this)        │       INSERT click_event
  │                │              │                                  │       UPDATE click_count
  │                │◄── 302 Found, Location: longUrl ────────────────│                │
  │◄───────────────│              │              │                 │                │
  │                │              │              │                 │                │

  ── Cache-miss branch (first request for this code, or after eviction) ──

  │                │              │ GET url:xyz9999               │                │
  │                │              ├─────────────>│                │                │
  │                │              │◄─── MISS ─────│                │                │
  │                │              │ GET url:404:xyz9999 (negative cache check)      │
  │                │              ├─────────────>│                │                │
  │                │              │◄─── MISS ─────│                │                │
  │                │              │ SELECT * FROM short_url WHERE short_code=?      │
  │                │              ├────────────────────────────────>│                │
  │                │              │◄─────────── row found ───────────│                │
  │                │              │ SET url:xyz9999 = longUrl (TTL 24h)              │
  │                │              ├─────────────>│                │                │
  │                │              │ 302 Found, Location: longUrl                    │
  │◄────────────────────────────────────────────────────────────────────────────────│
```

The redirect response is returned **before** the analytics write completes — the
click-tracking call runs on a separate thread pool (`analyticsExecutor`, see
`CacheConfig`) so a slow or failed analytics insert never adds latency to, or breaks, a
redirect.

---

## 6. API Endpoints

| Method | Path                     | Auth       | Description                                  |
|--------|--------------------------|------------|-----------------------------------------------|
| POST   | `/auth/register`         | Public     | Create account, returns JWT                   |
| POST   | `/auth/login`             | Public     | Authenticate, returns JWT                      |
| POST   | `/api/urls`               | Bearer JWT | Create short URL (custom alias/expiry/idempotency optional) |
| GET    | `/api/urls`               | Bearer JWT | List/search own URLs, paginated                |
| DELETE | `/api/urls/{id}`          | Bearer JWT | Delete own URL                                  |
| GET    | `/api/analytics/{code}`   | Bearer JWT | Owner-only click analytics                     |
| GET    | `/{code}`                 | Public     | 302 redirect to the destination URL             |

Full request/response examples: `postman/url-shortener.postman_collection.json`
(import into Postman; run **1. Register** first, it auto-populates `{{accessToken}}`
for every subsequent request via a test script).

Swagger/OpenAPI is generated automatically at `/v3/api-docs`, browsable at
`/swagger-ui.html`.

---

## 7. Scalability Discussion (10M+ URLs)

**Write path (URL creation):** Cheap and infrequent relative to reads. Snowflake IDs
mean no write-contention on ID generation. The unique index on `short_code` is the only
DB-level write cost; at 10M rows a B-tree index lookup for the uniqueness check is
still sub-millisecond. If creation volume ever became the bottleneck, `short_url` shards
cleanly by `short_code` hash across multiple Postgres instances, since lookups are
always by that single key.

**Read path (redirects) — the actual scaling problem:** Bit.ly-style systems are read-
dominated, often 100:1 or higher. The design leans entirely on Redis absorbing that
load:
- A well-warmed cache serves the large majority of redirects without touching Postgres
  at all — Redis alone can sustain hundreds of thousands of ops/sec per node.
- Negative caching means even a burst of requests for bad/typo'd/scraped codes doesn't
  translate into a Postgres query storm.
- At 10M+ URLs, cache **eviction policy** matters: `redis.conf` here sets
  `allkeys-lru`, so cold/never-clicked long-tail URLs simply age out of cache and fall
  back to a (still fast, indexed) Postgres read on their rare hits — no need to keep
  10M entries hot simultaneously, only the actually-popular subset.

**Database at scale:**
- Read replicas for `GET /api/urls` (dashboard) and analytics queries, keeping the
  primary free for writes and the (already cache-shielded) redirect fallback path.
- `click_event` is the fastest-growing table by far (one row per redirect). It's
  designed append-only with an index on `(short_url_id, clicked_at)` specifically so it
  is a clean candidate for **range partitioning by `clicked_at`** (e.g. monthly
  partitions) once it reaches hundreds of millions of rows — old partitions can be
  rolled up into pre-aggregated daily summaries and archived/dropped, keeping the hot
  partition small.
- `click_count` is denormalized onto `short_url` specifically so "list my URLs with
  stats" never has to `COUNT()` or `SUM()` over `click_event` at read time.

**Horizontal scaling of the API tier:** Every app node is stateless (§3) — JWT auth
needs no server-side session, rate limiting and the URL cache live in shared Redis, and
ID generation needs only a locally-unique `NODE_ID`. Scaling out is "start another
container with a new `NODE_ID`," nothing more — demonstrated directly in
`docker-compose.yml` with two replicas behind Nginx.

**Where this design would need to evolve past ~10M URLs / very high QPS:**
- Redis itself becomes the next bottleneck at extreme scale → move from a single Redis
  instance to Redis Cluster (sharded by key hash), which the Lettuce client used here
  already supports with a config change.
- `click_event` writes, even async, will eventually want to go through a queue (Kafka/
  Kinesis) rather than direct-to-Postgres inserts from each app node, decoupling
  analytics throughput entirely from redirect throughput and enabling batch/stream
  aggregation instead of per-event row inserts.
- GeoIP is mocked here (`GeoIpMockService`); a real deployment swaps in MaxMind
  GeoLite2 or a managed GeoIP service behind the same method signature.

---

## 8. Design Decisions Worth Calling Out

- **`open-in-view: false`** — avoids the classic Spring Boot footgun of lazy-loading
  inside the view layer holding a DB connection open for the whole request.
- **HTTP 302, not 301, for redirects** — a short URL can be deactivated, repointed, or
  expire, so we deliberately avoid browsers/CDNs permanently caching the redirect
  target the way a 301 invites them to.
- **Visitor uniqueness via salted hash, not raw IP** — `VisitorHasher` stores
  `SHA-256(salt + ip + userAgent)`, never the IP itself, in `click_event`. Approximates
  "unique visitors" without retaining PII in an analytics table that (by nature) is
  broadly queried and long-lived.
- **BCrypt strength 12** (vs. the default 10) — deliberately more expensive, raising the
  cost of offline brute-forcing if the password hash table ever leaks.
- **Graceful shutdown** (`server.shutdown: graceful`) — in-flight redirects finish
  before a pod terminates during a rolling deploy, instead of being cut off mid-request.

---

## 9. What's Deliberately Out of Scope

- Real GeoIP (mocked, see §7).
- Refresh tokens / token revocation list — only short-lived (1h) access tokens are
  implemented; a production system would add refresh tokens and/or a Redis-backed
  revocation set for logout-before-expiry.
- Kafka/queue-based analytics pipeline — noted as the natural next step in §7, not
  built here to keep the stack to what was requested (Postgres + Redis).
