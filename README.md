# NexCloud

A security-first, multi-tenant **Cloud Management Console** (mini AWS/GCP) built with **Spring Boot 3.5 (Java 21)**, **React 19 + TypeScript + Tailwind CSS v4**, **PostgreSQL**, and **Redis**.

> **Note:** Cloud infrastructure (VMs, Kubernetes, Storage, Networking, Databases, Billing) is **simulated** — no real cloud resources are provisioned and nothing is billed. All metadata, state transitions, permissions, and audit trails are persisted in PostgreSQL.

## Live Demo

| Service | URL |
|---|---|
| **NexCloud Console (Frontend)** | https://nexcloud-web.onrender.com |
| **Backend API** | https://nexcloud-backend.onrender.com |
| **GitHub Repository** | https://github.com/rishabhmishra459/NexCloud |

*(Hosted on Render Free Tier — the first request after inactivity may take ~30–50 seconds to wake up.)*

---

## Features

- **Authentication & Sessions**: Register, email verification, login, logout, forgot/reset password, change password, active sessions management.
- **Security Hardening**: `HttpOnly`, `Secure`, `SameSite=Strict` cookies, HS256 JWT access tokens (10 min), SHA-256 hashed rotating refresh tokens, CSRF (`XSRF-TOKEN`) protection, Redis rate limiting, BCrypt (cost 12).
- **IAM & RBAC**: Organizations, Projects (create/update/archive/delete), 10 built-in roles, custom roles, Permissions Matrix, team invitations, Service Accounts, default-deny authorization.
- **Compute Engine (simulated)**: Cross-project Virtual Machines (create/start/stop/restart/delete via async job worker), Instance Templates (1-click launch), Built-in & Custom Images.
- **Kubernetes (simulated)**: Clusters (create/scale/stop/start/delete) & Workloads (`Deployment`, `StatefulSet`, `DaemonSet`, `Job` with replica scaling).
- **Storage (simulated)**: Buckets (storage classes, public/private toggle, versioning) & Objects (upload, preview, delete).
- **Networking (simulated)**: Virtual Networks (VPC), Subnets, Firewall Rules (priority allow/deny, enable/disable), Load Balancers.
- **Databases (simulated)**: Managed DB metadata (`PostgreSQL 16`, `MySQL 8.4`, `Redis 7`).
- **Security Center**: Security Overview (posture score & checks), **TOTP MFA** (RFC 6238 + hashed backup codes), **API Keys** (one-time secret, SHA-256 hashed), Security Policies.
- **Monitoring**: Live Metrics charts (Recharts), Alert Rules (auto-evaluated `OK` / `FIRING` / `MUTED`), searchable Logs Explorer.
- **Billing (simulated)**: Overview & cost chart computed from active resources, Usage breakdown, Budgets, Invoices.
- **Append-Only Audit Logs**: PostgreSQL trigger blocks `UPDATE`, `DELETE`, and `TRUNCATE` on `audit_logs`.
- **UI**: Responsive layout, light/dark themes, `Ctrl+K` command palette, sortable/filterable paginated tables.

---

## Tech Stack

- **Backend**: Java 21, Spring Boot 3.5.16, Spring Security, Spring Data JPA / JDBC, Flyway migrations (`V1`–`V3`), Resend HTTPS email API + SMTP fallback, Micrometer + Prometheus.
- **Frontend**: React 19, TypeScript, Vite 8, Tailwind CSS v4, TanStack Query, Axios, Recharts, Lucide Icons.
- **Infrastructure**: PostgreSQL 16/18, Redis 7, Nginx (unprivileged), Prometheus, Mailpit (dev email catcher), Docker Compose, Render Blueprint (`render.yaml`).

---

## Run Locally (Docker Compose)

```bash
git clone https://github.com/rishabhmishra459/NexCloud.git
cd NexCloud
cp .env.example .env     # fill in DB_PASSWORD, REDIS_PASSWORD, JWT_SECRET
docker compose up --build
```

- **Console**: http://localhost:8080 *(use Chrome or Firefox: cookies are `Secure`)*
- **Mailpit (local verification & invite emails)**: http://localhost:8025
- **Prometheus**: http://localhost:9091
- **OpenAPI / Swagger UI**: set `API_DOCS_ENABLED=true`, then visit http://localhost:8080/swagger-ui/index.html

Run backend tests:

```bash
cd backend && mvn test
```

---

## Deploy on Render

This repository includes a ready-to-use Render Blueprint ([render.yaml](render.yaml)) that provisions PostgreSQL, Redis, `nexcloud-backend`, and `nexcloud-web` (Nginx dynamically proxies `/api` to `BACKEND_URL` via `nginx.conf.template`).

1. Open **Render Dashboard → New + → Blueprint** and select `rishabhmishra459/NexCloud`.
2. Fill in the prompted environment variables:
   - `nexcloud-backend`: `JWT_SECRET` (`openssl rand -base64 32`), `DB_URL` (`jdbc:postgresql://<INTERNAL_HOST>:5432/<DB_NAME>`), `PUBLIC_URL`, `ALLOWED_ORIGINS`, and `RESEND_API_KEY` + `MAIL_FROM` *(recommended on Render Free Tier since outbound SMTP ports are blocked)*.
   - `nexcloud-web`: `BACKEND_URL` (`https://<your-backend>.onrender.com`).
3. Deploy — Flyway automatically applies migrations `V1`–`V3` on startup.

---

## Architecture & Modules

Backend modular monolith (`backend/src/main/java/com/nexcloud`):
`auth`, `user`, `organization`, `project`, `iam`, `compute`, `platform`, `audit`, `notification`, `security`, `common`.

```mermaid
erDiagram
  users ||--o{ user_sessions : has
  user_sessions ||--o{ refresh_tokens : rotates
  users ||--o{ organization_members : joins
  organizations ||--o{ projects : owns
  organizations ||--o{ roles : defines
  roles ||--o{ role_permissions : grants
  permissions ||--o{ role_permissions : in
  organization_members ||--o{ role_assignments : holds
  projects ||--o{ compute_instances : contains
  projects ||--o{ k8s_clusters : contains
  projects ||--o{ storage_buckets : contains
  projects ||--o{ virtual_networks : contains
  projects ||--o{ database_instances : contains
  compute_instances ||--o{ async_jobs : queues
```

## Security Notes

- Keep `COOKIE_SECURE=true` behind HTTPS in production.
- Never commit `.env` or API keys.
- In production, use a dedicated least-privilege database user for `audit_logs` (`INSERT` and `SELECT` only) rather than the table owner.
