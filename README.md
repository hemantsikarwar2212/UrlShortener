# ShortLink Engine

> **High-performance, deterministic URL shortening and redirection service powered by Sequential Base62 encoding, PostgreSQL 64-bit sequences, and a modern OLED dark-mode web console.**

[![Java](https://img.shields.io/badge/Java-17%2B-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.1-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-18.2-4169E1?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Flyway](https://img.shields.io/badge/Flyway-10.x-CC0202?logo=flyway&logoColor=white)](https://flywaydb.org/)
[![Build Status](https://img.shields.io/badge/Tests-6%20Passed-22C55E)](#testing--verification)

---

## ✨ Key Features

- **Sequential Base62 Generation**: Generates clean, compact alphanumeric short codes (`[0-9a-zA-Z]`) derived directly from atomic database sequence counters with **zero hash collisions**.
- **Sub-Millisecond Redirection**: Fast `HTTP 302 Found` lookups indexed on `short_code`.
- **Configurable Expiration Lifecycle**: Links can be created permanent or configured with standard TTL presets (**1 Hour**, **24 Hours**, **7 Days**, **30 Days**, or **Custom Date-Time**). Expired links automatically yield `HTTP 410 Gone`.
- **Active URL Deduplication**: Partial unique index on active URLs prevents duplicate entries and saves database storage.
- **Embedded Web Console**:
  - OLED Dark Themme22 designed with [UI/UX Pro Max](docs/HLD.md#2-requirements--system-constraints) design system tokens.
  - One-click copy with animated feedback and accessible toast notifications.
  - **Dynamic Client-Side QR Generator**: Renders scannable vector QR codes with SVG and PNG download capability without any external CDN trackers or dependencies.
  - **Local Link History**: Browser-persisted history with real-time search, quick copy, and individual or bulk deletion.
- **Developer API Playground**: Integrated interactive cURL and JavaScript code snippets dynamically populated from the active host.

---

## 🏛️ Architecture Documentation

Complete architectural documentation is maintained in the [`docs/`](docs/) directory:

- 📘 **[High-Level Design (HLD)](docs/HLD.md)**: System goals, non-functional requirements, capacity analysis ($62^7 = 3.52\text{ Trillion}$ URLs), C4 container diagrams, data flows, and scalability strategy.
- 📙 **[Low-Level Design (LLD)](docs/LLD.md)**: Class hierarchy, database schema, Flyway migrations, API JSON schemas, error response matrix, and client-side QR generator internals.
- 🎨 **[Design System Master (MASTER.md)](design-system/shortlink/MASTER.md)**: Token specifications, color palette, typography scales, spacing units, and accessibility rules.

---

## 🚀 Quick Start

### 1. Prerequisites
- **Java 17** or higher
- **Maven** (or use included `./mvnw`)
- **PostgreSQL** instance running locally or via Docker

### 2. Configure Database & Environment
Set up your PostgreSQL database (default name: `devify`):

```bash
# Example PostgreSQL setup in psql
CREATE DATABASE devify;
```

Optionally override database credentials via environment variables:

| Variable | Description | Default |
| :--- | :--- | :--- |
| `DB_url` | JDBC connection string | `jdbc:postgresql://localhost:5432/devify` |
| `DB_username` | PostgreSQL username | `postgres` |
| `DB_password` | PostgreSQL password | `hemant` |

### 3. Run the Application

```bash
# Windows
./mvnw.cmd spring-boot:run

# Linux / macOS
./mvnw spring-boot:run
```

Once started:
- 🌐 **Web Interface**: [http://localhost:8080/](http://localhost:8080/)
- 🩺 **Health Check**: [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health)

---

## 📡 API Reference

### 1. Create a Short URL

```http
POST /api/urls
Content-Type: application/json
```

#### Request Payload
```json
{
  "url": "https://github.com/hemantsikarwar2212/UrlShortener",
  "expiresAt": "2026-09-07T18:00:00Z"
}
```
*(Note: `expiresAt` is optional. Pass `null` or omit for a permanent link).*

#### Response (`201 Created`)
```json
{
  "shortCode": "3",
  "shortUrl": "http://localhost:8080/3",
  "originalUrl": "https://github.com/hemantsikarwar2212/UrlShortener",
  "expiresAt": "2026-09-07T18:00:00Z"
}
```

#### Quick cURL Command
```bash
curl -X POST "http://localhost:8080/api/urls" \
  -H "Content-Type: application/json" \
  -d '{
    "url": "https://example.com/target",
    "expiresAt": null
  }'
```

---

### 2. Redirect to Original URL

```http
GET /{shortCode}
```

#### Response (`302 Found`)
```http
HTTP/1.1 302 Found
Location: https://example.com/target
```

If the link has expired:
```http
HTTP/1.1 410 Gone
Content-Type: application/json

{
  "message": "Short URL has expired",
  "timestamp": "2026-09-06T18:04:14.351Z"
}
```

---

## 🧪 Testing & Verification

Run the automated test suite with Maven:

```bash
./mvnw.cmd test
```

### Test Coverage Highlights:
- `testBase62Generator`: Verifies deterministic sequence-to-Base62 encoding (`0` $\to$ `"0"`, `62` $\to$ `"10"`).
- `testShortenUrlSuccess`: Validates end-to-end shortening flow with sequence allocation.
- `testShortenUrlReusesExisting`: Ensures duplicate non-expiring URL requests return existing mappings without burning sequence IDs.
- `testInvalidUrlThrows`: Asserts protocol validation (`ftp://` throws `InvalidUrlException`).
- `testExpiredUrlThrows`: Confirms expiration checks return `UrlExpiredException` (mapped to HTTP 410).
- `testNotFoundThrows`: Asserts missing codes return `UrlNotFoundException` (mapped to HTTP 404).

---

## 📂 Project Structure

```
urlshortner/
├── .mvn/                                # Maven wrapper configuration
├── design-system/
│   └── shortlink/
│       └── MASTER.md                    # Persisted UI/UX Pro Max design tokens
├── docs/
│   ├── HLD.md                           # High-Level Design specification
│   └── LLD.md                           # Low-Level Design specification
├── src/
│   ├── main/
│   │   ├── java/com/example/ShortUrl/
│   │   │   ├── DemoApplication.java     # Main application launcher
│   │   │   ├── controller/              # UrlController (REST & Redirects)
│   │   │   ├── dto/                     # Request, Response & Error DTOs
│   │   │   ├── entity/                  # UrlMapping JPA entity
│   │   │   ├── exception/               # GlobalExceptionHandler & Domain exceptions
│   │   │   ├── generator/               # Base62 generator & interfaces
│   │   │   ├── repository/              # UrlRepository (Spring Data JPA)
│   │   │   └── service/                 # UrlService business logic
│   │   └── resources/
│   │       ├── application.yaml         # Spring configuration & datasource
│   │       ├── db/migration/            # Flyway database migrations (V1)
│   │       └── static/                  # Embedded Web Console
│   │           ├── favicon.svg          # Vector brand favicon
│   │           ├── index.html           # Main HTML5 application page
│   │           ├── css/style.css        # OLED dark-mode design system stylesheet
│   │           └── js/app.js            # Client-side API, QR & history logic
│   └── test/
│       └── java/com/example/ShortUrl/
│           └── DemoApplicationTests.java # Unit & integration test suite
├── mvnw & mvnw.cmd                      # Cross-platform Maven wrappers
├── pom.xml                              # Maven dependencies & build plugins
└── README.md                            # Project documentation entry point
```

---

## 📄 License
This project is open source and available under the standard project license.
