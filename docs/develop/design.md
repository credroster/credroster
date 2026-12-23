# Credroster: design

The product's goals, data model and the decisions behind them. For the concepts as people using Credroster meet them,
see [concepts](../guide/concepts.md); for what is built, the [roadmap](../roadmap.md).

## What is Credroster?

Credroster models people (users) and their "credentials". Tenancy is based on "Organization": the data model is
per organization, though v1 runs a single one.

The MVP is the core loop: admins declare credential specs, people save credentials that are checked against them and
kept in a secret store, Credroster keeps verifying them, and applications fetch them with exchange tokens. It runs with a
single **default organization** (see below). The data model stays per organization.

### Goals

- Organization and user management with sign-in through an OIDC identity provider and automated provisioning
  (SCIM 2.0).
- Declarative Credential Specs defined by administrators to enforce least-privilege source scopes (e.g., GitHub
  `repo:status`, `read:packages`).
- Guided and manual credential creation workflows that remove configuration friction for engineers. Guidance is
  source specific (see Source Adapters).
- Pluggable secret storage so organizations can keep secrets in their preferred backend: OpenBao, HashiCorp Vault,
  AWS Secrets Manager, Azure Key Vault and Google Secret Manager are built; Infisical is not. An in-memory store is a
  dev/test-only fallback.
- Continuous and on-demand validation to detect revoked, expired, or degraded credentials.
- Scoped access for applications: a user creates an exchange token that lets an application request credentials for a
  listed set of credential specs, on that user's behalf, with an expiry.
- Audit of every action, queryable per organization and per user.

### Non-goals (v1)

- Several organizations in one installation.
- Source-side revocation as a general guarantee (only where an adapter supports it).

## Data Model

### Organization

- id
- name
- code (the organization's identifier)
- domain: people whose email matches it may join on their own. Empty means only people an admin adds can enter.
- admin role name (optional): the IdP role/claim that makes someone an admin. Admins can also be flagged in Credroster.
- source configuration (per source): e.g. GitHub Enterprise base URL, OAuth client used for revocation. Secret
  parts are stored in Credroster's own secret store.

Settings, edited by org admins on the Settings pages. Ordinary values are columns on the organization;
secrets are kept in Credroster's own (platform) secret store and the organization holds only a reference (the path)
to each, so a secret can be replaced but never read back.

- **General:** name, email domain (above) and a contact (name and email) shown to people in the app.
- **Admins:** admin groups (the configured ones read-only, more can be added), and admin people added by email (they
  become admins when they first sign in, or at once if already members). Bootstrap admins are listed but cannot be
  removed there.

- **Secret store:** where credential values are kept: Credroster's own platform store (separated per organization),
  OpenBao, HashiCorp Vault, AWS Secrets Manager, Azure Key Vault or Google Secret Manager, or in memory (development
  only); see [secret stores](../guide/setup/secret-stores.md). Saving checks the store by writing, reading and deleting
  a test value. It cannot be changed while credentials hold values in it, because
  moving values between stores is not supported yet.
- **Exchange tokens:** the maximum lifetime of a token and the default the create form starts with. Lowering the maximum
  affects new tokens only.
- **Provisioning, API keys, Notifications, Audit:** the SCIM token, admin API keys for automation, email and channels
  (see [notifications](../guide/tasks/notifications.md)), and audit retention and streams (see
  [the audit log](../guide/tasks/audit.md)).

### OrganizationUser

- id
- name
- email
- organization
- type: `PERSON`, `IDENTITY` (a service identity), `TEAM` (a team from the identity provider, which owns shared
  credentials; see [Team](#team)), or `SYSTEM` for the accounts Credroster keeps for its own automated actors (never
  shown)
- status: active or deactivated (drives lifecycle management and revocation)
- admin: flagged as an organization admin inside Credroster (in addition to the IdP admin role)
- any other fields required for lifecycle management

### Team

A team owns shared credentials through an `OrganizationUser` of type `TEAM` with the same id, so every per-owner path
(serving, replacing older values, the dependency map, notifications, the audit subject) works unchanged. What only a
team has is in `team`: its `key` (for `?team=`), the identity provider's value the rule matched (`claim_value`), and the
SCIM group it follows by id once a global admin linked one with that name (`scim_group_id`).

- **The rule** (`team_settings`): on or off, the claim (null: the group claims) and an optional prefix. A team is created
  the first time a matching value appears at sign-in or in a SCIM group (`TeamMembership`). SCIM never links a group to
  a team by itself: a SCIM `displayName` has no path, so a nested or duplicate group could otherwise take over an
  existing team. A global admin picks the group (`TeamService.followScim`).
- **Membership is never stored as a grant.** It is worked out on each request: for a team that follows a SCIM group,
  from that group's members (`scim_group_member`); for any other, from the session's claims (a CLI session keeps the
  matched values of the browser session that approved it, `cli_session.team_claims`). `team_member_seen` records who
  was last seen where, for display and reports only.
- **Team admins** (`team_admin`) are assigned by global admins, count only while the person is a member, and are
  removed when Credroster sees them leave (sign-in, SCIM, deactivation through the `UserDeactivated` event).
- `Principal` carries the person's `TeamRoles` (member of, team admin of, the matched claim values); `AccessService`
  lets members read a team's values and team admins and global admins manage them.

### Account

Someone who signed in through the public login, independent of any organization (id, email, name). Signing in creates
the account; it grants no access to any organization. An `OrganizationUser` with the same email is what makes someone a
member.

### The default organization

Every installation has one organization, created on first start from `credroster.default-org` (code `default`, name,
email domain). After that, admins edit those on the Settings page and the configuration is not applied again.

- Anyone who signs in through the configured OIDC provider joins it, or only people whose email is on its domain when
  one is configured. Deactivated people stay out. The email must be verified: by default a token whose `email_verified`
  is not true is refused, so an identity provider that issues unverified or self-chosen emails cannot be used to join a
  domain-gated organization or be resolved as an admin (`credroster.auth.require-verified-email`, on by default).
- Admins are: people in one of the **admin groups** (identity provider groups or roles, read from the token's `groups`,
  `roles` and `realm_access.roles` claims; a group path `/x` also matches `x`), people made admin on the Settings or
  Users page, and the **bootstrap admins** (`credroster.default-org.admins`). Admins cannot remove themselves.
- Admin groups come from two places that both count: configuration (`credroster.default-org.admin-groups`, default
  `credroster-admins`) and the Settings page. Configured groups and bootstrap admins are never copied into the database,
  so the first person to sign in from a configured group is an admin, a restart never undoes a Settings change, and
  whoever runs the server can always restore admin access through configuration. Settings shows them read-only.
- Admins see the Settings page and define credential specs.
- Its pages are at the root (`/`, `/tokens`, `/admin/...`), and every request is for it.
- Signing in goes straight to the identity provider (`/login/start`); there is no email form or organization list.

### CredentialSpec

- id
- name: free text, for display
- key: URL-safe id (lowercase letters, digits, `-`, `_`), suggested from the name and fixed once the spec exists.
  Applications read a credential at `/api/v1/credentials/{key}` (the spec id works too)
- source: source of the credential (`github`, `gitlab`, `gitea`, `forgejo`, a named API key source `apikey:<key>`, or
  the original `apikey`)
- description
- instructions
- scopes
- allowUnverified: whether a credential the source cannot verify may be accepted as "attested" (default: false)
- rotation policy
- organization

Admins define, edit, archive and delete specs. The source cannot change after creation, because existing credentials
were checked by it. Changing the scopes or `allowUnverified` checks the spec's live credentials again at once (in the
background); specs have no version, since an admin who changes one wants every credential to conform to it now. A spec
that any credential or exchange token uses cannot be deleted; once all its credentials are revoked, rejected or expired
it can be archived instead. An archived spec is hidden from the lists people choose from and takes no new credentials,
exchange tokens or trust policies, but keeps its key, name and history, and can be unarchived.

### Credential

- id
- user: the owner. For a person, only the owner can see the value and admins can only revoke the credential in
  Credroster. For an identity, any organization admin can read, set and revoke the value.
- credential spec
- valueReference: reference to the actual value in the organization's secret store
- state: see Credential States
- verification: `VERIFIED` or `ATTESTED`
- sourceSubject: the source account the credential belongs to
- expiry
- last validated timestamp

Each row is one **value**. A person's values for one spec together are what the app shows as one credential, with an
**Add new value** button. The **current** value is the newest one that passed its check; it is the one applications
receive. A new value is checked first while the current one keeps working; once it passes, every older value for that
spec is revoked as `replaced by a newer value` and deleted. A new value that fails changes nothing.

### Who depends on what

Credroster shows which applications depend on each credential: an application depends on a credential for a spec when one
of its owner's exchange tokens covers the spec, or, for an identity, when one of its trust policies does (a workload).
Each credential lists those applications with their token's state, the last read and the reads in the last 30 days (from
the audit log). For a person, admins see the whole picture on **People and workloads → Users → Impact**: every
credential, the source accounts, and the applications that would stop working without them. Nothing extra is stored; it
is computed from tokens and the audit log.

### Offboarding

**People and workloads → Users → Offboard** (people only; identities are deactivated instead): the impact is recorded, the
person is deactivated (sign-in and exchange tokens stop), their exchange tokens are revoked, their credentials are
revoked in Credroster and at the source where possible, and a report is kept (`offboarding` table, audit
`USER_OFFBOARDED`). The report lists credentials to revoke at the source by hand and the applications that need a
new owner. See [Offboarding](../guide/tasks/offboarding.md).

**Workload identity** (People and workloads → Identities): trust policies let a workload read credentials by presenting
its own OIDC token (GitHub Actions, GitLab CI, Kubernetes, cloud workload identity) as the bearer on `GET
/api/v1/credentials/...`, acting as an identity, so no secret is stored with it and nothing is issued: the token is
verified on every call. A policy needs at least one specific claim, and may set a maximum token age. See [Workload
identity](../guide/tasks/workload-identity.md).

**Audit and discovery → Leaks** traces a leaked value to its credential (in any state) or exchange token, with owner, source
account and readers, and revokes it. Credentials carry a keyed fingerprint of their value (HMAC-SHA256, key in
Credroster's own secret store), kept after the value is deleted; the pasted value is not stored. See
[Responding to a leak](../guide/tasks/leaks.md).

Identity sources provision people over SCIM 2.0 (`/scim/v2`, bearer token from People and workloads → Provisioning).
Deactivating or deleting someone there offboards them here; see [SCIM provisioning](../guide/setup/scim.md).

### ExchangeToken

A custom, opaque, scoped and expiring token. It does not follow RFC 8693 or any other standard.

- id
- user: the subject whose credentials the token can read
- createdBy: the actor who created it (the user themselves, or an admin for an identity)
- application: label for the application that will hold it
- credential specs: the specs the holder may request credentials for
- expiry
- status: active or revoked

The token value is shown once and stored only as a hash. An application presents it to fetch the current value of any
credential of `user` whose spec is listed. Every use is audited.

### Credential States

`PENDING` (submitted, not yet validated) -> `ACTIVE` -> `DEGRADED` | `EXPIRED` | `REVOKED`
`PENDING` -> `REJECTED` (failed its first validation)

- A source being unreachable never changes state. The validation job retries.
- `REJECTED`: the first validation failed (scopes differ from the spec, the source cannot verify and the spec does
  not allow that, the source rejected it, or it belongs to a different source account than the user's other
  credentials for that source). The value is discarded.
- `REVOKED` means revoked in Credroster, or found dead at the source on re-validation. Whether the source also
  revoked it is tracked separately (`UNSUPPORTED`, `REVOKED`, `FAILED`, `REVOKED_AT_PROVIDER`).
- `EXPIRED`: the source rejected it after its known expiry passed.
- `DEGRADED`: it no longer matches its spec, or the source account changed. It is not served to applications.
- Only `ACTIVE` credentials are served through exchange tokens.

## Source Adapters

Each source (GitHub, generic API key, ...) is an adapter. Adapters are stateless, never persist secrets, and declare
capabilities up front so the core never calls an operation an adapter does not support.

| Operation    | Required | Purpose                                                                                       |
|--------------|----------|-----------------------------------------------------------------------------------------------|
| `descriptor` | yes      | id, credential kind (PAT, API key, OAuth token, app token), capabilities, known scope catalog |
| `checkSpec`  | yes      | confirm a spec's scopes exist for this source when an admin saves it                        |
| `guide`      | yes      | steps for the user to create a compliant credential                                           |
| `inspect`    | yes      | given a value: liveness, granted scopes (if knowable), expiry, source subject               |
| `revoke`     | optional | revoke at the source                                                                        |
| `rotate`     | optional | rotate programmatically                                                                       |

- **Guide steps** are data rendered by the frontend: `Instructions`, `DeepLink` (prefilled scopes where the source
  supports it), or `OAuthRedirect` (the callback delivers the token, no pasting).
- **`inspect` reports facts only.** Liveness is `LIVE`, `DEAD`, or `UNKNOWN`. The core turns the facts and the spec
  into a verdict: `VERIFIED`, `VIOLATION`, `UNVERIFIABLE`, or `DEAD`.
- **`UNVERIFIABLE`** is accepted as `ATTESTED` only if the spec sets `allowUnverified`; otherwise it is rejected.
- **Source subject binding:** the subject returned by `inspect` is stored on the credential. For a `PERSON` it must
  be the user's own source account; for an `IDENTITY` it is the bot account the admin registered.
- **Submit flow:** inspect, verdict, store value, write `Credential`, audit. The row is written as `PENDING` first so a
  failed store write never leaves a reference to a missing value.
- **Validation is a job.** The initial check and scheduled re-validation both run as background jobs. Submitting a
  credential returns `PENDING` and the result is reported when the job completes.
- **Outbound calls** use per-organization source configuration, so base URLs need SSRF protection (allowlist, block
  private ranges).
- **Adapters:** GitHub, GitLab and Forgejo (introspectable), Gitea and API key sources (unverifiable, so attested). See
  [sources](../guide/sources/README.md).

## Base Credroster Needs

- A secret store for the secret storage configuration of organizations: Credroster's own
  platform store, any of the supported backends, configured from the environment (see
  [secret stores](../guide/setup/secret-stores.md#credrosters-own-platform-secret-store); backing it up is in
  [deployment](../guide/setup/deployment.md#backup-and-restore)).
- Postgres database.
- A job runner for validation, notifications, access reviews and audit streams.

## Decisions

1. **First user joins an organization:** v1 has only the default organization, configured by whoever runs Credroster.
   People are provisioned just-in-time on sign-in, and admins come from configuration, the IdP admin role, or the
   Users page.
2. **Revocation:** split into revoke in Credroster (always: delete the value, block exchange tokens, audit) and revoke at
   the source (only if the adapter supports it: GitHub, GitLab, API key sources with a `revokeUrl`; not Gitea, whose
   tokens need the owner's password to delete). Replaced values are revoked at the source too unless the spec turns that
   off. If the source cannot be revoked, record that; for an offboarding, the admins' notification lists what to revoke
   by hand (see [notifications](../guide/tasks/notifications.md)). Offboarding a person runs this for all their
   credentials (People and workloads → Users → Offboard).
3. **Exchange token format:** custom, whatever supports the use case. No standard is followed if it gets in the way.
4. **Identities:** any organization admin can manage any identity, including reading and setting its
   credential values and creating its exchange tokens. Because no single admin owns an identity, deactivating an
   admin does not orphan it or trigger revocation.
5. **Exchange token lifetime:** an organization can set a maximum expiry for exchange tokens, and token creation
   rejects anything longer. Lowering the maximum applies only to new tokens; existing tokens keep their expiry.
6. **Teams come from the identity provider (December 2026).** Membership is what the sign-in claims (the group claims
   or one custom claim) or a SCIM group say, never something Credroster stores; a SCIM group, once a global admin links
   it, decides alone. Teams are created on first sight under a rule a global admin sets. Team admins are assigned by
   global admins and count only while they are members; members only read shared credentials. A person's own value wins
   on the machine API; several teams and no own value is a `409` until `?team=` picks one. Teams have no exchange
   tokens. Specs stay global. The plan and its trade-offs are kept outside this repository.

## Open Questions

None at the moment.
