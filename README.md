# Snip

Snip is a Java 17 and Spring Boot URL shortener with custom aliases, optional expiry, redirects, and click counts. PostgreSQL stores links and counts. Redis caches destinations after PostgreSQL makes them available, and redirects can fall back to PostgreSQL if Redis is unavailable.

## Run locally

Install Docker with Compose, then run `docker compose up --build --wait`. Open [Snip](http://localhost:8080/) or [Swagger UI](http://localhost:8080/swagger-ui.html). The OpenAPI JSON is available at [`/v3/api-docs`](http://localhost:8080/v3/api-docs).

| Method and path | Behavior |
| --- | --- |
| `POST /api/shorten` | Creates a link from `originalUrl`, with optional `customAlias` and `expiry`. Returns `201` or `409` for an occupied alias. |
| `GET /{shortCode}` | Returns `302` for an active link or `404` for a missing or expired link. |
| `GET /api/analytics/{shortCode}` | Returns the destination, creation and expiry times, and click count. |

Create and analytics requests have separate per-IP token buckets. The defaults are 10 and 60 requests per minute, respectively. A `429` response includes `Retry-After` in seconds. Set `APP_RATE_LIMIT_SHORTEN_PER_MINUTE` and `APP_RATE_LIMIT_ANALYTICS_PER_MINUTE` to change the quotas. Each app instance maintains its own buckets. When running behind a proxy, configure client IP forwarding only through a trusted proxy.

## Test and benchmark

- `mvn test` runs the unit and MVC tests.
- `mvn -Pintegration clean verify` also starts PostgreSQL 15 and Redis 7 through Testcontainers and checks alias races, generated-code retries, expiry, click counts, and the OpenAPI spec. This command requires Docker.
- With the Compose stack running and Node.js 22 installed, run `node scripts/load-test.mjs http://localhost:8080 20 1000`. It warms one link with 20 requests, then measures 1,000 redirects with 20 concurrent clients. It reports successful redirects per second and p50, p95, and p99 latency. The run fails if any redirect fails or the click count differs from the request count.

GitHub Actions runs the tests and benchmark and saves the benchmark JSON as the `load-results` artifact. The workload measures redirects to one cached link on the runner, including contention on that link's PostgreSQL counter. Public network latency, mixed traffic, and multiple app replicas are outside this workload.

### Measured local run

On December 18, 2026, the benchmark ran against Java 17, PostgreSQL 15.20, and Redis 7.2.15 on Windows with a 12-thread Intel Core i5-13420H. The app and Node.js 24.18.0 client ran on the same machine over loopback. Redis held the cached destination.

| Requests | Concurrency | Successful redirects | Clicks recorded | Redirects/sec | p50 | p95 | p99 |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 20 | 1,000 | 1,000 | 171.43 | 100.52 ms | 219.86 ms | 266.73 ms |

## Deploy on Render

Create a Render Blueprint from this repository using `render.yaml`. It defines the Docker web service, PostgreSQL, and a Redis-compatible Render Key Value instance. Select `main` for continuous deployment or the feature branch for a demo from the draft PR. Render watches the selected branch and deploys after CI checks pass. The app uses Render's assigned URL for generated links. Set `APP_SHORTENER_DOMAIN` if you use a custom domain. The bundled free PostgreSQL plan expires after 30 days. [Render free-tier limits](https://render.com/docs/free#free-postgres)
