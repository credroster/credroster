# Buildkite

Source id: `buildkite`.

Credroster validates Buildkite **API access tokens**. Any token can describe itself at `GET /v2/access-token`, which
reports its scopes, expiry and owner, so tokens are **verified** against the spec. Credroster revokes the token at
Buildkite when the credential is revoked or replaced.

Agent tokens and cluster tokens are not API access tokens; use an [API key source](api-key.md) or leave them out.

## Configure the source

**Secrets → Sources → Buildkite → Configure**

| Field | Value |
|---|---|
| Base URL | Leave empty (`https://api.buildkite.com`) |
| Settings | None |

## Define a spec

**Secrets → Specs → Add spec**, source **Buildkite**.

- **Scopes**: pick from Buildkite's token scopes, for example `read_builds` and `read_pipelines`; `graphql` for
  GraphQL access. Buildkite's scopes are flat: `write_builds` does not include `read_builds`.

The guide links to `https://buildkite.com/user/api-access-tokens/new`. Buildkite does not prefill scopes from a link, so
the person picks them from the list in the guide.

## How to make validation succeed

1. **It works**: `GET /v2/access-token` answers `200`. A wrong or revoked token gets `401` and is rejected.
2. **Its scopes are exactly the spec's**, no more and no fewer.

The source account is the owner's email address; the name is shown too. Expiry comes from `expires_at`; tokens with no
expiry (such as public key tokens) have none.

Not checked: which organization the token may use and its allowed IP addresses. Buildkite does not report them.

## Revocation

Revoking or replacing a credential calls `DELETE /v2/access-token`, and Buildkite confirms it (`204`).

## Troubleshooting

| Shown on the credential | Cause and fix |
|---|---|
| `the source rejected the credential` | Buildkite refused the token (`401`). Create a new one. |
| `granted scopes [...] differ from the spec [...]` | The token has different scopes. Create one with exactly the spec's. |
| Stays **Pending**, `not checked yet: Buildkite answered ...` | Buildkite gave an unexpected answer; it is retried. |

Unit-tested against Buildkite's documented answers; not yet tried against a real Buildkite account.
