# High-Level Design (HLD) — ShortLink Engine

## 1. Executive Summary

**ShortLink** is an enterprise-grade, distributed URL shortening and redirection service designed for high throughput, predictable microsecond latencies, and zero-collision link generation. Built upon Spring Boot 4.1, PostgreSQL, and modern Vanilla Web Standards, the system translates arbitrary long URLs into compact, high-density Base62 tokens while providing client-side QR sharing, expiration lifecycle enforcement, and an embedded OLED dark-mode interface.

---

## 2. Requirements & System Constraints

### 2.1 Functional Requirements
1. **URL Shortening**: Users can submit any valid HTTP/HTTPS URL and receive a unique short URL.
2. **Deterministic Redirection**: Visiting `http://<host>/<shortCode>` immediately issues an HTTP 302 Found redirect to the original target URL.
3. **Configurable Expiration**: URLs can be created with either infinite lifespan (permanent) or explicit TTLs (1 hour, 24 hours, 7 days, 30 days, or custom timestamp).
4. **Idempotency & Deduplication**: Non-expiring duplicate submissions for the same long URL return the existing active short link without burning sequence IDs.
5. **Interactive Client UI**: Embedded single-page web console featuring instant copy, dynamic QR generation, local link history, and API documentation.
6. **Health & Observability**: Integrated Spring Boot Actuator health and liveness probes (`/actuator/health`).

### 2.2 Non-Functional Requirements
- **Low Latency Redirection**: Read redirect latency < 10ms (p99).
- **High Availability**: 99.99% uptime target with stateless application tier.
- **Zero Collision**: Reversible integer-to-Base62 conversion eliminates hash collisions and iterative collision-resolution overhead.
- **Durability**: ACID transactions backed by PostgreSQL with write-ahead logging (WAL).
- **Accessibility & UX**: WCAG 2.1 AA compliant, responsive across all viewports (375px to 1440px+), zero emojis used for structural controls.

---

## 3. Mathematical & Capacity Estimation

### 3.1 Base62 Encoding Space
Base62 uses alphanumeric characters `[0-9a-zA-Z]`:
$$\text{Character Set} = 10 \text{ digits} + 26 \text{ lowercase} + 26 \text{ uppercase} = 62 \text{ characters}$$

| Code Length ($N$) | Total Unique Combinations ($62^N$) | Approximate Scale |
| :---: | :---: | :---: |
| 1 | $62^1 = 62$ | Dev / bootstrap |
| 2 | $62^2 = 3,844$ | Initial sequence |
| 3 | $62^3 = 238,328$ | Small service |
| 4 | $62^4 = 14,776,336$ | ~14.7 Million |
| 5 | $62^5 = 916,132,832$ | ~916 Million |
| 6 | $62^6 = 56,800,235,584$ | ~56.8 Billion |
| 7 | $62^7 = 3,521,614,606,208$ | **~3.52 Trillion** |

A 7-character Base62 string provides over **3.5 trillion** unique URLs. At 1,000 URLs shortened per second, exhaustion would take over **111 years**.

### 3.2 Storage & Throughput Estimates
- **Write QPS**: Projected peak write volume: 500 writes/sec.
- **Read QPS**: Typical URL shorteners experience a 10:1 to 50:1 read-to-write ratio (5,000 – 25,000 reads/sec).
- **Average Record Size**:
  - `id` (BIGINT): 8 bytes
  - `short_code` (VARCHAR(10)): ~10 bytes
  - `long_url` (VARCHAR(2048)): ~100 bytes (avg)
  - `created_at` (TIMESTAMPTZ): 8 bytes
  - `expired_at` (TIMESTAMPTZ): 8 bytes
  - Index overhead: ~64 bytes
  - **Total per record**: ~200 bytes
- **100 Million URLs Storage**: $100{,}000{,}000 \times 200\text{ bytes} \approx 20\text{ GB}$ (easily held in memory or modest NVMe storage).

---

## 4. High-Level Architecture (C4 Model)

### 4.1 System Context & Container Diagram

```mermaid
flowchart TB
    subgraph Clients["Clients"]
        BrowserUser["Web User (Browser)"]
        ApiClient["API Consumer / CI/CD"]
    end

    subgraph AppServer["ShortLink Application Server (Spring Boot 4.1 / Port 8080)"]
        StaticServer["Static Resource Engine\n(/, /css, /js, /favicon.svg)"]
        UrlController["UrlController\n(REST & Redirect Handler)"]
        UrlService["UrlService\n(Validation, Deduplication, Expiry)"]
        Base62Gen["FeistelBase62Generator\n(Feistel Cipher PRP & Base62 Encoder)"]
        Actuator["Spring Actuator\n(/actuator/health)"]
    end

    subgraph DataTier["Data Tier"]
        PG[(PostgreSQL 18.2)]
        Sequence[("url_id_seq (64-bit Atomic Sequence)")]
        UrlTable[("urls Table & Indexes")]
    end

    BrowserUser -->|"1. GET / (UI Assets)"| StaticServer
    BrowserUser -->|"2. POST /api/urls"| UrlController
    BrowserUser -->|"3. GET /{shortCode}"| UrlController
    ApiClient -->|"POST /api/urls"| UrlController

    UrlController --> UrlService
    UrlController -.->|"Health Checks"| Actuator
    UrlService --> Base62Gen
    UrlService -->|"Acquire Sequence & CRUD"| PG
    PG --- Sequence
    PG --- UrlTable
```

---

## 5. End-to-End Data Flows

### 5.1 URL Creation & Deduplication Flow
```mermaid
sequenceDiagram
    autonumber
    actor Client as Client / Browser
    participant Controller as UrlController
    participant Service as UrlService
    participant Repo as UrlRepository
    participant DB as PostgreSQL (devify)

    Client->>Controller: POST /api/urls { url, expiresAt }
    Controller->>Service: shortenUrl(request, baseUrl)
    Service->>Service: validateAndNormalizeUrl()
    
    alt expiresAt is null (Permanent URL)
        Service->>Repo: findByLongUrlAndExpiredAtIsNull(url)
        Repo->>DB: Query unique partial index uk_urls_active_long_url
        opt Existing Active Mapping Found
            DB-->>Repo: UrlMapping
            Repo-->>Service: Optional.of(mapping)
            Service-->>Controller: CreateUrlResponse (reused shortUrl)
            Controller-->>Client: 201 Created (Cached)
        end
    end

    Service->>Repo: getNextSequenceId()
    Repo->>DB: SELECT nextval('url_id_seq')
    DB-->>Repo: Long id (e.g. 100)
    Repo-->>Service: 100
    Service->>Service: FeistelBase62Generator.generate(100) -> "8QKHXMz"
    Service->>Repo: save(UrlMapping)
    Repo->>DB: INSERT INTO urls (id, short_code, long_url, created_at, expired_at)
    DB-->>Repo: Success
    Service-->>Controller: CreateUrlResponse
    Controller-->>Client: 201 Created { shortCode, shortUrl, ... }
```

### 5.2 Redirection & Expiration Flow
```mermaid
sequenceDiagram
    autonumber
    actor User as Browser / Mobile User
    participant Controller as UrlController
    participant Service as UrlService
    participant Repo as UrlRepository
    participant DB as PostgreSQL

    User->>Controller: GET /{shortCode:[a-zA-Z0-9]{1,10}}
    Controller->>Service: getOriginalUrl(shortCode)
    Service->>Repo: findByShortCode(shortCode)
    Repo->>DB: SELECT * FROM urls WHERE short_code = ?
    
    alt Short Code Not Found
        DB-->>Repo: Empty
        Repo-->>Service: Optional.empty()
        Service-->>Controller: throw UrlNotFoundException
        Controller-->>User: 404 Not Found { message, timestamp }
    else Short Code Found
        DB-->>Repo: UrlMapping
        Repo-->>Service: Optional.of(mapping)
        alt expired_at != null AND expired_at < Instant.now()
            Service-->>Controller: throw UrlExpiredException
            Controller-->>User: 410 Gone { message, timestamp }
        else Link Is Active
            Service-->>Controller: Return longUrl
            Controller-->>User: HTTP 302 Found (Location: longUrl)
        end
    end
```

---

## 6. Resilience, Scalability & Future Enhancements

1. **Distributed Sequence Generation**:
   - Currently, sequence generation relies on PostgreSQL's atomic sequence `url_id_seq`.
   - For multi-region multi-master deployments, range-based allocation (e.g. Node 1 gets IDs $1 \dots 1{,}000{,}000$, Node 2 gets $1{,}000{,}001 \dots 2{,}000{,}000$) or Twitter Snowflake can be configured without altering the Base62 generator.
2. **Caching Layer (Redis / Caffeine)**:
   - A distributed Redis cache or local Caffeine cache fronting `findByShortCode` handles the 80/20 power law of hot link redirects, dropping DB read traffic by >95%.
3. **Analytics & Click Tracking**:
   - Asynchronous click event streaming via Kafka / RabbitMQ or Spring `@Async` event publishers to record IP, user agent, referrer, and timestamps without impeding the HTTP 302 redirect path.
