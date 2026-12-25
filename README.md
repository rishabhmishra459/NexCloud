# NexCloud (stage 1)

A cloud management console. **Compute is simulated: no real infrastructure is created and nothing is billed.**

## Verification status

| Part | Checked how |
|---|---|
| Frontend | Type-check and production build pass; pages viewed in headless Chromium with stand-in API data |
| Database migrations and the more complex SQL | Run on PostgreSQL 16 |
| Permission, state machine, password and slug rules | Compiled with `javac` and exercised |
| **Spring Boot backend** | **Not compiled or run.** Maven Central was unreachable while it was written |
| Docker Compose, CI, `SecurityFlowIT` | **Not run** |

Expect to fix some compile or startup errors on the first build.

## Run

```bash
cp .env.example .env     # fill in the three secrets
docker compose up --build
```

- Console: http://localhost:8080 (use Chrome or Firefox: cookies are `Secure`, which Safari refuses over plain HTTP)
- Verification and invitation mail: http://localhost:8025
- Prometheus: http://localhost:9091
- OpenAPI: set `API_DOCS_ENABLED=true`, then http://localhost:8080/swagger-ui/index.html

Tests: `cd backend && mvn verify` (needs Docker).

## Scope

**Built:** registration, email verification, login, logout, refresh rotation, password reset and change, sessions;
organizations; projects (create, update, archive, delete); built-in roles, custom roles (API only), invitations,
role assignment; audit log; simulated VMs; dashboard; command palette; light and dark themes.

**Not built:** MFA and backup codes, Google sign-in, suspicious-login detection, API keys, service accounts,
Platform Admin, security policies and Security Center, storage (MinIO), networking, databases, Kubernetes,
monitoring and alerts, billing, notifications, landing, privacy and terms pages, dedicated 401/403 pages.

**Departures from the specification:** UI components are hand-written Tailwind, not Shadcn UI. DTOs are records with
no separate mapper layer. Some small modules keep logic in the controller. Authorization is explicit service calls
rather than `@PreAuthorize`. The navigation hides nothing by permission yet; the API rejects what is not allowed.

**Dependency note:** the specification asks for Spring Boot 3.x. Open-source support for 3.5 ended in mid-2026,
so plan a move to Spring Boot 4 (and Spring Security 7) before production.

## Architecture

A modular monolith: `auth`, `user`, `organization`, `project`, `iam`, `compute`, `audit`, `notification`,
`security`, `common`.

## Authentication flows

| Flow | Behaviour |
|---|---|
| Register | Always answers 202. New address: verification link (24 h, single use). Existing address: notice mail |
| Login | Throttled per email+IP (5 per 15 min) and per IP (50). One generic error for all failures |
| Access token | HS256 JWT, 10 min, issuer and audience checked; session checked on every request |
| Refresh token | 256-bit random, only its SHA-256 stored, single use. Reuse revokes the session. Session ends after 7 days |
| Logout | Revokes the session server side and clears cookies |
| Forgot / reset | Generic answer; 30 min single-use link; reset revokes every session and verifies the email |
| Change password | Requires the current password; revokes other sessions |

Decisions:
- Cookies are `HttpOnly`, `Secure`, `SameSite=Strict`; CSRF uses the `XSRF-TOKEN` cookie and header. Nothing sensitive is in `localStorage`.
- BCrypt cost 12, passwords of 12 characters to 72 bytes.
- One-time link tokens travel in the URL fragment, so servers and proxies do not log them.
- If a verification link expires, "Forgot password" also verifies the address.
- Production needs TLS (with HSTS) at the proxy, a secret manager, a real SMTP server and database backups.

## Authorization rules

1. Default deny. Every tenant endpoint checks the permission on the server.
2. An organization-wide assignment applies to all its projects. A project assignment applies only to that project.
3. Organization-level actions (create project, organization audit log, list members) need an organization-wide grant.
4. No grant at all returns 404, so ids from other tenants are not confirmed. A grant without the permission returns 403.
5. Nobody can assign or remove a role with permissions they do not hold.
6. An organization always keeps at least one owner.

## Audit log limits

A trigger rejects UPDATE, DELETE and TRUNCATE. A database superuser or the table owner can still disable it, and the
application currently connects as the owner. For tamper resistance, use a separate migration user, give the
application only INSERT and SELECT on `audit_logs`, and ship events to write-once storage. No automatic retention
or purge is configured. Not every event is audited: registration, email verification and profile edits are not.

## Other known limits

- Rate limiting covers authentication endpoints only.
- The job worker runs the provider inside a database transaction. Change that before adding a real provider.
- Project lists and member lists are paged in the browser, not by the API.

## API (`/api/v1`)

- `auth`: `csrf`, `register`, `verify-email`, `login`, `refresh`, `logout`, `forgot-password`, `reset-password`
- `users/me`: get, patch, `password`, `sessions`
- `organizations`: create, list, `{id}`, `{id}/summary`, `{id}/audit-logs`
- `projects`: CRUD, `{id}/audit-logs`, `{id}/instances` (+ `start`, `stop`, `restart`, delete)
- `iam`: `roles`, `members`, `role-assignments`, `invitations`

## Data model

```mermaid
erDiagram
  users ||--o{ user_sessions : has
  user_sessions ||--o{ refresh_tokens : rotates
  users ||--o{ email_verification_tokens : receives
  users ||--o{ password_reset_tokens : receives
  users ||--o{ organization_members : joins
  organizations ||--o{ organization_members : has
  organizations ||--o{ projects : owns
  organizations ||--o{ roles : defines
  organizations ||--o{ invitations : sends
  projects |o--o{ invitations : scopes
  users ||--o{ invitations : creates
  roles ||--o{ role_permissions : grants
  permissions ||--o{ role_permissions : in
  organization_members ||--o{ role_assignments : holds
  roles ||--o{ role_assignments : assigned
  roles ||--o{ invitations : offers
  projects |o--o{ role_assignments : scopes
  projects ||--o{ compute_instances : contains
  compute_instances ||--o{ async_jobs : queues
  audit_logs {
    uuid id PK
    uuid actor_id "no foreign keys, by design"
    uuid organization_id
    uuid project_id
    string action
    string result
  }
```

## Suggested next stages

1. Get the backend compiling and `mvn verify` green; extend integration tests to auth and IAM.
2. TOTP MFA, API keys and service accounts, Security Center.
3. Storage with MinIO.
4. Monitoring, billing estimates, notifications.
5. Networking, database metadata, Kubernetes placeholders.
