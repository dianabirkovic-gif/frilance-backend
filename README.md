# frilance-os-backend

Spring Boot modular monolith backing Frilance OS — see `CLAUDE.md` for
architecture rules before adding code, and the SRS
(`Frilance_OS_Vymogy_SRS.docx`, kept in the design-reference repo) for the
full requirement set this is built against.

## Implemented modules

FR-01 (freelancer register/login), the Overview ("Огляд") dashboard, FR-05
clients (with per-client staffing), FR-02/FR-03 team invites and per-member
section access, FR-08 content plan, and FR-09 finance — all end to end
(entities, migrations, API, Testcontainers integration tests). Everything
else in the SRS has a reserved package (`tasks/`, `notifications/`,
`targets/`, `smmstats/`, `ai/`, `analytics/`, `reports/`, `onboarding/`) with
a `package-info.java` and no code yet.

## Requirements

- Java 21, Maven 3.9+
- Docker (local Postgres via `docker compose`, and for the Testcontainers
  integration tests — `mvn test` needs a running Docker daemon)

## Running locally (dev profile)

```bash
docker compose up -d                      # Postgres on localhost:5432
SPRING_PROFILES_ACTIVE=dev mvn spring-boot:run
```

The `dev` profile supplies local-only defaults for the database, JWT secret
and CORS origin, enables verbose logging, and **adds the demo-data Flyway
location** (`db/dev-seed`): one demo agency with clients, posts, finance rows
and five logins, owner `diana@example.com` / `password123`. These accounts
exist **only** under the `dev` profile.

```bash
curl -X POST localhost:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"diana@example.com","password":"password123"}'
```

You can also run without the demo data: omit the profile and export the
variables below yourself (`.env.example` lists them; its `JWT_SECRET` line is
commented out on purpose, since an empty value breaks the `dev` profile), or register a fresh
account via `POST /api/v1/auth/register`.

API docs (non-prod only): `http://localhost:8080/docs`.

### Migrations and demo data

Schema migrations live in `src/main/resources/db/migration`. The demo seeds
(`V2`, `V4`, `V16`) live in `src/main/resources/db/dev-seed` with their
original version numbers, so Flyway's version order is unchanged on a dev
database. A **non-dev** database simply has no V2/V4/V16 in its history.

Notes for existing databases:

- A DB that already applied V2–V16 under the old layout keeps working under
  `dev` unchanged (same versions, same checksums). Under a non-dev profile
  Flyway will report V2/V4/V16 as applied-but-missing; either point such a DB
  at the dev profile, or drop and recreate it. Do not reuse a database that
  has ever contained the demo logins for real users.
- A DB first migrated *without* `dev` and later started *with* `dev` will fail
  validation (the seeds would be older than the current version). Recreate it.

## Configuration

| Variable | Required | Purpose |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | yes in deployments | `dev` (local) or `prod` |
| `JWT_SECRET` | yes outside `dev`/tests | Base64 HS256 key, ≥ 32 bytes: `openssl rand -base64 48`. No default outside `dev`. In `dev`, leave it *unset* (not empty): an empty exported `JWT_SECRET=` overrides the default and fails startup. |
| `DB_URL` | yes outside `dev` | JDBC URL, e.g. `jdbc:postgresql://host:5432/frilanceos` |
| `DB_USERNAME` / `DB_PASSWORD` | yes outside `dev` | Database credentials |
| `CORS_ALLOWED_ORIGINS` | yes outside `dev` | Comma-separated exact frontend origin(s), e.g. `https://app.example.com` |
| `JWT_ACCESS_TOKEN_TTL_MINUTES` | no (1440) | Access-token lifetime |
| `PORT` | no (8080) | HTTP port |

## Production (`prod` profile)

`SPRING_PROFILES_ACTIVE=prod` has **no defaults** for the secrets above: if
any is unset the application refuses to start. It additionally rejects the
public placeholder JWT secret, the default DB password (`frilanceos`), and a
wildcard CORS origin. Swagger UI and `/v3/api-docs` are disabled. The demo
seed data and `diana@example.com` are never present. Only `/actuator/health`
is exposed besides the API.

## Deployment

`Dockerfile` builds the backend (the image defaults to the `prod` profile).
The full stack — Caddy (serves the SPA, proxies `/api`, automatic HTTPS) +
backend + Postgres — is defined in `../freelance-all/deploy/docker-compose.prod.yml`
with `../freelance-all/deploy/.env.example`; the plan, hosting comparison and
checklist are in `../freelance-all/deployment-analysis.md`. Run `mvn test`
(needs Docker) before building images; the image build skips tests.

## Tests

```bash
mvn test        # unit + Testcontainers integration tests (Docker required)
```

## Known simplifications (see CLAUDE.md for the full list)

- Single 24 h access token, no refresh/revocation, no password reset.
- No rate limiting on `/auth/register`, `/auth/login`, `/auth/claim-invite`
  (put it in the reverse proxy for now).
- Invite tokens are shown in the UI, not emailed (no outbound email).
- `team_member.loadPercent` / `clientCount` are stored, not derived.
