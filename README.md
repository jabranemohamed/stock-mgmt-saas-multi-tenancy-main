# Stock Management SaaS — Multi-Tenant

Spring Boot 4 backend for a multi-tenant **stock / inventory management** SaaS. Each tenant owns its own PostgreSQL schema, isolated by Hibernate's `SCHEMA` multi-tenancy mode and a per-request `SET search_path`.

## Features

- Tenant self-registration with admin approval workflow
- Automatic schema provisioning (create schema + apply per-tenant migrations + seed admin user)
- JWT authentication signed with RS256 (asymmetric keys)
- Inventory domain: categories, products, stock movements (IN / OUT)
- OpenAPI 3 documentation via Swagger UI
- Flyway-managed schema for both shared and per-tenant tables

## Tech stack

| Layer            | Choice                                  |
|------------------|-----------------------------------------|
| Language         | Java 17                                 |
| Framework        | Spring Boot 4.0.5 (Web, Data JPA, Security) |
| ORM              | Hibernate (multi-tenancy: `SCHEMA`)     |
| Database         | PostgreSQL 17.5                         |
| Migrations       | Flyway (two-tier: common + tenant)      |
| Auth             | JJWT 0.12.6, RS256                      |
| API docs         | SpringDoc OpenAPI 3                     |
| Build            | Maven Wrapper (`./mvnw`)                |

## Quick start

### Prerequisites

- Java 17+
- Docker / Docker Compose
- The Maven Wrapper is included (`./mvnw`); no global Maven needed

### Run

```bash
# 1. Start PostgreSQL
docker compose up -d

# 2. Configure environment
cp .env.example .env
# then edit .env with your DB credentials and SERVER_PORT

# 3. Run the app
./mvnw spring-boot:run
```

Default URLs:

- API base: `http://localhost:8080`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- Login: `POST /api/v1/auth/login`

All endpoints other than `/api/v1/auth/login` require an `Authorization: Bearer <jwt>` header.

### Environment variables (`.env`)

| Variable                    | Default               | Purpose                       |
|-----------------------------|-----------------------|-------------------------------|
| `SPRING_PROFILES_ACTIVE`    | `dev`                 | Active Spring profile         |
| `DB_HOST`                   | `localhost`           | PostgreSQL host               |
| `DB_PORT`                   | `5432`                | PostgreSQL port               |
| `DB_NAME`                   | `saas-app-db`         | Database name                 |
| `DB_USERNAME`               | `postgres`            | DB user                       |
| `DB_PASSWORD`               | `postgres`            | DB password                   |
| `SERVER_PORT`               | `8080`                | App HTTP port                 |
| `JWT_PRIVATE_KEY_PATH`      | `certs/private_key.pem` | RSA private key (signing)   |
| `JWT_PUBLIC_KEY_PATH`       | `certs/public_key.pem`  | RSA public key (verifying)  |
| `JWT_ACCESS_TOKEN_EXPIRATION` | `86400000`          | Token TTL in milliseconds     |

## Project structure

```
src/main/java/com/mhj/saas/
├── auth/           # Login, registration, auth services and DTOs
├── common/         # Shared response wrappers and utilities
├── config/         # Multi-tenancy plumbing, JPA auditing, caching
├── controllers/    # REST controllers
├── entities/       # JPA entities + enums (TenantStatus, TypeMvt, UserRole)
├── exceptions/     # Custom exceptions and global handler
├── mappers/        # Entity <-> DTO mappers
├── properties/     # @ConfigurationProperties
├── repositories/   # Spring Data JPA repositories
├── requests/       # Request DTOs
├── responses/      # Response DTOs
├── security/       # Spring Security config, JWT service, JWT filter
└── services/       # Business services (+ impl/)

src/main/resources/
├── application.yml
├── certs/                          # RSA key pair for JWT
└── db/migration/
    ├── common/V1__Init_Common_Tables.sql  # applied to `public`
    └── tenant/V1__Init_DB_For_Tenant.sql  # applied per tenant
```

## Multi-tenancy — how it works

### Strategy: shared database, one PostgreSQL schema per tenant

The application runs against a **single PostgreSQL database** and a **single Spring Boot instance**, but each tenant owns a dedicated schema named `tenant_<company_code>` (e.g. `tenant_acme`). Cross-tenant metadata — the list of tenants themselves and their global users — lives in the `public` schema.

**Why schema-per-tenant**

- Strong isolation: a missing `WHERE tenant_id = ?` in application code cannot leak data, because tables in another tenant's schema are not on the connection's `search_path`.
- Easy per-tenant operations: backup, restore, drop, or export a single tenant by acting on one schema.
- One connection pool, one app instance — cheaper than database-per-tenant.

**Trade-offs**

- More schemas means more objects for PostgreSQL to track; this approach scales well to hundreds / low thousands of tenants but not millions.
- Schema migrations must be replayed against every existing tenant when the per-tenant model changes.

### End-to-end request flow

```
HTTP request (Authorization: Bearer <jwt>)
       │
       ▼
JwtAuthenticationFilter        — validates JWT, extracts `tenant_id` claim
       │
       ▼
TenantSchemaResolver           — SELECT company_code FROM public.tenants WHERE id = ?
       │                         schema = "tenant_" + company_code.toLowerCase()  (cached)
       ▼
TenantContext (ThreadLocal)    — stores currentTenant + currentSchema
       │
       ▼
Hibernate
   ├─ CurrentTenantIdentifierResolverImpl  → returns the schema from TenantContext
   └─ MultiTenantConnectionProviderImpl    → SET search_path TO <schema>, public
       │
       ▼
PostgreSQL executes the query inside the tenant schema
       │
       ▼
Filter chain returns → TenantContext.clear()
```

### Key configuration (`src/main/resources/application.yml`)

```yaml
spring:
  jpa:
    hibernate:
      ddl-auto: none
    properties:
      hibernate:
        multi_tenancy: SCHEMA       # activates Hibernate's schema-based MT

  flyway:
    enabled: true
    locations:
      - classpath:db/migration/common   # only the shared schema
    schemas: public
```

Note: Spring Boot's auto-configured Flyway runs only on `public`. Per-tenant migrations are executed programmatically by `ProvisioningServiceImpl` against each new schema.

### Key files

| File                                                              | Role                                                                                  |
|-------------------------------------------------------------------|---------------------------------------------------------------------------------------|
| `security/JwtAuthenticationFilter.java`                           | On every request: validates the JWT, reads `tenant_id`, sets up `TenantContext`, clears it after the chain. Skips `/api/v1/auth/login`. |
| `security/JwtTokenService.java`                                   | Issues and verifies RS256 JWTs carrying `sub` (userId), `tenant_id`, `role`.          |
| `config/TenantContext.java`                                       | Two `ThreadLocal<String>` slots (`currentTenant`, `currentSchema`). `clear()` after each request prevents cross-request leakage. |
| `config/TenantSchemaResolver.java`                                | Maps `tenant_id -> tenant_<company_code>`. Reads `public.tenants`. `@Cacheable("tenantSchemas")` for performance. |
| `config/CurrentTenantIdentifierResolverImpl.java`                 | Hibernate SPI. Returns the schema from `TenantContext` (or `public` as fallback).     |
| `config/MultiTenantConnectionProviderImpl.java`                   | Hibernate SPI. On `getConnection(schema)` runs `SET search_path TO <schema>, public`; resets to `public` on release. |
| `services/impl/ProvisioningServiceImpl.java`                      | Creates `tenant_<code>` schema, applies `db/migration/tenant/*.sql`, seeds the initial admin user. Rolls back by dropping the schema on failure. |
| `services/impl/TenantServiceImpl.java`                            | Tenant lifecycle: `PENDING` → `ACTIVE` → `INACTIVE` / `SUSPENDED`.                    |

### Tenant onboarding lifecycle

1. **Register** — A public endpoint creates a row in `public.tenants` with status `PENDING` and a unique `company_code`.
2. **Approve** — A platform admin approves the tenant. `TenantServiceImpl#approveTenant` delegates to `ProvisioningServiceImpl`:
   - `CREATE SCHEMA IF NOT EXISTS tenant_<company_code>`
   - Run a Flyway migration cycle pointed at `classpath:db/migration/tenant/` against that schema.
   - Insert the initial admin user (in the `public.users` table, linked to this `tenant_id`).
   - On any failure, drop the schema to keep the system consistent.
3. **Active** — Tenant status flips to `ACTIVE`. Admin can log in; `JwtTokenService` issues a JWT containing `tenant_id`; subsequent requests are auto-routed to `tenant_<company_code>`.
4. **Suspend / Deactivate** — Status changes block login but preserve data.

### Database layout

`public` schema (shared):

- `tenants` — tenant metadata (`id`, `company_name`, `company_code`, `email`, `status`, audit fields)
- `users` — all users across all tenants, with `tenant_id` FK to `tenants`
- `flyway_schema_history` — Flyway's bookkeeping for the common migrations

Each `tenant_<company_code>` schema (created on approval):

- `categories`
- `products`
- `stock_mvts` (stock movements, type IN / OUT via the `TypeMvt` enum)
- Per-tenant Flyway history table

These tenant tables **do not** carry a `tenant_id` column — the schema **is** the boundary.

### JWT format

Issued by `JwtTokenService`, signed RS256 with `certs/private_key.pem`, verified with `certs/public_key.pem`.

Claims:

| Claim       | Source                                |
|-------------|---------------------------------------|
| `sub`       | `user.id`                             |
| `tenant_id` | `user.tenant.id` (UUID)               |
| `role`      | `user.role` (`UserRole` enum)         |
| `iss`, `exp`, `iat` | issuer, expiration, issued-at |

### Caveats and operational notes

- **Always go through Hibernate** for tenant-scoped tables. Raw `JdbcTemplate` or native JDBC bypasses `SET search_path` and can read or write the wrong schema. The single justified exception is `TenantSchemaResolver`, which deliberately queries `public.tenants`.
- **Async / scheduled work does not inherit `TenantContext`.** ThreadLocal is per-thread; if a `@Scheduled` job or `@Async` task needs to touch tenant data, set `TenantContext.setCurrentSchema(...)` at the start and `clear()` in a `finally` block.
- **Tenant migrations replay.** `spring.flyway.locations` only points at `db/migration/common`; adding a file under `db/migration/tenant/` will be picked up by `ProvisioningServiceImpl` for **new** tenants only. Existing tenants need a separate runbook (loop over `tenants` and run `flyway migrate` against each schema).
- **Cache invalidation.** `tenantSchemas` is cached in-memory for the JVM lifetime. If a tenant's `company_code` ever changes, evict the corresponding cache entry.
- **No `tenant_id` columns inside tenant schemas.** Adding one is a red flag — the isolation model becomes inconsistent and easy to bypass.
- **JWT keys.** Defaults under `src/main/resources/certs/` are fine for development. For production, mount real keys via `JWT_PRIVATE_KEY_PATH` / `JWT_PUBLIC_KEY_PATH` and treat them as secrets.

## API documentation

Swagger UI is enabled by default at `/swagger-ui.html`. The OpenAPI JSON is available at `/v3/api-docs`.

## References

- [Spring Boot Maven Plugin](https://docs.spring.io/spring-boot/4.0.5/maven-plugin)
- [Spring Data JPA](https://docs.spring.io/spring-boot/4.0.5/reference/data/sql.html#data.sql.jpa-and-spring-data)
- [Flyway with Spring Boot](https://docs.spring.io/spring-boot/4.0.5/how-to/data-initialization.html#howto.data-initialization.migration-tool.flyway)
- [Hibernate Multi-Tenancy](https://docs.jboss.org/hibernate/orm/current/userguide/html_single/Hibernate_User_Guide.html#multitenacy)
- [SpringDoc OpenAPI](https://springdoc.org/)
- [Spring Security Reference](https://docs.spring.io/spring-security/reference/)
