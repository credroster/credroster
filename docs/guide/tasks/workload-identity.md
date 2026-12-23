# Workload identity

CI jobs, Kubernetes pods and agents read credentials with **their own identity token**: no stored secret, and nothing
issued in exchange. The workload asks its platform for a short-lived OIDC token and sends it to Credroster as the bearer
on the call that reads the credential. Credroster verifies it and matches a trust policy on every call.

```
workload ──(OIDC token from its platform)──► GET /api/v1/credentials/{spec-key}
```

```
curl -H "Authorization: Bearer $OIDC_TOKEN" https://credroster.example.com/api/v1/credentials/deploy-key
```

The [`credroster` CLI](cli.md#in-ci-and-pods-with-the-workloads-own-token) does this in one command per platform,
and masks the values in the build log; each platform below shows it beside the raw call.

Because the token is checked on every call, **disabling a policy, or deactivating its identity, takes effect on the next
read**, and a workload's access never outlives its token.

## 1. Create an identity and say who may act as it

A workload acts as an **identity**, never as a person: a service identity that owns the credentials the workload reads
(see [Identities](#identities)). **People and workloads → Identities → New identity** walks through it:

1. **Name it**, and choose the credentials (specs) it may read.
2. **Pick the issuer** that mints the workload's token — one of your configured issuers (**People and workloads →
   Identities → Issuers**), or add one from the same dropdown. The issuer is the root of trust; its platform decides
   what else to fill in: a GitHub, GitHub Enterprise, Forgejo or Gitea repository (and a branch or environment), a
   GitLab project (and a branch), a Buildkite organization and pipeline (and a branch), a Kubernetes namespace and
   service account, or free-form claims for any other OIDC issuer. Credroster builds the trust policy from the issuer's
   URL and your claims. Optionally set a maximum token age.
3. **Copy the snippet** it shows (the workload's one call, with the spec key filled in), then open the identity and add the
   credential values on its **Credentials** tab.

It creates the identity and its first trust policy together: if the policy is not valid, nothing is created.

## 2. Trust policies

A trust policy is one way to authenticate as an identity. More are added later on the identity's **Trust policies** tab
(**Add trust policy**); one identity can have many, for example one per repository or branch, each reading only what it
needs:

| Field | Meaning |
|---|---|
| Name | Also the application name in the audit log and the dependency map (`workload: <name>`). |
| Issuer | The configured issuer whose tokens this policy accepts: GitHub Actions, GitHub Enterprise, GitLab CI, Forgejo or Gitea Actions, Buildkite, a Kubernetes cluster, or another OIDC issuer (Keycloak, Google or Azure workload identity). Its URL must match the token's `iss` exactly. |
| Audience | The token's `aud` must include it. The workload asks for a token with this audience. The new-identity flow fills in `<Credroster's address>/w/<identity id>`, which keeps the token tied to Credroster and to this identity; the admin API and Terraform take any value. |
| Required claims | `claim=value` lines, `*` matches anything. On a **shared issuer** (GitHub Actions, gitlab.com, Buildkite) the policy must **pin your account**: `repository_owner`, `repository_owner_id` or `repository` on GitHub; `namespace_id`, `namespace_path` or `project_path` on GitLab; `organization_id` or `organization_slug` on Buildkite, with no `*` in the owner part. `repository=example-org/*` is fine; `repository=*/*` is refused. On any other issuer, at least one claim must have no `*`. Names can be reused after an organization is renamed or deleted, so prefer the `*_id` claims where you can. |
| Acts as | The identity the policy belongs to. |
| May read | Some or all of the specs the identity holds. A spec the identity holds no active credential for gets a `404` until a value is added (the identity page warns about it). |
| Maximum token age | Optional, in minutes (1 to 1440). Refuse tokens the platform issued longer ago than this (judged by the token's `iat`; a token without one is refused). Empty means no limit: the token's own expiry decides. Use it for issuers whose tokens live long (Keycloak's default is an hour). |
| Enabled | A disabled policy matches nothing. |

If several enabled policies match one token, the workload names one with `?policy=<name>`; otherwise it gets `409`.

### Configured issuers

**People and workloads → Issuers** is the catalog of OIDC issuers your organization trusts, and the **issuer is the first
thing you pick** when creating an identity or a trust policy — it is the root of trust, and its platform decides which
claims the form asks for. GitHub Actions, GitLab (gitlab.com) and Buildkite are built in and always available. An
organization that added its own issuer named Buildkite before it was built in keeps that one instead, so nothing that
refers to it by name changes. Add the others once, giving each a friendly name and its instance address; Credroster
derives the real issuer URL from the platform:

| Platform | Issuer URL derived from the address |
|---|---|
| Gitea | `<address>/api/actions/oidc` |
| Forgejo | `<address>/api/actions` |
| GitHub Enterprise Server | `<address>/_services/token` |
| GitLab (self-managed) | the address itself |
| Kubernetes cluster | the cluster's service-account issuer, the address itself |
| Another OIDC issuer | the address itself (Keycloak, a cloud workload identity, ...) |

You can add an issuer inline from the trust form (the "Add a new issuer…" entry) without leaving the page. The catalog
is also an audit of who you trust: a policy stores its own resolved issuer, so removing an issuer here never changes
which tokens an existing policy already accepts, and a policy whose issuer is no longer listed stays editable.

A workload that *runs* on one platform but is handed its token by a different OIDC provider (say a Forgejo job
presenting a Keycloak token) trusts the **provider that mints the token** — add that provider as the issuer; where the
job physically runs does not matter to the check.

## 3. Read

```
GET /api/v1/credentials/{spec-key}
Authorization: Bearer <the workload's OIDC token>
```

Add `?policy=<name>` when several policies match. `GET /api/v1/credentials` lists what the workload may read. The answer
is the credential's value:

```json
{"specKey": "deploy-key", "value": "...", "verification": "ATTESTED", ...}
```

The same two routes also accept an **exchange token** (`cst_...`), which a person creates for an application that has no
platform identity (see [Agents](#agents)). A token is only treated as the kind its shape says: a `cst_` value is never
tried as a JWT, and a JWT is never looked up as an exchange token.

In the examples, `AUDIENCE` is the policy's audience, for example
`https://credroster.example.com/w/0f3b6c1e-...` (the identity's id is on its page).

## GitHub Actions

Policy: issuer **GitHub Actions**, claims for example `repository=example-org/api` and `ref=refs/heads/main` (or
`environment=production`).

The simplest is the [GitHub Action](ci.md#github-forgejo-and-gitea-actions) (`credroster/credroster-action`). With the
CLI:

```yaml
permissions:
  id-token: write   # lets the job ask GitHub for an OIDC token
  contents: read

steps:
  - name: Read the deploy key from Credroster
    env:
      CREDROSTER_URL: https://credroster.example.com
      CREDROSTER_IDENTITY: 0f3b6c1e-...           # the audience is <url>/w/<identity>
    run: credroster env --oidc github deploy-key --format github-env   # masked, then in $GITHUB_ENV
```

Without it:

```yaml
steps:
  - name: Read the deploy key from Credroster
    env:
      CREDROSTER: https://credroster.example.com
      AUDIENCE: https://credroster.example.com/w/0f3b6c1e-...
    run: |
      oidc=$(curl -sf -H "Authorization: bearer $ACTIONS_ID_TOKEN_REQUEST_TOKEN" \
        "$ACTIONS_ID_TOKEN_REQUEST_URL&audience=$AUDIENCE" | jq -r .value)
      key=$(curl -sf -H "Authorization: Bearer $oidc" "$CREDROSTER/api/v1/credentials/deploy-key" | jq -r .value)
      echo "::add-mask::$key"
      echo "DEPLOY_KEY=$key" >> "$GITHUB_ENV"
```

## Forgejo Actions

Policy: choose **Forgejo Actions** when creating an identity, and give the instance address (for example
`https://codeberg.org`), the repository and a branch. Credroster trusts the issuer `<address>/api/actions` and requires
the `repository` claim (`owner/name`) and, for a branch, `ref=refs/heads/<branch>`. Policies made this way show a
**Workflow snippet**.

The workflow must opt in, at the top level or on a job, or the runner sets no token variables:

```yaml
enable-openid-connect: true
```

Then it requests the token with `ACTIONS_ID_TOKEN_REQUEST_URL` and `ACTIONS_ID_TOKEN_REQUEST_TOKEN` and
`&audience=<the policy's audience>`, as in the snippet, or uses the same [action](ci.md#github-forgejo-and-gitea-actions)
or `credroster env --oidc github` step as GitHub.
Fork pull requests never get a token.

- Credroster must be able to reach the instance to fetch its signing keys (`<address>/api/actions`, with
  `/.well-known/openid-configuration` below it). A private address needs the host in `CREDROSTER_ALLOWED_PRIVATE_HOSTS`.
- The `sub` claim is `repo:owner/name:ref:refs/heads/main`, or `...:pull_request` for pull requests. In a repository whose
  Actions were enabled on Forgejo 16 or later it uses numeric ids instead (`repo:owner-1/name-2:...`), so match on
  `repository`, as the preset does, rather than on `sub`.
- Forgejo's token docs: <https://forgejo.org/docs/latest/user/actions/security-openid-connect/>.

**Gitea Actions** has no preset. Gitea's OIDC support for Actions is not in a release yet; once it is, use **Another OIDC
issuer** with the issuer `<ROOT_URL>/api/actions/oidc`, and note its tokens differ from GitHub's (the job needs
`permissions: id-token: write`, and `sub` carries numeric ids). Until then, read with an exchange token kept as a Gitea
secret.

## GitLab CI

Policy: issuer **GitLab CI (gitlab.com)** (or your instance's URL), claims for example `project_path=example-org/api` and
`ref=main`. The [GitLab template](ci.md#gitlab-ci) wraps the CLI call below.

```yaml
deploy:
  id_tokens:
    CREDROSTER_ID_TOKEN:
      aud: https://credroster.example.com/w/0f3b6c1e-...   # the policy's audience
  script:
    # with the CLI, which reads $CREDROSTER_ID_TOKEN:
    - credroster run --url https://credroster.example.com --oidc gitlab deploy-key -- ./deploy.sh
    # or without it:
    - export DEPLOY_KEY=$(curl -sf -H "Authorization: Bearer $CREDROSTER_ID_TOKEN"
        https://credroster.example.com/api/v1/credentials/deploy-key | jq -r .value)
```

## Kubernetes

Policy: issuer = the cluster's service account issuer (`kubectl get --raw /.well-known/openid-configuration`), claims
for example `sub=system:serviceaccount:payments:api`. Mount a projected service account token with the policy's audience
and send it as the bearer, as above. Mounted at `/var/run/secrets/credroster/token` (as the identity page's snippet does),
the CLI finds it with `--oidc auto`: `credroster run --oidc auto deploy-key -- ./serve`. Credroster must be able to reach
the issuer's discovery document and keys; for a private cluster, publish them (many managed clusters do) or allow
Credroster to reach the cluster.

## Buildkite

Pick the built-in **Buildkite** issuer (`https://agent.buildkite.com`). The form asks for:

| Field | Claim |
|---|---|
| Organization (required) | `organization_slug`, or `organization_id` when you give its UUID |
| Pipeline (required, `*` for every pipeline) | `pipeline_slug`, or `pipeline_id` when you give its UUID |
| Branch (optional, `*` or empty for any) | `build_branch`, the bare branch name |
| Other claims (optional) | any other claim in Buildkite's token, such as `step_key=deploy` or `build_source=webhook` |

Every Buildkite organization shares the issuer, so the organization is required. Slugs can be reused after an
organization or pipeline is renamed or deleted; the UUIDs cannot (Buildkite's GraphQL API gives them as `uuid` on the
organization and the pipeline). A policy made earlier with **Another OIDC issuer** at the same URL opens under these
fields when edited, unless your organization kept its own issuer named Buildkite. Any claim the fields cannot show
stays in **Other claims**, so saving it changes nothing.

In a step, with the CLI:

```bash
credroster run --oidc buildkite --identity 0f3b6c1e-... deploy-key -- ./deploy.sh
```

The CLI asks `buildkite-agent oidc request-token` for the audience and registers each value with the agent's log
redactor. The [Buildkite plugin](ci.md#buildkite) does the same in an `environment` hook. The identity page's snippet
does it with the agent and curl, writing shell variables as `$$` so that Buildkite does not fill them in when the
pipeline is uploaded. None of these has been tried against a real Buildkite agent yet.

## Agents

AI agents and other automation use the same routes:

- **An agent running where it has a workload identity** (a CI job, a pod, a cloud function with Google or Azure
  workload identity): add a trust policy for that identity. Nothing is stored with the agent.
- **An agent without a platform identity** (a laptop, a hosted agent platform): give it an identity of its own, only the
  specs it needs, and a short-lived exchange token (the identity's **Exchange tokens** tab, or **Exchange tokens** while
  acting as it). It then has its own audit trail, and revoking its token cuts it off.

## Identities

An identity is where credentials live and who may read them is decided:

- **Credentials**: the values it holds, added and revoked by admins (any admin can manage any identity's credentials).
- **Trust policies**: the workloads that may act as it.
- **Exchange tokens**: the applications that may act as it.
- **Used by**: what reads each credential, with reads in the last 30 days.

The identity page says when something looks wrong: a trust policy names a spec the identity holds nothing for (a
workload gets a `404`), a credential nobody can read (no enabled policy and no active token covers it), or an enabled
policy on an identity that is deactivated (every read is refused). An identity can be renamed and deactivated, never
deleted, so the audit trail always has it. People are on **Users**; identities do not appear there.

## What is checked, on every call

The token's signature against the issuer's published keys (found through its discovery document, cached ten minutes and
refreshed when an unknown key appears, at most once every 30 seconds per issuer; RSA and EC signatures only), the
issuer, the audience, expiry and not-before (a minute of leeway), every required claim, the policy's maximum token age
if it has one, and that the identity is still active. Each read is audited as `CREDENTIAL_READ` against the policy
(application `workload: <name>`), and shows in the dependency map as a workload with its reads. Refusals answer `401`
(the token cannot be trusted, or its policy is disabled), `403` (no policy matches, the token is older than the policy
allows, the identity is deactivated, or the policy does not cover that spec, including a key that names no spec), `404`
(no active credential) or `409` (several policies match).
