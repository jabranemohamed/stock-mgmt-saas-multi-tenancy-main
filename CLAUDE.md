# CLAUDE.md

Context for Claude Code when working in this repository.

## Project

`saas-app` is a multi-tenant SaaS backend for **stock / inventory management**. Each customer ("tenant") gets a fully isolated PostgreSQL schema; tenants share the same database instance and the same running application, but their business data (categories, products, stock movements) lives in dedicated schemas. Tenant metadata and global users live in the `public` schema.

## Stack

- Java 17, Spring Boot 4.0.5 (Maven Wrapper)
- Spring Web, Spring Data JPA / Hibernate (schema multi-tenancy), Spring Security
- PostgreSQL 17.5
- Flyway (two-tier: shared + per-tenant)
- JJWT 0.12.6 (RS256, key pair under `src/main/resources/certs/`)
- Lombok, SpringDoc OpenAPI 3 (Swagger UI)

## Package layout — `com.mhj.saas`

```
auth/          login/registration use cases (services + DTOs)
common/        shared response wrappers and utilities
config/        multi-tenancy plumbing, JPA auditing, caching, bean wiring
controllers/   REST endpoints (Tenant, User, Category, Product, StockMvt)
entities/      JPA entities + enums (TenantStatus, TypeMvt, UserRole)
exceptions/    custom exceptions + global handler
mappers/       entity <-> DTO mappers
properties/    @ConfigurationProperties (e.g. JWT settings)
repositories/  Spring Data JPA repositories
requests/      request DTOs
responses/     response DTOs
security/      Spring Security config, JWT service, JWT filter
services/      business services (+ impl/ for implementations)
```

## Domain model

All entities extend `AbstractEntity` (audit fields: `id`, `createdAt`, `updatedAt`, `createdBy`, `updatedBy`, `deleted`).

- **`public` schema (cross-tenant):** `Tenant` (with `company_code`, `status`, admin credentials), `User` (carries `tenant_id` foreign key).
- **Per-tenant schema `tenant_<company_code>`:** `Category`, `Product`, `StockMvt`. These tables intentionally have **no `tenant_id` column** — the schema itself is the isolation boundary.

## Multi-tenancy — at a glance

Strategy: **shared database, one PostgreSQL schema per tenant**, plumbed via Hibernate's `SCHEMA` multi-tenancy mode (`application.yml:34`).

Per-request flow: JWT `tenant_id` claim -> `TenantSchemaResolver` (cached) maps to `tenant_<company_code>` -> stored in `TenantContext` (ThreadLocal) -> Hibernate hooks read it and run `SET search_path TO <schema>, public` before each query.

Key files:
- `security/JwtAuthenticationFilter.java` — extracts `tenant_id` from JWT, populates `TenantContext`, clears it after the chain.
- `config/TenantContext.java` — ThreadLocal holder (`currentTenant`, `currentSchema`).
- `config/TenantSchemaResolver.java` — `tenant_id -> tenant_<company_code>`, `@Cacheable("tenantSchemas")`.
- `config/CurrentTenantIdentifierResolverImpl.java` — Hibernate SPI, returns the schema from `TenantContext`.
- `config/MultiTenantConnectionProviderImpl.java` — runs `SET search_path` on connection acquisition, resets to `public` on release.
- `services/impl/ProvisioningServiceImpl.java` — creates the schema and applies tenant migrations when a tenant is approved.
- `services/impl/TenantServiceImpl.java` — tenant lifecycle (`PENDING` -> `ACTIVE` -> `INACTIVE`/`SUSPENDED`).

See `README.md` for the full end-to-end explanation, diagram, and tenant onboarding lifecycle.

## Database & migrations

Two-tier Flyway:
- `src/main/resources/db/migration/common/` — applied by Spring Boot's Flyway auto-config to the `public` schema only (`spring.flyway.schemas: public`). Currently `V1__Init_Common_Tables.sql` (creates `tenants`, `users`).
- `src/main/resources/db/migration/tenant/` — applied **programmatically** by `ProvisioningServiceImpl` to each newly created tenant schema. Currently `V1__Init_DB_For_Tenant.sql` (creates `categories`, `products`, `stock_mvts`).

When adding a new tenant-scoped table or column, put the migration under `db/migration/tenant/` (it will run for new tenants on provisioning; existing tenants need a separate runbook to re-apply).

## Run locally

```bash
docker compose up -d              # PostgreSQL 17.5 on :5432
cp .env.example .env              # fill DB creds + SERVER_PORT
./mvnw spring-boot:run            # app on :8080 (default)
```

- Swagger UI: `http://localhost:8080/swagger-ui.html`
- Login endpoint: `POST /api/v1/auth/login` (all other endpoints require `Authorization: Bearer <jwt>`)
- JWT keys: `src/main/resources/certs/{private_key.pem,public_key.pem}`. Override paths via `JWT_PRIVATE_KEY_PATH` / `JWT_PUBLIC_KEY_PATH`.

## Conventions and gotchas

- `spring.jpa.open-in-view: false` — lazy associations are not available outside transactions; load what you need in the service layer.
- `spring.jpa.hibernate.ddl-auto: none` — schema is owned by Flyway, never by Hibernate. Do not enable `update` or `create`.
- `TenantContext.clear()` must run after every request (the filter does it). Background tasks / async / scheduled jobs do **not** inherit the ThreadLocal — set it manually if you query tenant data outside the HTTP request thread.
- All persistence must go through Hibernate to benefit from `SET search_path`. Raw JDBC or `JdbcTemplate` calls (other than `TenantSchemaResolver`, which targets `public.tenants` deliberately) will hit whatever schema is current and can leak across tenants.
- Tenant-scoped entities (`Category`, `Product`, `StockMvt`) must **not** declare a `tenant_id` column or filter — isolation is enforced at the schema level.
- Caching: `tenantSchemas` cache lives for the JVM lifetime. If `company_code` ever changes for an existing tenant, evict the cache entry.
- `/api/v1/auth/login` is the only endpoint `JwtAuthenticationFilter` skips; everything else expects a Bearer JWT carrying `tenant_id`, `sub` (userId) and `role`.
