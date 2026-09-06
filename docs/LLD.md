# Low-Level Design (LLD) — ShortLink Engine

## 1. Package & Class Structure

The application is structured following the clean layered architecture pattern:

```
com.example.ShortUrl
├── DemoApplication.java                     # Spring Boot Application Entrypoint
├── config/                                  # Spring Configuration Beans
├── controller/
│   └── UrlController.java                  # REST Controller for API & Redirection
├── dto/
│   ├── CreateUrlRequest.java               # Incoming creation payload
│   ├── CreateUrlResponse.java              # Outgoing success payload
│   └── ErrorResponse.java                  # Unified error contract
├── entity/
│   └── UrlMapping.java                     # JPA Entity mapping to `urls` table
├── exception/
│   ├── GlobalExceptionHandler.java         # @RestControllerAdvice centralized error handler
│   └── UrlException.java                   # Domain exception definitions
├── generator/
│   ├── ShortCodeGenerator.java             # Generator interface
│   └── SequentialBase62Generator.java      # Base62 implementation
├── repository/
│   └── UrlRepository.java                  # Spring Data JPA Repository + Native Sequence Query
└── service/
    └── UrlService.java                     # Core Business Logic & URL Normalization
```

---

## 2. Class Diagram

```mermaid
classDiagram
    direction TB

    class ShortCodeGenerator {
        <<interface>>
        +generate(long id) String
    }

    class SequentialBase62Generator {
        -String BASE62$
        +generate(long id) String
    }

    ShortCodeGenerator <|.. SequentialBase62Generator

    class UrlRepository {
        <<interface>>
        +findByShortCode(String shortCode) Optional~UrlMapping~
        +findByLongUrlAndExpiredAtIsNull(String longUrl) Optional~UrlMapping~
        +existsByShortCode(String shortCode) boolean
        +getNextSequenceId() Long
    }

    class UrlMapping {
        -Long id
        -String shortCode
        -String longUrl
        -Instant createdAt
        -Instant expiredAt
        +getId() Long
        +getShortCode() String
        +getLongUrl() String
        +getCreatedAt() Instant
        +getExpiredAt() Instant
    }

    class UrlService {
        -UrlRepository urlRepository
        -ShortCodeGenerator shortCodeGenerator
        +shortenUrl(CreateUrlRequest request, String baseUrl) CreateUrlResponse
        +getOriginalUrl(String shortCode) String
        -validateAndNormalizeUrl(String rawUrl) String
        -toResponse(UrlMapping mapping, String baseUrl) CreateUrlResponse
    }

    class UrlController {
        -UrlService urlService
        +shortenUrl(CreateUrlRequest request, HttpServletRequest httpRequest) ResponseEntity~CreateUrlResponse~
        +redirect(String shortCode) ResponseEntity~Void~
    }

    class GlobalExceptionHandler {
        +handleInvalidUrl(InvalidUrlException ex) ResponseEntity~ErrorResponse~
        +handleNotFound(UrlNotFoundException ex) ResponseEntity~ErrorResponse~
        +handleExpired(UrlExpiredException ex) ResponseEntity~ErrorResponse~
        +handleGeneral(Exception ex) ResponseEntity~ErrorResponse~
    }

    UrlController --> UrlService : invokes
    UrlService --> UrlRepository : persists / queries
    UrlService --> ShortCodeGenerator : generates codes
    UrlRepository ..> UrlMapping : manages
    GlobalExceptionHandler ..> UrlController : advises
```

---

## 3. Database Schema & Migration Specification

Migration script: `src/main/resources/db/migration/V1__create_urls_table.sql`

```sql
-- 1. Create atomic 64-bit sequence counter
CREATE SEQUENCE url_id_seq
    START WITH 1 
    INCREMENT BY 1;

-- 2. Create URLs storage table
CREATE TABLE urls (
    id BIGINT PRIMARY KEY DEFAULT nextval('url_id_seq'),
    short_code VARCHAR(10) NOT NULL,
    long_url VARCHAR(2048) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expired_at TIMESTAMPTZ,
    CONSTRAINT uk_urls_short_code UNIQUE (short_code)
);

-- 3. Partial Unique Index for active non-expiring URLs
CREATE UNIQUE INDEX uk_urls_active_long_url 
    ON urls(long_url)
    WHERE expired_at IS NULL;
```

### Schema Design Rationale:
- **`id BIGINT`**: Corresponds to PostgreSQL 64-bit integer, providing up to $9.22 \times 10^{18}$ values before rollover.
- **`short_code VARCHAR(10)`**: Bounded to 10 characters, sufficient to support over $62^{10} \approx 8.39 \times 10^{17}$ unique Base62 codes.
- **`long_url VARCHAR(2048)`**: Complies with RFC 2616 and modern browser URL limits (2,048 characters).
- **`uk_urls_active_long_url` (Partial Index)**: Ensures zero storage bloat and instant $O(\log N)$ deduplication for permanent URLs without locking out re-shortening of expired links.

---

## 4. API Specification & Data Contracts

### 4.1 Create Short URL
- **Endpoint**: `POST /api/urls`
- **Content-Type**: `application/json`
- **Request Body**:
  ```json
  {
    "url": "https://example.com/deep/path/target",
    "expiresAt": "2026-09-07T18:00:00Z" // null for permanent
  }
  ```
- **Response**: `201 Created`
  ```json
  {
    "shortCode": "3",
    "shortUrl": "http://localhost:8080/3",
    "originalUrl": "https://example.com/deep/path/target",
    "expiresAt": "2026-09-07T18:00:00Z"
  }
  ```

### 4.2 Redirect to Target URL
- **Endpoint**: `GET /{shortCode:[a-zA-Z0-9]{1,10}}`
- **Path Parameter**: `shortCode` (1 to 10 alphanumeric characters)
- **Response**: `302 Found`
  - Header: `Location: https://example.com/deep/path/target`
- **Note on Route Constraint**: The regex `[a-zA-Z0-9]{1,10}` prevents path collisions with static files like `/favicon.svg`, `/index.html`, `/css/style.css`, and `/js/app.js`.

### 4.3 Error Response Matrix
Unified error contract returned by `GlobalExceptionHandler`:
```json
{
  "message": "Detailed error explanation",
  "timestamp": "2026-09-06T18:04:14.351Z"
}
```

| Exception | Condition | HTTP Status | Response Payload |
| :--- | :--- | :---: | :--- |
| `InvalidUrlException` | URL is empty, missing host, or not HTTP/HTTPS | **400 Bad Request** | `{"message": "URL must use HTTP or HTTPS protocol", ...}` |
| `UrlNotFoundException` | `shortCode` does not exist in DB | **404 Not Found** | `{"message": "Short URL not found for code: xyz", ...}` |
| `UrlExpiredException` | `expiredAt` is in the past | **410 Gone** | `{"message": "Short URL has expired", ...}` |
| `Exception` | Unhandled runtime errors | **500 Internal Error** | `{"message": "Internal server error", ...}` |

---

## 5. Sequential Base62 Generator Logic

Located in [SequentialBase62Generator.java](file:///d:/urlshortner/src/main/java/com/example/ShortUrl/generator/SequentialBase62Generator.java):

```java
public class SequentialBase62Generator implements ShortCodeGenerator {
    private static final String BASE62 = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";

    @Override
    public String generate(long id) {
        if (id <= 0) return "0";
        StringBuilder sb = new StringBuilder();
        while (id > 0) {
            sb.append(BASE62.charAt((int) (id % 62)));
            id /= 62;
        }
        return sb.reverse().toString();
    }
}
```

### Conversion Example:
- Sequence ID: `125`
  - $125 \pmod{62} = 1 \implies \text{BASE62}[1] = \text{'1'}$
  - $\lfloor 125 / 62 \rfloor = 2$
  - $2 \pmod{62} = 2 \implies \text{BASE62}[2] = \text{'2'}$
  - Reversed result: `"21"`

---

## 6. Frontend Architecture & Client-Side Engine

### 6.1 State Flow (`app.js`)
```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Typing: User inputs URL
    Typing --> Validating: Submit clicked
    Validating --> Submitting: Regex & Protocol Check OK
    Validating --> FeedbackError: Invalid URL
    Submitting --> ResultSuccess: POST /api/urls (201 Created)
    Submitting --> ServerError: 4xx / 5xx Response
    ResultSuccess --> Idle: Save to localStorage & render QR
```

### 6.2 Client-Side QR Generator
- Implements **ISO/IEC 18004 Type 1-10 QR Codes** directly in JavaScript.
- Computes Version capacity, bit stream padding (`0xEC`, `0x11`), 3 Position Detection Patterns (Finders), Timing Bars, and standard Mask `(row + col) % 2 == 0`.
- Renders to either:
  1. `<svg>` string with crisp pixel-aligned path bounds (`shape-rendering="crispEdges"`).
  2. HTML5 `<canvas>` rendering 2D contexts for PNG blob exports.
- **Zero CDN or external network requests**: 100% private, tracking-free, and works offline.

### 6.3 Local Storage Schema (`shortlink_history_v1`)
Stored as a JSON array (capped at 50 most recent items):
```typescript
interface HistoryItem {
  shortCode: string;
  shortUrl: string;
  originalUrl: string;
  expiresAt: string | null; // ISO 8601 string or null
  createdAt: string;        // ISO 8601 string
}
```
