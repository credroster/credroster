# Architecture

How Credroster is structured. What it does (goals, data model, decisions) is in [`design.md`](design.md); how
to run it locally is in [development](development.md).

## Overview

Credroster is a single Micronaut service (a modular monolith) that also serves its web app: a React single-page app
(TypeScript, Mantine, built with Vite) talking to a JSON API in the same service. Postgres holds Credroster's own state
in the `credroster` schema. Credential values never go to Postgres: they are written to a secret store (OpenBao, Vault,
AWS, Azure or Google), and Postgres keeps only a reference to them. Credroster's own secrets (such as an organization's
secret store credentials) are kept in Credroster's "platform" store, configured from the environment.

The app is not a separate deployment. Gradle builds it and packs it into the jar, so it shares the service's origin: no
CORS, and the server-side session (the `SESSION` cookie) is the only browser session. Secret values are fetched on
demand, held in component state only while shown, and hide themselves after 30 seconds.

```
 browser ──(OIDC sign-in, cookie)──► web app + browser API ─┐
                                                            ├─► services ─► Postgres (credroster schema)
 application ──(bearer token)────► machine API ─────────────┘       │
                                                                    ├─► secret store (OpenBao)
                                    validation jobs ─► sources ◄──┘
                                                       (GitHub, any HTTP API)
```

## API Surfaces

| Surface         | Path                                               | Caller       | Authentication                 |
|-----------------|----------------------------------------------------|--------------|--------------------------------|
| Web app         | `/`, `/tokens`, `/cli-login`, `/admin/**`, `/assets/**` | Browser      | None (the document is public)  |
| Browser API     | `/api/**`, not `/api/v1/**`                        | The web app  | OIDC sign-in, cookie session   |
| Machine API     | `/api/v1/credentials[/{specKeyOrId}]`              | Applications, workloads | Exchange token, or a workload's OIDC token, as bearer |
| Admin API (v1)  | `/api/v1/admin/**`                                 | Automation (Terraform, CI) | Admin API key (`cat_…`) as bearer |

The web app's HTML is the same public document for every route; all data comes from the browser API, which enforces
sign-in and membership. The machine API accepts only exchange tokens and workload OIDC tokens (`MachineApiFilter`) and
the browser API accepts neither, so a token issued to an application or a workload can never open an admin page. The
admin API is the versioned, API-key-authenticated contract for automation; see
[below](#the-versioned-admin-api-and-its-duplication).

### Browser sessions

Browser sessions live on the server (`micronaut.security.authentication: session`). After the OIDC sign-in, the browser
holds only a random 256-bit id in the `SESSION` cookie. The session itself is a row in `browser_session`:

| What | How |
|---|---|
| Storage | `JdbcSessionStore` (package `session`). Only a SHA-256 hash of the id is stored. The signed-in `Authentication` (name, the IdP's claims, and its ID token for logout) is stored as JSON. |
| Lifetime | Ends `CREDROSTER_SESSION_SECONDS` (8 hours) after sign-in, or after `CREDROSTER_SESSION_IDLE_SECONDS` (1 hour) without a request, whichever is first. `BrowserSessionPurgeHandler` deletes ended rows hourly. |
| Sign-in | `FreshSessionLoginHandler` always starts a new session, so an id planted before sign-in (session fixation) is useless. |
| Logout | `EndingSessionLogoutHandler` deletes the row and clears the cookie. |
| Deactivation | `OrganizationService.setStatus` deletes every session of a deactivated person (admin pages, admin API, SCIM, offboarding). |
| Cookie | `HttpOnly`, `SameSite=Lax`, `Secure` when `credroster.public-url` is https (`SessionCookieSettings`). |
| Expired or signed out | A 401 to a browser that still sends a `SESSION` cookie for a session that ended carries `X-Session-Expired: true` (`SessionExpiredHeader`). The web app shows "Your session has expired" for that, or when a session it was using ends; after a logout there is no cookie, so it shows the signed-out page instead. |

What a session does **not** pick up: group changes at the identity provider. Groups (and so admin rights from admin
groups) are read at sign-in and kept until the session ends.

No JWT is ever a browser session. Bearer JWTs are off (`micronaut.security.token.bearer.enabled: false`); the machine
and admin APIs read their own bearer tokens through their own `AuthenticationFetcher`s. Micronaut trusts the identity
provider's signing keys (its `jwks_uri`) for every JWT, to check the ID token at sign-in, so `SessionIssuerValidator`
is kept as a backstop: it refuses any JWT whose `iss` is not Credroster's own, except the sign-in's own ID token check.

Calls to the browser API that change state must carry an `X-Requested-With` header and come from the same origin
(`ApiGuard`). A page on another site cannot add that header without a CORS preflight, which this server never allows,
and browsers send `Origin` and `Sec-Fetch-Site` on such requests, so cross-site writes are refused. Every browser API
response is `no-store`.

Full-page navigations that need cookies and redirects are server routes, not API calls: `RootController` serves `/` and
sends `/login/start` to the identity provider.

### The versioned admin API and its duplication

`/api/v1/admin/**` is a **stable, versioned contract** for automation (Terraform, CI), deliberately separate from the
browser API. The browser API (`/api/admin/**`) is the web app's *private* API: authenticated by the person's cookie
session, shaped for interactive use (server ids, credential guides, partial edits), and free to change because the
frontend and backend ship together. Terraform is an external, long-lived client that needs the opposite — non-interactive
key auth, operations keyed by a **natural key** (a spec's `key`, an identity's `name`), idempotent create-or-replace and
delete, and a contract that does not shift under it. The two are different *facades over the same domain*, not two
implementations.

**Shared vs. duplicated.** The business logic is shared: both facades call the same services with the same `Principal`,
so there is no duplicated logic, validation or 409 handling. The duplication is only a thin **controller + DTO** per
resource. An admin-key request is turned into an `Authentication` by `AdminApiKeyAuthenticationFetcher`, and
`AdminApiPrincipals` rebuilds the domain `Principal` (the key's service actor) so the shared services are called
unchanged — the same way `ApiSupport` resolves a signed-in person for the browser API.

| Resource | Browser controller (private, by id) | Versioned controller (contract, by natural key) |
|---|---|---|
| Specs | `SpecsApiController` | `V1SpecsController` |
| Identities | `IdentitiesApiController` | `V1IdentitiesController` |
| Issuers | `IssuersApiController` | `V1IssuersController` |
| Workload trust | `WorkloadsApiController` | `V1WorkloadTrustController` |
| Sources | `AdminApiController` (sources) | `V1SourcesController` |
| Notifications | `NotificationsApiController` | `V1NotificationsController` |
| Audit settings and streams | `AuditSettingsApiController` | `V1AuditSettingsController` |
| Audit log (read) | `AuditApiController` | `V1AuditController` (scope `audit:read`) |

**Extent of the surface.** The versioned API exposes what automation should own — specs, identities, issuers,
workload trust, sources, notification settings and channels, audit settings and streams — plus reading the audit log
(for a SIEM, with an `audit:read` key). It deliberately **omits** admin-group management, user management,
offboarding, credential values and the SCIM token; those stay on the browser API only, so even a full-scope key cannot
read them. A key can change a source's address, but people's credentials are pinned to the address they were added
under (`DestinationPins`), so Credroster does not send them to the new one until each owner confirms (see
[who can read values](../guide/concepts.md#who-can-read-values)).

**Its own OpenAPI document.** The versioned admin API is published as a separate OpenAPI spec — the `admin-v1`
group (`@OpenAPIGroupInfo` on `Application`, `@OpenAPIGroup("admin-v1")` on the `V1…` controllers) — so the stable
contract integrators and the Terraform provider consume is isolated from Credroster's internal spec, which carries no
compatibility promise. The build emits two files under `META-INF/swagger/`: `credroster-admin-api-v1-admin-v1.yml` (only
the `/api/v1/admin` surface) and `credroster-0.0.1-internal.yml` (everything else). See `server/openapi.properties`.

## Organizations

The data model is per organization: every table carries an organization id and every query is scoped by it. v1 runs
with one organization, the **default organization** (`DefaultOrganization`, code `default`), created on first start from
`credroster.default-org`.

- Every request is for the default organization (`OrganizationResolver`). Its pages are at the root.
- Anyone who signs in joins it, or only people whose email is on its domain when one is set.
- Admins: people in an admin group (`Identity.groups` reads the ID token's `groups`, `roles` and `realm_access.roles`),
  people flagged admin, and bootstrap admin emails. Admin groups and emails from configuration are checked on every
  request and never copied into the database, so configuration can always restore admin access. See
  [Keycloak](../guide/setup/keycloak.md#how-credroster-decides-who-is-an-admin).

### Organizations

Credroster serves one organization, the default one. The data model is per organization, so every table and service
takes an organization.

`OrganizationResolver` returns the default organization for every request, and `PrincipalResolver` checks membership
on every request. Tests replace `OrganizationResolver` (test classpath only) so that each test class works in an
organization of its own, picked with an `X-Test-Organization` header.

Per-organization sign-in is not built: everyone signs in through the one configured OIDC client. If it is needed,
either build dynamic OIDC client resolution (each organization's issuer and client from its settings) or put Keycloak in
front as a broker with each organization as an identity provider.

## Organization settings

Settings are sections, each with its own endpoint under `/api/admin/settings/...` and its own modal:

| Section | Endpoint | Validated and saved by |
|---|---|---|
| General: name, email domain, contact | `PUT profile` | `OrganizationSettingsService.saveProfile` |
| Admins: admin groups, admin people | `PUT admin-groups`, `POST admins`, `POST admins/{id}/remove` | `OrganizationSettingsService`, `OrganizationService` |
| Secret store | `PUT secret-store` | `OrganizationSettingsService.saveSecretStore` |
| Exchange tokens | `PUT tokens` | `OrganizationSettingsService.saveTokens` |

- Ordinary values are columns on `organization`. `admin_role_name` holds the stored admin groups, comma separated.
- Secrets (such as a secret store backend's token or key) are written to the platform store through
  `PlatformSecrets` at `orgs/<id>/config/...`, and the organization stores only that path. The API returns a "set" flag,
  never the secret; a blank field on save keeps the stored one. Audit entries record that a secret changed, not its
  value.
- Saving checks what it configures: OIDC discovery for an issuer, a write/read/delete probe for a secret store.
  Addresses supplied by admins go through `OutboundUrlGuard` (`OutboundAddressPolicy`: never link-local or a metadata
  service, private addresses only when allowlisted). The guard records each name it lets through in `OutboundHosts`,
  and `OutboundResolverProvider`, the JVM's name resolver, applies the policy again whenever any client resolves one of
  those names, so a name that rebinds to an internal address after the check is refused at the connection.
- The secret store is locked while any credential holds a value in it, because moving values between stores is not
  supported.

## Credentials and validation

1. Submitting a credential writes the value to the organization's secret store, saves a `PENDING` credential with the
   reference, and enqueues a validation job.
2. `CredentialValidator` asks the spec's source adapter to `inspect` the value. The adapter reports facts only
   (`Inspection`: live, dead or unknown; scopes; expiry; source account).
3. `VerdictEvaluator` turns the facts and the spec into a verdict; `CredentialValidator` applies it to the credential's
   state and audits the change. Rejected values are deleted from the secret store.
4. Active and degraded credentials are re-validated every `credroster.validation.interval` (default 6 hours). Each
   credential has at most one pending check job, keyed `credential.validate:<id>` (`CredentialChecks`, V30). Changing
   a spec's scopes or `allowUnverified`, and `POST /api/credentials/{id}/recheck`, bring that job forward to now
   instead of adding one, so the recurring chain never forks.

The rules, per source, are in [sources](../guide/sources/README.md).

## Package Layout

```
dev.credroster             (web/ holds the web app source)
  org/          Organization, OrganizationUser, DefaultOrganization, membership, Identity (email and groups)
  settings/     OrganizationSettingsService: profile, admin groups, secret store and token settings
  spec/         CredentialSpec: create, edit, archive, delete
  credential/   Credential, states, submit flow, validator
  source/     CredentialSource interface, adapters (github, apikey and named apikey:<key> instances with
                ApiKeySources and ApiKeyPresets), VerdictEvaluator, OutboundUrlGuard,
                OutboundAddressPolicy, OutboundHosts, OutboundResolverProvider
  secretstore/  SecretStore interface and backends (openbao, in memory for dev/test), PlatformSecrets
  exchange/     ExchangeToken and the machine API
  audit/        append-only audit log
  job/          Postgres job queue, runner, scheduler
  web/          serves the web app (SpaController, RootController, SpaPage)
  web/api/      the browser API: JSON controllers, DTOs, ApiGuard, kept thin
  auth/         organization and principal resolution
```

Controllers in `web/api/` and `exchange/` call the same services. Business rules (verdict logic, state transitions,
audit writes) live in the services, never in controllers.

## Web App

Source is in `web/`: React 19, TypeScript, Mantine 9, React Router, TanStack Query, Vitest.

```
src/api/         types (mirroring the DTOs), fetch client, one hook per endpoint
src/app/         organization shell (vertical navigation, acting-as banner, access errors), admin guard
src/components/  PageHeader, FormModal, ModalActions, ConfirmModal, QueryState, ...
src/pages/       credentials, tokens, CLI sign-in
src/pages/admin/ specs, sources, users, settings, audit
src/theme.ts     the Mantine theme; empty for now, so the app looks like default Mantine
```

The pages are at `/`, `/tokens`, `/cli-login` and `/admin/...`.

Design rules:

- **Vertical navigation** on the left (a burger menu on phones), from `web/src/app/navigation.tsx`. Everyone gets
  Credentials and Exchange tokens; admins also get four collapsible sections: Secrets, People and workloads, Audit and
  discovery, and Site settings. Settings pages sit in the section they configure. Every page has a Help link to its
  page on credroster.dev/docs. The contact and Log out sit at the bottom.
- **Pages are lists** with the page's main action as a button at the top right (`PageHeader`). Settings and sources
  are short summaries with an Edit or Configure button.
- **Every form opens in a centered modal** (`FormModal`). Closing it discards what was typed. Destructive actions ask
  first (`ConfirmModal`); a new token's value is shown once in its own modal.
- Default Mantine look, light and dark by system setting. Notifications appear bottom right so they never cover the
  top-right button.

Notes:

- Submitting a credential returns `PENDING`. The credentials list polls every two seconds while any credential is
  pending and stops when none are.
- A revealed secret hides itself after 30 seconds. Every reveal writes an audit entry.
- A 401 from the API sends the person to `/login/start`.
- `?as=<id>` means an admin is acting as an identity; links keep it, and the page shows a banner.

## Backend Decisions

- **Tenancy:** services receive a `Principal` that already carries the resolved organization, so the organization
  filter on queries is hard to forget.
- **Jobs:** a Postgres job table claimed with `FOR UPDATE SKIP LOCKED`, run by Micronaut's scheduler. Failed jobs retry
  with exponential backoff. No extra infrastructure, and jobs survive restarts.
- **Audit:** an append-only table written in the same transaction as the action it records, so an action never
  happens without its audit row.
- **Schema:** Flyway migrations in `server/src/main/resources/db/migration`, applied to the `credroster` schema
  (`currentSchema=credroster` on the JDBC URL); `schema-generate` is off.
- **JSON:** responses always include empty lists and nulls (`micronaut.serde.serialization.inclusion: ALWAYS`), so the
  TypeScript types hold.

## Production Configuration

Running outside development is covered in [deployment](../guide/setup/deployment.md): the container image, the environment
variables Credroster needs, health checks, and Postgres/OpenBao backup and restore.

- There is no session signing secret: browser sessions are server-side, in Postgres (see
  [browser sessions](#browser-sessions)).
- The platform secret store, the datasource and the OIDC client are all chosen from the environment
  (`CREDROSTER_SECRET_STORE_PLATFORM_TYPE` and its fields, `DATASOURCES_DEFAULT_*`,
  `OAUTH_ISSUER`, `OAUTH_CLIENT_ID`, `OAUTH_CLIENT_SECRET`). There is no `application.yml` default for the platform store;
  development configures it the same way, in `.env.local`.
