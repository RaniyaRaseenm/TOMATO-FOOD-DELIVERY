# 05 — Module M1: Authentication & Authorization (JWT + Roles)

> **Status:** **Implemented & Verified** — Maven build (`BUILD SUCCESS`), `54/54` tests passing (including `47` M1/catalog/security tests), and `29` live HTTP assertions + PostgreSQL checks verified on port `8081` against PostgreSQL `16.16` and Redis `7.4.12`.
> **PDF Priority:** High | **Estimated Marks Category:** `API and ...` (10 marks, shared with core APIs)

---

## 1. Purpose

Prove **who** is making a request (**authentication**) and verify **what** they are allowed to do (**authorization**).

Real-world analogy: At an airport, showing your passport proves who you are (authentication). Your boarding pass decides whether you can enter the pilot's cockpit, the lounge, or economy class (authorization).

---

## 2. Requirements from the PDF (p. 4)

- Four roles:
  1. `CUSTOMER`
  2. `RESTAURANT`
  3. `RIDER`
  4. `ADMIN`
- Use **Spring Security** and **JWT**.
- Explicit access control examples:
  - A **customer** must **not** be able to update a rider's location.
  - A **rider** must **not** be able to access another rider's offers.

*(Additional natural ownership rules: a customer can only view/track/ask AI about their own orders; a restaurant can only accept/ready orders belonging to their own restaurant; admin has oversight.)*

---

## 3. Complete Workflow (Implemented)

```mermaid
sequenceDiagram
    participant U as User (Customer/Restaurant/Rider/Admin)
    participant API as Spring Boot Security Filter
    participant Auth as Auth Service
    participant DB as PostgreSQL (users)

    U->>API: POST /api/auth/login (email, password)
    API->>Auth: Verify credentials (BCrypt)
    Auth->>DB: SELECT user by email
    DB-->>Auth: user (id, password_hash, role)
    Auth-->>U: 200 OK { accessToken: "<JWT>", role: "RIDER" }

    Note over U,API: Subsequent protected request
    U->>API: POST /api/riders/location (Authorization: Bearer <JWT>)
    API->>API: Validate JWT signature & expiry
    API->>API: Check role == RIDER
    alt Role is CUSTOMER
        API-->>U: 403 Forbidden
    else Role is RIDER
        API->>API: Use userId from JWT (not request body!)
        API-->>U: 200 OK
    end
```

---

## 4. Two Layers of Authorization (Beginner Tip!)

1. **Role-based check (Coarse-grained):** *"Is this caller a `RIDER`?"*
   - Blocks a `CUSTOMER` from calling `POST /api/riders/location` (`403 Forbidden`).
2. **Ownership check (Fine-grained / IDOR prevention):** *"Does this specific offer or order belong to this specific logged-in user?"*
   - Blocks **Rider B** from calling `GET /api/offers/{riderA_offerId}` even though Rider B *also* has the `RIDER` role!

---

## 5. Files and Classes Involved

**Auth & Security (`com.tomato.auth`, `com.tomato.config`, `com.tomato.common.exception`):**
- [SecurityConfig.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/config/SecurityConfig.java) — stateless `SecurityFilterChain`, `@EnableMethodSecurity`, `BCryptPasswordEncoder`, public/admin route rules
- [User.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/User.java), [UserRole.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/UserRole.java), [UserRepository.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/UserRepository.java)
- [TomatoUserDetails.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/TomatoUserDetails.java) — authenticated principal carrying `userId`, `email`, `fullName`, and `ROLE_<role>` authority
- [JwtService.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/JwtService.java) — HS256 signing & verification (requires >= 32-byte secret)
- [JwtAuthenticationFilter.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/JwtAuthenticationFilter.java) — parses `Authorization: Bearer <JWT>` once per request
- [RestAuthenticationEntryPoint.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/RestAuthenticationEntryPoint.java) — JSON `401 Unauthorized` handler
- [RestAccessDeniedHandler.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/RestAccessDeniedHandler.java) — JSON `403 Forbidden` handler
- [SecurityUtils.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/SecurityUtils.java) — `getCurrentUser()`, `isAdmin()`, `assertOwnerOrAdmin(...)`
- [AuthService.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/AuthService.java), [AuthController.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/AuthController.java), [AdminController.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/AdminController.java), [AdminBootstrapRunner.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/auth/AdminBootstrapRunner.java)
- DTOs: `RegisterRequest`, `LoginRequest`, `AuthResponse`, `UserSummaryResponse`
- Exceptions: `BadRequestException`, `UnauthorizedException`, `ForbiddenException`, updated [GlobalExceptionHandler.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/common/exception/GlobalExceptionHandler.java) (handles `AccessDeniedException`, `AuthenticationException`, and `MethodArgumentTypeMismatchException`)

**Supporting Catalog & Rider Provisioning (`com.tomato.restaurant`, `com.tomato.rider`):**
- [Rider.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/rider/Rider.java), [RiderAvailabilityStatus.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/rider/RiderAvailabilityStatus.java), [RiderRepository.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/rider/RiderRepository.java)
- [Restaurant.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/restaurant/Restaurant.java), [MenuItem.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/restaurant/MenuItem.java), `RestaurantRepository`, `MenuItemRepository`
- [RestaurantService.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/restaurant/RestaurantService.java) — catalog CRUD + ownership enforcement (`assertOwnerOrAdmin`)
- [RestaurantController.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/restaurant/RestaurantController.java) — `/api/restaurants` endpoints with `@PreAuthorize`
- [SampleDataSeeder.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/restaurant/SampleDataSeeder.java) — idempotent seeder for `ABC Restaurant` (4 items) and `Spice Route Kitchen` (3 items)
- DTOs: `RestaurantRequest` (validated `@NotNull` `latitude`/`longitude`), `RestaurantResponse`, `MenuItemRequest`, `MenuItemResponse`

## 6. Important Methods and Their Responsibilities

- `AuthService.register(RegisterRequest)` — rejects `ADMIN` self-registration (`403`), checks case-insensitive duplicate email (`409`), hashes password with BCrypt, persists `User`, auto-creates `Rider` (`OFFLINE`, capacity `tomato.rider.max-capacity-default`) for `RIDER` accounts, and returns signed JWT.
- `AuthService.login(LoginRequest)` — looks up user ignoring email case, checks BCrypt match, throws identical `401 "Invalid email or password"` for missing user or wrong password (prevents account enumeration).
- `JwtService.generateToken(User)` / `parseAndValidate(String)` — HS256 token issuance and verification requiring `sub`, `email`, and `role` claims and a secret >= 32 bytes.
- `SecurityUtils.assertOwnerOrAdmin(UUID ownerUserId, TomatoUserDetails caller, String message)` — throws `403 ForbiddenException` unless caller is `ADMIN` or matches `ownerUserId`.
- `RestaurantService.updateRestaurant`, `addMenuItem`, `updateMenuItem` — verify restaurant exists (`404`), call `SecurityUtils.assertOwnerOrAdmin(...)` (`403` for non-owners), and scope menu item updates via `findByIdAndRestaurantId`.

## 7. API Request and Response Examples

Verified live on `http://localhost:8081`:
- `POST /api/auth/register` -> `{ fullName, email, password, role }` -> `201 Created` `{ accessToken, tokenType: "Bearer", expiresInMs, user: { id, email, fullName, role, createdAt } }`
- `POST /api/auth/register` with `role: "ADMIN"` -> `403 Forbidden`
- `POST /api/auth/register` with duplicate email (case-insensitive) -> `409 Conflict`
- `POST /api/auth/login` -> `{ email, password }` -> `200 OK` `{ accessToken, tokenType: "Bearer", expiresInMs, user }`
- `GET /api/auth/me` without/with tampered JWT -> `401 Unauthorized` (JSON `ApiErrorResponse`)
- `GET /api/admin/users` as `CUSTOMER` -> `403 Forbidden`; as bootstrapped `ADMIN` -> `200 OK`
- `GET /api/restaurants` & `GET /api/restaurants/{id}/menu` as `CUSTOMER` -> `200 OK` (`ABC Restaurant` with 4 items, `Spice Route Kitchen` with 3 items)
- `PUT /api/restaurants/{spiceId}` or `POST /api/restaurants/{spiceId}/menu` by `abc.owner@tomato.local` -> `403 Forbidden` (IDOR defense verified)
- `GET /api/restaurants/not-a-uuid` -> `400 Bad Request` (`Invalid value for parameter 'id'`)

## 8. Database Tables Involved

- `users` (primary)
- `riders` (auto-created when a `RIDER` registers; defaults: `is_online=false`, `availability_status='OFFLINE'`, `active_order_count=0`, `max_capacity=2`)
- `restaurants` (linked via `owner_user_id` for `RESTAURANT` users)
- `menu_items` (linked via `restaurant_id`)

## 9. How the Implementation Works Step by Step

1. **Startup & Seeding:** Flyway validates `V1__initial_schema.sql`; Hibernate validates JPA mappings (`ddl-auto: validate`). When `TOMATO_SEED_ENABLED=true`, `SampleDataSeeder` idempotently seeds two `RESTAURANT` owner accounts, `ABC Restaurant` (4 menu items), and `Spice Route Kitchen` (3 menu items). When `ADMIN_BOOTSTRAP_ENABLED=true`, `AdminBootstrapRunner` idempotently creates an `ADMIN` account from environment variables.
2. **Registration / Login:** Client calls `/api/auth/register` or `/api/auth/login`. `AuthService` normalizes email to lowercase, enforces BCrypt hashing, blocks `ADMIN` self-registration, provisions a `Rider` profile for riders, and issues an HS256 JWT.
3. **Request Authentication:** On every protected request, `JwtAuthenticationFilter` reads `Authorization: Bearer <token>`, calls `JwtService.parseAndValidate`, and stores `TomatoUserDetails` in `SecurityContextHolder`. Invalid/missing/expired tokens leave the request unauthenticated so `RestAuthenticationEntryPoint` writes a JSON `401`.
4. **Role & Ownership Authorization:** `SecurityConfig` restricts `/api/admin/**` to `ADMIN`. Controller methods enforce `@PreAuthorize` role rules, returning JSON `403` via `GlobalExceptionHandler` on denial. Service methods call `SecurityUtils.assertOwnerOrAdmin` to prevent IDOR edits across restaurants/menus.

## 10. Why Particular Technical Decisions Were Made

- **Stateless JWT over server sessions:** Scales horizontally across multiple containers without shared session storage.
- **BCrypt password hashing:** Intentionally slow and salted so leaked password hashes can't be reversed easily.
- **Never trust `userId` / `riderId` from request body:** Always derive the acting user from the signed JWT inside `SecurityContext`.
- **Keep `/api/payments/webhook` outside JWT auth:** External payment providers don't log in with user JWTs — M6 authenticates them via HMAC-SHA256 signature instead.

## 11. Possible Errors and Edge Cases

- Missing or malformed `Authorization` header -> `401 Unauthorized`
- Expired JWT token -> `401 Unauthorized`
- Tampered JWT payload (signature mismatch) -> `401 Unauthorized`
- Duplicate email on registration -> `409 Conflict`
- Self-registering as `ADMIN` -> **blocked** (Admin accounts should be seeded or created only by another Admin)
- Rider accessing another rider's offer (IDOR) -> `403 Forbidden`
- SSE browser limitation note: Standard browser `EventSource` cannot send custom `Authorization` headers; we should document how API clients use Bearer header (and note token handling options if a browser frontend is added later).

## 12. Tests and Their Results

**Maven Build (`mvn -B clean package`):** `BUILD SUCCESS` (`32.105 s`) — **`54` tests run, `0` failures, `0` errors, `0` skipped**:

| Test Class | Tests | Result | Coverage |
| --- | --- | --- | --- |
| `JwtServiceTest` | `5` | PASS | Token sign/parse, expiry, wrong-key tamper, missing claims, short secret |
| `AuthServiceTest` | `9` | PASS | Customer/Rider signup, auto `Rider` row, blocked `ADMIN` (`403`), duplicate email (`409`), login success/wrong-password/unknown-email (`401`), `/me` not found, user list |
| `AdminBootstrapRunnerTest` | `3` | PASS | Creates admin when missing, idempotent skip, rejects < 8-char password |
| `AuthSecurityWebMvcTest` | `11` | PASS | Real JWT filter chain: public register/login, validation `400`, `ADMIN` block `403`, `/me` `401`/`200`, tampered & expired JWT `401`, `/api/admin/users` `401`/`403`/`200` |
| `RestaurantServiceTest` | `8` | PASS | Caller-derived owner, owner/admin updates, cross-owner `403`, menu add/update, restaurant-scoped `404` |
| `RestaurantSecurityWebMvcTest` | `6` | PASS | Auth `401`, customer read `200`, customer/rider write `403`, owner create `201`, missing lat/lng `400`, invalid UUID `400`, cross-owner `403` |
| `SampleDataSeederTest` | `3` | PASS | Skips short password, seeds 2 restaurants + 7 items, idempotent rerun |
| `HealthEndpointSecurityTest` | `2` | PASS | Updated for JWT filter chain: `/api/health` public `200`, unauthenticated `/api/orders/101` JSON `401` |
| `HealthCheckControllerTest`, `GlobalExceptionHandlerTest`, `TomatoPropertiesTest` | `7` | PASS | Phase 0 unit tests preserved and passing |

**Live HTTP Verification (Port `8081` against Docker PostgreSQL `16.16` & Redis `7.4.12`):**
- **`29/29` HTTP assertions passed** covering health (`200`), unauthenticated `401`, `ADMIN` self-register block (`403`), customer/rider register (`201`), duplicate email (`409`), DB-verified `riders` auto-provision (`OFFLINE,2,0`), wrong password (`401`), login (`200`), `/api/auth/me` valid (`200`) and tampered (`401`), `/api/admin/users` (`403` customer, `200` bootstrapped admin), seeded `ABC Restaurant` (4 items) & `Spice Route Kitchen` (3 items), `CUSTOMER`/`RIDER` catalog write blocks (`403`), invalid UUID (`400`), missing coordinates (`400`), cross-owner restaurant/menu edit blocks (`403`), and owner menu add (`201`) / update (`200`).
- Temporary smoke-test users, rider row, and temp menu item were deleted after verification, leaving only the clean seeded catalog.

## 13. Real-World Example

On Swiggy/Zomato, Rider #12 logs into the rider app and receives a JWT containing `sub=rider-12, role=RIDER`. If someone steals a `CUSTOMER` JWT and tries to send fake GPS pings for Rider #12, the server rejects it immediately with `403 Forbidden`. If Rider #12 tries to guess Offer ID `#999` belonging to Rider #45, the ownership check rejects it with `403 Forbidden`.

