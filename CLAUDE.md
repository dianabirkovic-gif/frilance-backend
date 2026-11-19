# frilance-os-backend — engineering guide

Spring Boot modular monolith implementing the Frilance OS SRS
(`Frilance_OS_Vymogy_SRS.docx` — 24 FRs, 18 NFRs for a Ukrainian
freelancer/SMM-agency operating system). This file is the source of truth
for how to write code in this repo. Read it before adding a module,
endpoint, or entity — most of it exists because getting it wrong here is
expensive to unwind later (tenant isolation, migrations, module boundaries).

## Requirements tracking

New product requirements that come up mid-session (a feature ask, a changed
acceptance criterion, anything not already in the SRS) get recorded in
`../freelance-all/new-requirements.md` — that file is the running log of
requirements gathered outside the SRS document, shared across the frontend
and backend repos. Add an entry there when a new requirement surfaces,
alongside implementing it.

## Current state

Implemented: FR-01 (freelancer register/login), the Overview dashboard
screen, FR-05 (clients), FR-02/FR-03's team + per-member access, FR-08
(content plan) and FR-09 (finance) end-to-end, plus the Таргет section's task
board (`targets`, V19 `target_task`). Every other SRS module has a package with
a `package-info.java` describing which FRs it owns and that it's unbuilt — see
`src/main/java/com/frilanceos/backend/{tasks,notifications,smmstats,ai,analytics,
reports,onboarding}`. Do not invent
functionality for those beyond what's in the SRS; check the doc first.

The `targets` package is the Таргет section: the task board (`/target/tasks`),
ad **campaigns** with hand-entered **daily stats** and the **analysis** over them
(`/target/campaigns`, `/target/analytics`), and **creatives** — images and videos
(`/target/creatives`). V19 `target_task`, V20 `target_campaign` /
`target_campaign_stat` / `target_creative`. Everything is gated by the TARGET
section grant plus `ClientVisibility` (via `TargetScope`), exactly like the content
plan, and a completed (ARCHIVED) client takes no new task, campaign or creative
(`CLIENT_COMPLETED`) while existing ones stay editable. No ad-platform API
integration: the numbers are typed in.

Two rules in this package are easy to break:

- **Ratios come from sums** (`CampaignMetrics`): CTR/CPC/CPL/CPM/ROAS are computed
  from the period's totals, never averaged from daily ratios, and a ratio whose
  denominator is zero is `null` ("no figure"), never 0 — a CPL of 0 would read as
  the best result there is. `reach` summed over days is an upper bound on unique
  reach, not the unique figure.
- **Deleting a client is a soft delete** (`ClientTrashService`, owner-only; V21 `client.deleted_at`).
  `Client` carries `@SQLRestriction("deleted_at IS NULL")`, so a trashed client is invisible to **every**
  query on the entity — lists, `findById`, `ClientVisibility`, the dashboard — without any caller
  remembering a condition; and everything that hangs off it (posts, campaigns, creatives, notes…) is
  simply left in place, hidden because its client is. Never add a query on `client` that bypasses this:
  the one place that may read deleted clients is `TrashedClient` (same table, no filter), reached only
  through `ClientTrashService`. Restore clears `deleted_at`. A purge (explicit, «очистити кошик», or the
  daily `ClientTrashPurger` after `app.trash.retention-days`) does what the database cannot cascade:
  the stored bytes of files and creatives and the content plan's `post` rows (`post.client_id` has no FK)
  are removed in code — anything new that hangs off a client without a cascade must be added to
  `ClientTrashService#purgeOne`. Finance entries are never deleted (`ON DELETE SET NULL`). The purge is
  one transaction per client, so one failure does not block the rest.
- **Importing stats is all-or-nothing** (`PUT /target/campaigns/{id}/stats/bulk`,
  `TargetCampaignService#importStats`): one transaction, the same per-row rules as a
  single day, the same date twice is a 400 (never "keep the last"), at most 400 rows,
  and an existing date is replaced — so re-importing a file is idempotent.
- **Creatives are verified by their bytes** (`CreativeFiles`): the extension
  picks the type and the leading bytes must prove it, so `innocent.png` over HTML
  is refused; SVG and anything scriptable is not on the list. Images ≤ 10 MB,
  video ≤ 100 MB — the multipart ceiling in `application.yml` is 100 MB, and each
  feature enforces its own smaller bound in code. The Caddyfile has a separate,
  larger body limit for `/api/v1/target/creatives*`. Deleting a client removes the
  creative bytes too (`TargetCreativeService#deleteStoredFilesOf`).

A client is staffed by a **set** of members (`client_assignee`, V13) — not
the single `assignee_id` it replaced. That table is what `ClientVisibility`
reads for FR-05/FR-08 row scoping, so staffing grants access; see
`../freelance-all/new-requirements.md` #22 before changing how it is written.
`GET /clients/assignable-members` is the narrow tenant roster that lets a
non-owner populate the picker.

A post records its author (the member who created it, stamped from the
authenticated principal, never rewritten on edit) — see
`../freelance-all/new-requirements.md` #21 for why that is the creator and not
a picker.

A post also carries a **note**: free-form rich text, stored as HTML in the only
markup column in this schema. That is safe for exactly one reason —
`PostNoteSanitizer` runs an allowlist (the editor's elements, no attributes at
all) over every write, and both `createPost` and `updatePost` go through it.
Never persist client-sent markup without it, and treat widening that allowlist
as a security change; see `../freelance-all/new-requirements.md` #24a, and note
that it is the frontend's TipTap configuration's counterpart — the two move
together or the round trip loses formatting.

A client whose status is `ARCHIVED` («Завершено» on the client card) takes no
**new** posts: `ContentPlanService.createPost` rejects it for every caller,
owner included. That is a domain rule about the client, not a permission — it
runs after `AccessService`, and it is not in the access matrix.

Every other write stays open, and that is wider than it sounds: `updatePost`
does **not** re-check the rule, so an existing post can be *moved onto* an
archived client — reachable in two clicks, since the edit drawer still lists
archived clients in its picker. That is the "create only" scope the user chose
deliberately (the alternative, blocking relocation too, was offered and
declined), so it is a decision to revisit rather than a bug to patch. Read
`../freelance-all/new-requirements.md` #23 before changing it either way.

The `finance` module is the register behind the Фінанси screen. Three things
about it differ from every module before it, and all three were decisions —
see `../freelance-all/new-requirements.md` #26 before changing any of them.

- **It has one access check, not two.** `AccessService` decides whether the
  member may open or write in Finance, and that is the whole answer: the
  register is agency-wide, not row-scoped by client staffing the way FR-05 and
  FR-08 are. `ClientVisibility` still guards which client an operation may be
  *filed against*, but it does not narrow what the register returns. Most of
  what an owner reads here (tax, payouts, general expenses) belongs to no
  client at all, so row-scoping would have needed a rule nobody has.
- **`PaymentStatus` stores two states and the UI shows three.** «Прострочено»
  is `PENDING` past its `due_date`, computed in `FinanceEntry.isOverdue` and
  sent as a separate `overdue` flag. Do not add an `OVERDUE` constant: it would
  be wrong between the deadline passing and whatever job flipped it, and this
  app runs no jobs. See #26a.
- **Totals count settled rows only, and the register carries overdue rows
  across months.** An invoice that has been sent is not income until it is
  paid (#26b), and an unpaid operation past its deadline appears in every
  month's register until it is settled (#26c) — de-duplicated against that
  month's own rows, or it double-counts.

**«Моя зп» is the one place the finance module is row-scoped.** A `PAYOUT`
can carry `recipient_user_id` (V17), and `GET /finance/my-salary` returns only
the *caller's* payouts — the member comes from the principal, never a parameter,
and the endpoint intentionally has no `AccessService` check (the Finance grant
opens the agency register; this opens one's own line). It has its own narrow DTO
so register fields can't leak into it. Don't add a member-id parameter to it, and
keep the recipient resolved inside the tenant. See
`../freelance-all/new-requirements.md` #27.

**The Overview's agency finance is owner-only.** `DashboardService` gives revenue,
the finance strip and ledger amounts to `ownsTenant` roles only — not to anyone with
a Finance grant — and a member's strip is their own pay (`scope: PERSONAL`).
`MONEY`-tagged ledger lines are dropped for members, since the description is the
fact. Team workload is `Access#canViewTeamWorkload` (owner + project manager). See
`../freelance-all/new-requirements.md` #28 before widening any of it.

**The client card: owner-only edit, role-scoped income, shared notes/files.**
`PUT /clients/{id}` and the status PATCH require `ownsTenant` (not just the Clients
grant); the deal's terms in `ClientDetailDto` go to the owner only; a member's
`monthlyRevenue` is their own settled payouts for that client (`revenueScope:
PERSONAL`). Uploads go through `FileStorage` (random key, never the user's name in a
path), an extension allow-list that also decides the served content type, and
attachment-only downloads. See `../freelance-all/new-requirements.md` #30 before
loosening any of it.

A tax reserve is not an expense and is not subtracted from profit; it is money
set aside out of profit, which is why it has its own stat card. Витрати is
`EXPENSE + PAYOUT`.

Two things the content plan established that the next module should follow:
a section's own screen serves the lookups it needs (the plan returns its
client picker, rather than sending the frontend to `/clients`, which a
member with Content-but-not-Clients access would be 403'd from), and
row-level visibility lives in one place — `ClientVisibility` in the clients
module, called by clients, contentplan and dashboard alike.

## Architecture: modular monolith, package-by-feature

One deployable Spring Boot app. Modules are Java packages, not JARs or
services — `com.frilanceos.backend.<module>` for `clients`, `contentplan`,
`finance`, `team`, `ledger`, `attention`, `dashboard`, `auth`, `agency`, plus
the unbuilt ones above. `common/` holds cross-cutting infrastructure
(security, tenant context, exceptions) — nothing domain-specific belongs
there.

**Module boundary rule:** a module may depend on another module's
repositories/entities directly (this is a monolith; that's fine and normal —
see `DashboardService` pulling from five other modules). What it must not do
is reach into another module's *internal* helpers or bypass its public
service methods when a domain invariant needs enforcing (e.g. don't
increment a client's post count by writing to the `post` table from the
`clients` package — go through `contentplan`'s repository, or add a service
method there).

This structure was chosen deliberately over real microservices for this
stage (see the user's own architecture decision) so that module boundaries
can be proven out with actual code before paying for service-per-module
infra (service discovery, network calls, distributed transactions). If/when
a module is split out into its own deployable: it should already be a clean
package with no reverse dependencies from other modules — that's the signal
it's ready to extract, not a calendar date.

## Tenant isolation — the one rule that must never be broken

This is NFR-04 and it is the single most important invariant in this
codebase: **data belonging to one agency/freelancer must never be visible to
another.**

- Every table holding tenant data has an `owner_id` column: an agency
  owner's user id for agency data, or a freelancer's own user id for solo
  data. This mirrors the SRS's `agency_owner_id` / `user_id` split, unified
  into one column since this backend uses a single shared database (see
  `UserAccount.tenantId()`).
- Every such entity extends `TenantScopedEntity` (`common/tenant/`).
- The tenant id for the current request is resolved **from the verified JWT
  claim, never from a request body or query parameter**, by
  `JwtAuthenticationFilter`, and made available via `TenantContext.currentTenantId()`.
- Every repository query against a `TenantScopedEntity` subtype MUST filter
  by `ownerId`. Spring Data derived queries should be named
  `findByOwnerId...` — grep for that prefix as a sanity check when reviewing
  a new repository method. There is no Hibernate filter or RLS enforcing
  this automatically at the DB level yet (the SRS itself flags this as a
  known risk of the original design, section 7) — it is enforced by
  convention and code review only, so a missing `ownerId` filter is a
  data-leak bug, not a style nit.
- Never accept a tenant/owner id as an API input field. If a DTO ever needs
  a field called `ownerId` or `agencyOwnerId`, that's a sign something is
  about to be built wrong — the tenant always comes from the authenticated
  principal.

## Security / auth

- JWT (HS256, `JwtService`) is the only auth mechanism implemented. Claims:
  `sub` (user id), `role`, `tenantId`. One access token, no refresh-token
  rotation yet — acceptable for local/demo use, not for anything real. If
  you add refresh tokens, rotate them server-side and store only a hash.
- Section access (Clients / Content / Target / Finance / Analytics) is
  **per member, not per role**: the agency owner grants NONE/READ/FULL for
  each section when inviting someone and can change it afterwards (see
  `freelance-all/new-requirements.md` #10, which supersedes #8). Guard a
  section with `AccessService.requireView`/`requireEdit` — see
  `ClientService` for the pattern — never by enumerating roles. Grants are
  read from the database on each check, not carried in the JWT, so an
  owner's change applies to the member's current session; don't "optimize"
  that into a token claim without solving the revocation problem it creates.
- `RoleAccessPolicy` is what's left of role-derived access, and it's
  deliberately small: `ownsTenant` (an OWNER/FREELANCER is the tenant, so
  their access is full by construction), `canManageTeam`, and `allClients`
  (FR-05's rule that an SMM sees only their assigned clients — row scoping,
  orthogonal to the None/Read/Full axis). If a new feature needs a check
  that isn't one of those, it's a section grant, not a role flag.
- Only FR-01 (freelancer email/password) is implemented in `AuthService`.
  FR-02 (agency owner/PM real login, SMM/targetolog shared team password
  verified server-side + anonymous session) is not — do not fake it by
  reusing the freelancer flow; build it properly in `agency`/`auth` when
  it's next up, following the SRS's actual flow (shared password checked on
  the server, never shipped to the client).
- Passwords: BCrypt via Spring Security's `PasswordEncoder` bean. Never log
  a password or token; never return a password hash in any DTO.
- **An aggregate response is not one permission.** `DashboardService` builds
  the Overview screen from six modules in a single payload, and only the
  panel that looked financial was ever checked — so the revenue hero and the
  ledger's amounts went to members granted `FINANCE = NONE`, on a screen
  whose Finance panel correctly said "no access". Every panel is gated on
  the section it draws from now. When you add one, gate it, and prefer
  omitting the panel (null / empty list) over 403ing a screen the member is
  otherwise entitled to. Omit rather than zero: a `₴0` reads as a fact.
- **Identical error messages are only half of not leaking.** Response time
  is the other half. `AuthService.verify` always performs one bcrypt
  comparison — against a decoy hash when there is no real one — so "no such
  account", "not claimable" and "wrong secret" cost the same. Short-circuiting
  past the expensive check on the cheap condition is what reopens the oracle;
  `login` and `claimInvite` both had it.

## Layering within a module

Controller → Service → Repository. Concretely:

- **Controller**: HTTP concerns only (`@RequestMapping`, status codes,
  `@Valid` on the request body). No business logic, no repository calls.
- **Service**: business logic and transaction boundaries
  (`@Transactional`, read-only where applicable). Reads `TenantContext`
  directly rather than having it passed down from the controller.
- **Repository**: Spring Data JPA interfaces only. Prefer derived query
  methods; drop to `@Query` only when a derived name would be unreadable.
- **Entity vs DTO**: entities never leave the service layer. Every
  controller returns a DTO (a `record`, see `dashboard/dto/`), even when it
  would be a 1:1 field mirror of the entity — this is what lets the entity
  shape change without breaking the API contract.
- Constructor injection only. No field injection (`@Autowired` on a field),
  no `@Lombok` (this project does not use Lombok — explicit getters/constructors
  keep generated bytecode and stack traces predictable without an
  annotation-processing dependency; revisit only with a real pain point, not
  preemptively).

## Database & migrations

- Flyway is the source of truth for schema; `spring.jpa.hibernate.ddl-auto`
  is `validate`, not `update` — Hibernate will refuse to start if an entity
  doesn't match the migrated schema. This is intentional: it forces every
  schema change through a reviewable SQL file.
- New migration = new `V<n>__description.sql` file in
  `src/main/resources/db/migration`. **Never edit a migration that may have
  already run anywhere** (including your own local Postgres) — Flyway
  checksums it. If you need to fix a mistake in an unreleased migration
  before anyone else has run it, that's the one time editing in place is
  fine; once it's shared, add a new migration instead.
- Every tenant-scoped table gets an index on `owner_id` (see `V1__init_schema.sql`)
  — every read path filters by it, so it must never be a sequential scan.
- Seed/demo data (V2, V4, V16) lives in `src/main/resources/db/dev-seed`, **not**
  in `db/migration`, and only the `dev` profile adds that folder to
  `spring.flyway.locations`. Never put anything a production database needs in
  there, and never put demo accounts/data in `db/migration`. Version numbers are
  global across both folders, so new schema migrations take the next free number
  (V17+) and must still work on a DB with no seed rows (non-dev) *and* on one
  with them (dev).
- **A migration that updates rows an earlier one seeded must not key on their
  dates.** The seeds date rows relative to `CURRENT_DATE` *at their own run
  time*, so on any database older than a day a later migration computing the
  same expression matches nothing — and matches everything on a fresh one, so
  CI and Testcontainers never catch it. Key on a value that doesn't move; V16
  uses `(type, amount)`. See `../freelance-all/new-requirements.md` #26f.

## API conventions

- All endpoints under `/api/v1/...`. Bump to `/api/v2` only for a breaking
  change to an endpoint already in use, not preemptively.
- `GlobalExceptionHandler` + `ApiException` (`common/exception/`) is the only
  error path — throw `ApiException.notFound(...)` / `.badRequest(...)` /
  `.conflict(...)` etc. from services rather than returning nulls or
  ad-hoc `ResponseEntity.status(...)` from controllers.
- Bean Validation (`jakarta.validation`) annotations on request DTOs,
  checked via `@Valid` in the controller — don't hand-roll null checks for
  things `@NotBlank`/`@Email`/`@Size` already cover.
- Swagger UI is wired at `/docs` (`OpenApiConfig`) — no per-endpoint
  `@Operation` annotations required for this stage, but keep DTO field names
  self-explanatory since that's what shows up there.

## Testing

- Unit-test services with plain JUnit5 + Mockito where a repository can be
  stubbed cheaply (see the RoleAccessPolicy branch in `DashboardService`,
  for instance).
- Integration-test anything that touches the database or the full filter
  chain with **Testcontainers Postgres**, not H2 — H2's SQL dialect and
  Flyway compatibility diverge from real Postgres often enough that a
  green H2 test has repeatedly hidden real bugs on other projects; it is
  not a shortcut worth taking here. See `DashboardOverviewIntegrationTest`
  for the pattern (register a user, get a token, hit the endpoint, assert
  through the JWT + tenant filter, not around it).
- Testcontainers tests require a local Docker daemon. If Docker isn't
  available in your environment, say so explicitly rather than reporting
  tests as passing — don't skip/disable them silently to make a build green.
- A new feature is not "done" until: migration + entity match (`mvn verify`
  would catch a mismatch), a tenant-isolation test exists proving one
  tenant cannot see another's rows for the new table, and role-restricted
  data (if the FR has an RBAC rule) is asserted for at least one restricted
  role.

## Adding a new module (e.g. picking up FR-11 tasks next)

1. Read the relevant FR(s) in the SRS in full, including acceptance
   criteria and business rules — they're specific (e.g. FR-11's push
   notification side-effect on task assignment).
2. Delete the module's `package-info.java` placeholder and build the real
   package: `Entity extends TenantScopedEntity`, `Repository` with
   `findByOwnerId...` methods, `Service` with `@Transactional` boundaries,
   DTOs as records, `Controller` under `/api/v1/<module>`.
3. Add a Flyway migration for the new table(s), including the `owner_id`
   index.
4. Wire access: if the module is one of the grantable sections (see
   `AppSection`), guard its endpoints with `AccessService.requireView`/
   `requireEdit`. Use `RoleAccessPolicy` only for the role-derived rules it
   still owns (see Security section).
5. If the module should feed the dashboard (most will), extend
   `DashboardService`/`DashboardOverviewResponse` rather than having the
   frontend call two endpoints for one screen.
6. Tests per the Testing section above.

## Known simplifications (don't build on top of these without revisiting them)

- `attention_item` is a directly-seeded placeholder table. The real design
  is a computed signal derived from clients/finance/targets (silent lead,
  unpaid invoice, content not ready, budget near exhaustion) — see the
  Javadoc on `AttentionItem`. Don't add a "create attention item" endpoint;
  replace the table with a computed view/service when the modules it
  depends on exist.
- `team_member.loadPercent`/`clientCount` are stored values, not derived
  from `Client.assigneeId` counts. Once the Clients module is fully built,
  this should become a computed aggregate.
- `monthly_goal` is seeded-only. Nothing sets a revenue or tax-reserve goal;
  the finance module reads it and the dashboard reads it, and a month with no
  row simply shows no goal (which the UI says, rather than drawing an empty
  progress bar). An endpoint for it was deliberately out of scope for FR-09's
  first pass — see `../freelance-all/new-requirements.md` #26.
- Multi-currency is still unbuilt: every `finance_entry.currency` is written
  `UAH` by `FinanceService.DEFAULT_CURRENCY` and nothing converts. The column
  exists so history says what a row was recorded in once a tenant currency
  arrives.
- No refresh-token rotation (see Security section).
- Only FR-01 login is implemented; FR-02 (agency roles) is not.
- No Row-Level Security at the Postgres level — isolation is enforced in
  the application layer only (see Tenant isolation section). The original
  SRS (section 7, Risks) flags this same gap and recommends RLS as
  hardening; worth revisiting once there's more than one module writing
  queries, since the more query call sites exist, the more likely one of
  them forgets the `ownerId` filter.