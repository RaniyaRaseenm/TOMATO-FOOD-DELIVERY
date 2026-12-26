# 13 — Deployment Guide (Docker)

> **Status:** **Phase 8 Complete — PostgreSQL 16, Redis 7, Flyway `V1`–`V4`, Maven Wrapper (`mvnw` / `mvnw.cmd`, Maven `3.9.16`), production profile (`application-prod.yml` + `ProductionSecurityValidator`), and `docker-compose.yml` verified live on host port `8081`.** `tomato-app`, `tomato-postgres`, and `tomato-redis` are running and `healthy`.

---

## 1. Purpose

Make the entire Tomato stack — **Spring Boot API + PostgreSQL + Redis** — runnable on any machine with a single command, ensuring complete environment consistency (PDF p. 7: *"Docker — Deployment and environment consistency"*).

---

## 2. Container Topology (Implemented)

```mermaid
flowchart LR
    User["Client / Browser / curl\n(localhost:8081)"]
    subgraph DockerNet["Docker Compose Network"]
        App["tomato-app\n(Spring Boot 3 / Java 21)\nContainer 8080 <- Host 8081"]
        PG["tomato-postgres\n(PostgreSQL 16)\nPort 5432"]
        RD["tomato-redis\n(Redis 7, AOF enabled)\nPort 6379"]
    end

    User --> App
    App --> PG
    App --> RD
```

### Services in `docker-compose.yml`
1. **`postgres`:** `postgres:16-alpine` with named volume `tomato_postgres_data` + `healthcheck` (`pg_isready`).
2. **`redis`:** `redis:7-alpine` with AOF persistence (`--appendonly yes`), named volume `tomato_redis_data` + `healthcheck` (`redis-cli ping`).
3. **`app`:** Multi-stage `Dockerfile`:
   - Stage 1 (build): `maven:3.9.9-eclipse-temurin-21` builds the Spring Boot JAR.
   - Stage 2 (runtime): `eclipse-temurin:21-jre-alpine` runs `app.jar` as non-root user `tomato`.
   - Waits for `postgres` and `redis` healthchecks via `depends_on: condition: service_healthy`.
   - Exposes internal port `8080`, mapped to host **`${SERVER_PORT:-8081}:8080`** so local verification does not collide with any service on port `8080`.
   - Healthcheck probes `http://localhost:8080/api/health`.

---

## 3. Environment Variables (Never Commit Real Secrets!)

Copy `.env.example` to `.env` (`.env` is gitignored) for local overrides. All M1–M7 settings are passed through `docker-compose.yml`:

| Variable | Default (Dev) | Purpose |
| --- | --- | --- |
| `SERVER_PORT` | `8081` | Host port mapped to container port `8080` |
| `SPRING_PROFILES_ACTIVE` | `default` | Set to `prod` in production (`application-prod.yml`) |
| `POSTGRES_DB` / `POSTGRES_USER` / `POSTGRES_PASSWORD` | `tomato` / `tomato` / `tomato_local_dev_password` | PostgreSQL container credentials |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://postgres:5432/tomato` | PostgreSQL JDBC URL inside Docker network |
| `SPRING_DATA_REDIS_HOST` / `SPRING_DATA_REDIS_PORT` | `redis` / `6379` | Redis host/port inside Docker network |
| `JWT_SECRET` | dev placeholder *(blocked in `prod`)* | Signs & verifies HS256 JWTs (`>= 32` bytes) |
| `JWT_EXPIRATION_MS` | `86400000` (24h) | Token expiry |
| `ADMIN_BOOTSTRAP_ENABLED` / `EMAIL` / `PASSWORD` / `FULL_NAME` | `false` / `admin@tomato.local` / *(empty)* / `Tomato Admin` | Optional idempotent `ADMIN` bootstrap |
| `TOMATO_SEED_ENABLED` / `SEED_DEMO_OWNER_PASSWORD` | `true` (`false` in `prod`) / `demo_restaurant_local_password` | Optional idempotent demo catalog seeding |
| `ORDER_REQUIRE_PAYMENT_BEFORE_ACCEPT` / `ORDER_IDEMPOTENCY_TTL_HOURS` | `true` / `24` | M2 payment gate & idempotency TTL |
| `RIDER_MAX_CAPACITY_DEFAULT` / `OFFLINE_THRESHOLD_SECONDS` / `OFFLINE_CHECK_INTERVAL_MS` | `2` / `60` / `10000` | M3/M4 rider capacity & offline detection |
| `DISPATCH_*` | `30s` timeout, `5->20km` radius, `10->60s` backoff, `stream-enabled=true` | M4 dispatch engine & Redis Streams tuning |
| `TRACKING_*` | `25 km/h`, `1.3x` factor, `3m` buffer, `pubsub-enabled=true` | M5 ETA, SSE & Redis Pub/Sub tuning |
| `PAYMENT_WEBHOOK_SECRET` / `PAYMENT_WEBHOOK_MAX_AGE_SECONDS` | dev placeholder *(blocked in `prod`)* / `300` | M6 HMAC-SHA256 secret & replay window |
| `AI_PROVIDER_TYPE` | `none` | M7: `none` (grounded fallback) or `openai` / `openai-compatible` |
| `AI_PROVIDER_API_KEY` | *(empty)* | Optional LLM API key (never logged) |
| `AI_PROVIDER_BASE_URL` | *(empty)* | Optional OpenAI-compatible base URL |
| `AI_PROVIDER_MODEL` | *(empty)* | Optional LLM model name |

*(All 4 `AI_PROVIDER_*` variables must be supplied together to enable `OpenAiCompatibleLlmClient`.)*

---

## 4. Java 21, Maven Wrapper & Startup Commands

Files:
- [Dockerfile](file:///c:/TOMATO-FOOD-DELIVERY/Dockerfile) — 2-stage build (`maven:3.9.9-eclipse-temurin-21` -> `eclipse-temurin:21-jre-alpine`, non-root user `tomato`)
- [docker-compose.yml](file:///c:/TOMATO-FOOD-DELIVERY/docker-compose.yml) — `postgres:16-alpine`, `redis:7-alpine`, and `app` passing all M1–M7 env vars
- [.env.example](file:///c:/TOMATO-FOOD-DELIVERY/.env.example) — safe environment variable template
- [mvnw](file:///c:/TOMATO-FOOD-DELIVERY/mvnw), [mvnw.cmd](file:///c:/TOMATO-FOOD-DELIVERY/mvnw.cmd), `.mvn/wrapper/maven-wrapper.properties` — Maven Wrapper pinned to Maven `3.9.16`

**Java 21 setup (Windows PowerShell):**
If the default `java` on `PATH` is older than JDK 21 (e.g., JDK 17 on this workstation), point `JAVA_HOME` to JDK 21 before running the wrapper:
```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot"
.\mvnw.cmd test
.\mvnw.cmd package -DskipTests
```

**On Linux / macOS:**
```bash
./mvnw test
./mvnw package -DskipTests
```

**Docker Compose commands:**
- Validate config: `docker compose config --quiet`
- Start PostgreSQL & Redis only: `docker compose up -d postgres redis --wait`
- Build & start full stack (host port `8081`): `docker compose up --build -d`
- Check status: `docker compose ps`
- Check health: `curl http://localhost:8081/api/health`
- View logs: `docker compose logs -f app`
- Stop cleanly (preserves volumes): `docker compose down`

> **Safety Note:** Avoid `docker compose down -v` unless you intentionally want to wipe all PostgreSQL/Redis data.
> **Port `8080` Note:** On this machine, port `8080` is occupied by an existing `Tomcat10` Windows service. TOMATO binds host port **`8081`** by default in `docker-compose.yml` so it never interferes with port `8080`.

**Database migrations status:**
- Flyway `V1__initial_schema.sql`, `V2__scope_idempotency_key_uniqueness.sql`, `V3__dispatch_tracking.sql`, and `V4__payment_uniqueness_guard.sql` are all applied and preserved (`1:true, 2:true, 3:true, 4:true`).

### Verified Live Docker Deployment Results (Phase 8 — `2026-12-24`)

| Check | Verified Result |
| --- | --- |
| Compose validation | `docker compose config --quiet` exited `0` (valid) |
| Application image | `tomato-food-delivery-app:latest` (`2f140ddb141b`, `428MB`), built `2026-12-24 22:56:31 +0530 IST` |
| `tomato-app` container | `healthy`, non-root user `tomato`, `RestartCount=0`, mapped `0.0.0.0:8081->8080/tcp` and `[::]:8081->8080/tcp` |
| `tomato-postgres` container | `postgres:16-alpine`, `healthy`, `pg_isready` accepting connections on `5432` |
| `tomato-redis` container | `redis:7-alpine`, `healthy`, `redis-cli ping` -> `PONG` on `6379` |
| Volumes preserved | `tomato-food-delivery_tomato_postgres_data`, `tomato-food-delivery_tomato_redis_data` |
| `GET http://localhost:8081/api/health` | `HTTP 200` (`service: "tomato-food-delivery"`, `status: "UP"`, `postgresql: "UP"`, `redis: "UP"`) |
| `GET http://localhost:8081/actuator/health` | `HTTP 200` (`status: "UP"`, `db: UP` PostgreSQL, `redis: UP` `7.4.12`, `diskSpace: UP`, `ping: UP`, `ssl: UP`) |
| Flyway `V1`–`V4` | All 4 migrations validated and applied (`success = t`); schema up to date |
| Final Maven test suite | **`182/182` passed across `43` test classes** (`0` failures, `0` errors, `0` skipped) |
| Port `8080` safety | Left untouched (`Tomcat10`, PID `6004`) |

> **Note:** On restart, `tomato-app` logs `WARN c.tomato.dispatch.DispatchStreamService : Unable to initialize Redis dispatch stream group: Error in execution` because the existing Redis Streams consumer group causes a `BUSYGROUP` error wrapped by Spring Data Redis. Health checks and application startup succeeded.
> **Note:** `ProductionSecurityValidator` was verified via unit tests (`2/2`); no separate live `prod`-profile container startup-failure test was performed in this pass.

---

## 5. Production Hardening (`SPRING_PROFILES_ACTIVE=prod`)

Activating `prod` loads [application-prod.yml](file:///c:/TOMATO-FOOD-DELIVERY/src/main/resources/application-prod.yml) and [ProductionSecurityValidator.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/config/ProductionSecurityValidator.java):
- **Fail-fast secret enforcement:** startup aborts if `JWT_SECRET` or `PAYMENT_WEBHOOK_SECRET` is blank, `< 32` bytes, or matches a known development placeholder.
- **Hibernate SQL formatting disabled:** `hibernate.format_sql: false`.
- **Restricted Actuator health details:** `management.endpoint.health.show-details: never` (with probes enabled).
- **Demo seeding disabled by default:** `TOMATO_SEED_ENABLED=false`.
- **Deployment guidance:** inject secrets via a secrets manager, terminate TLS at a reverse proxy/load balancer, and use managed PostgreSQL (backups/replicas) and managed Redis (persistence/failover).
