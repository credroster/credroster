# APIs

Credroster has three APIs meant for programs. Everything under `/api/` other than `/api/v1` is the web app's own API: it
needs a browser session and same-origin requests, and can change without notice.

| API | Path | Authenticated with | For |
|---|---|---|---|
| [Credentials](#reading-credentials) | `/api/v1/credentials` | An exchange token, or a workload's OIDC token | Applications, CI jobs, pods and agents reading values |
| [Admin](#the-admin-api) | `/api/v1/admin` | An admin API key | Automation and the Terraform provider managing configuration |
| [SCIM](#scim) | `/scim/v2` | The organization's SCIM token | Identity providers provisioning people |

Every call sends its token as `Authorization: Bearer <token>`. Errors are JSON with a `message`.

## Reading credentials

```
GET /api/v1/credentials
GET /api/v1/credentials/{spec}
Authorization: Bearer <exchange token (cst_...) or the workload's OIDC token>
```

- `GET /api/v1/credentials` lists the specs the caller may read: `specId`, `key`, `name`, `source`, and `available`
  (whether there is an active credential to read).
- `GET /api/v1/credentials/{spec}` returns the current value of the spec, by key (or id):

  ```json
  {"specId": "…", "specKey": "deploy-key", "specName": "Deploy key", "value": "…", "verification": "VERIFIED", "expiry": "2027-01-31T00:00:00Z"}
  ```

  `verification` is `VERIFIED` or `ATTESTED`; `expiry` is `null` when the source reports none.

A workload whose token matches several trust policies adds `?policy=<name>`.

| Status | Meaning |
|---|---|
| `401` | The token is missing, unknown, expired, or cannot be trusted; its trust policy is disabled; or the exchange token's owner is deactivated |
| `403` | The token may not read this spec: no trust policy matches, the token is older than the policy allows, the workload's identity is deactivated, or the spec is not covered (a key that names no spec answers the same, so a token cannot find out which keys exist) |
| `404` | The token may read the spec, but there is no active credential for it |
| `409` | Several trust policies match; name one with `?policy=`. For a CLI session: several of the person's teams hold the spec and they hold none; name one with `?team=` |

The [`credroster` CLI](tasks/cli.md) wraps these two calls, with an exchange token, a workload's OIDC token, or a CLI
session (`css_...`) from signing in with the browser. A CLI session reads the credentials its person holds and the
shared credentials of their [teams](tasks/teams.md): the list is those, and a spec none of them holds is `404`.

For a CLI session, the person's own value comes first; with none, the one team's that holds one. `?team=<key>` reads
that team's value instead (`403` if the person is not in it, `404` if it holds none), and on the list shows only that
team's. A list entry adds `owner` (`self`, the team's key, or `null` when several teams hold one) and `teams` (the keys
of the teams that hold one); a value adds `owner` (`self` or the team's key). Both are `null` or empty for exchange
tokens and workloads, which refuse `?team=` with `400`.

The CLI gets its session from `POST /api/v1/cli/session` with `{"code": "csc_...", "verifier": "..."}`: the one-time
code a signed-in person approved on the web app's `/cli-login` page, and the PKCE verifier whose S256 challenge that
page was opened with. A wrong, expired or used code is `400`, and a code is spent by its first try.
`DELETE /api/v1/cli/session` with the session as the bearer token ends it.

Every read is audited as `CREDENTIAL_READ`. See [concepts](concepts.md#reading-credentials) for the two kinds of token
and [workload identity](tasks/workload-identity.md) for trust policies and per-platform examples.

## The admin API

An admin creates an **admin API key** (`cat_...`) on **Site settings → API keys**, with a scope:

- `admin`: everything below, including the audit log;
- `audit:read`: only `GET /api/v1/admin/audit`, for a SIEM or an auditor's tooling.

Changes made with a key are audited under its name. Requests are limited per key (300 a minute by default; see the
[configuration reference](configuration.md#apis)).

| Resource | Routes |
|---|---|
| The key itself | `GET /api/v1/admin/whoami` |
| Sources | `GET /api/v1/admin/sources`, `GET/PUT/DELETE /api/v1/admin/sources/{id}` |
| Specs | `GET /api/v1/admin/specs`, `GET/PUT/DELETE /api/v1/admin/specs/{key}` |
| Identities | `GET /api/v1/admin/identities`, `GET/PUT/DELETE /api/v1/admin/identities/{name}` (delete deactivates) |
| Issuers | `GET /api/v1/admin/issuers`, `GET/PUT/DELETE /api/v1/admin/issuers/{name}` |
| Trust policies | `GET /api/v1/admin/workload-trust`, `GET/PUT/DELETE /api/v1/admin/workload-trust/{name}` |
| Notifications | `GET/PUT/DELETE /api/v1/admin/notification-settings`, `GET /api/v1/admin/notification-events`, `GET /api/v1/admin/notification-channels`, `GET/PUT/DELETE /api/v1/admin/notification-channels/{name}` |
| Audit settings and streams | `GET/PUT/DELETE /api/v1/admin/audit-settings`, `GET /api/v1/admin/audit-streams`, `GET/PUT/DELETE /api/v1/admin/audit-streams/{name}` |
| Audit log | `GET /api/v1/admin/audit` (scope `audit:read`); see [the audit log](tasks/audit.md#pulling-with-an-api-key) |

`PUT` creates or replaces the resource named in the path, and `DELETE` of something already gone succeeds, so the API
can be applied repeatedly; deleting something still in use (a spec with credentials) answers `409`. Secret fields are
write-only: they are never returned. Credential values cannot be read or written through it.

The [Terraform provider](https://github.com/credroster/terraform-provider-credroster) is built on this API.

### OpenAPI description

The server builds an OpenAPI description of the admin API into its jar (`META-INF/swagger/`). A development server
(`MICRONAUT_ENVIRONMENTS=dev`) serves it at `/swagger/` with a browsable view at `/swagger-ui/`; production does not
expose it.

## SCIM

SCIM 2.0 users and groups at `/scim/v2`, with a token from **People and workloads → Provisioning**. See [SCIM provisioning](setup/scim.md).
