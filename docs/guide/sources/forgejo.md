# Forgejo

Source id: `forgejo`. Supports any Forgejo instance. With no base URL it checks against codeberg.org, the flagship
public Forgejo instance. Forgejo shares [Gitea](gitea.md)'s API, and Credroster checks it largely the same way — with one
difference: Forgejo can **verify a token's scopes**, which Gitea cannot.

Credroster can tell that a Forgejo **access token works and which account it belongs to**. On a recent Forgejo it can
also read **which scopes the token has** and check them against the spec (see [Scopes](#scopes-and-verification) below);
on an older Forgejo that cannot, the credential is **attested** instead. Forgejo reports no token expiry, and a token
cannot revoke itself (deleting one needs the owner's password), so revoking at Forgejo is left to you.

## Configure the source

**Secrets → Sources → Forgejo → Configure**

| Field | Value |
|---|---|
| Base URL | Your instance, for example `https://forgejo.example.com`. Empty means codeberg.org. `/api/v1` is added if you leave it off, so `https://forgejo.example.com/api/v1` works too, and an instance under a path (`https://example.com/forgejo`) too |
| Settings | None |

The host must be reachable from Credroster over `https` on a public address (see
[which addresses sources may call](README.md#which-addresses-sources-may-call)).

## Define a spec

**Secrets → Specs → Add spec**, source **Forgejo**.

- Pick the **Scopes** the token must have (`read:`/`write:` per category, `all`, `public-only`). `write:X` includes
  `read:X`, so the picker offers `read:X` under `write:X`; Forgejo stores scopes collapsed, so declare them the way it
  reports them (for example `write:repository`, not `write:repository` and `read:repository`). The form tells you the
  canonical form if you pick a redundant combination.
- **Include `read:user`** (or `write:user`, or `all`) unless the spec accepts attested credentials. Credroster checks a
  token by asking Forgejo whose it is and then listing that user's tokens, and both need `read:user`. A verified spec
  without it is refused when you save it, because no token could pass. A token that lacks it is rejected with that
  reason.
- **Accept credentials the source cannot verify (recorded as attested)** governs what happens when scopes cannot be
  read — an older Forgejo, or a token without the scope needed to list its own tokens. On: the credential is attested.
  Off: it is rejected (or degraded) with a note that the scopes could not be checked.
- **Instructions for engineers** can still name the scopes and the account to use.

People adding a credential get a link to the **Applications** page of your Forgejo (`/user/settings/applications`).

## How validation works

Credroster calls `GET /api/v1/user` with the token.

| Forgejo answers | Result |
|---|---|
| `200` with the user | **Active**. The account is matched on `user <id>` (the numeric id, so renaming the user is not a different account) and shown with the login, as `alice (user 7)`, and Credroster then reads the token's scopes (see below) |
| `403` "token does not have at least one of required scope(s): [read:user]" | **Active**, attested, **account unknown**. The token is valid but lacks the `read:user` scope, so Credroster cannot see whose it is or read its scopes |
| `401` | The token is wrong, deleted or its owner is gone: **Rejected** on first check, **Revoked** later |
| Anything else (a 403 for another reason, a 5xx, a login page), or no answer | Unknown: Credroster retries and the credential stays as it is |

So **to have the account tracked, the token needs the `read:user` scope** (or `all`). Without it the credential still
works, but the rule that all of a person's Forgejo credentials come from one account cannot be applied to it.

Active credentials are checked again every 6 hours; a token deleted in Forgejo becomes **Revoked** then.

## Scopes and verification

After the account is read, Credroster lists the owner's tokens (`GET /api/v1/users/<login>/tokens`) with the token
itself and finds the entry whose last eight characters match, to read that token's scopes.

| What Credroster finds | Result |
|---|---|
| The token's scopes, and they **match the spec** | **Active**, **verified** |
| The token's scopes, and they **differ** from the spec (more or fewer) | **Rejected** on first check, **Degraded** later, naming the granted scopes and the spec's |
| Scopes **cannot be read** — the listing is refused (older Forgejo wants the owner's password), the token lacks the scope to list, or no single entry matches | **Verified not possible**: attested if the spec allows unverified credentials, otherwise rejected/degraded |

This is why the setting exists: a Forgejo new enough to let a token list its own tokens gets real scope verification,
while an older one degrades to attested (the same as Gitea) when you allow it. Scopes are compared in the collapsed form
Forgejo stores, so `write:repository` on the spec matches a token granted `write:repository` (which also implies
`read:repository`).

## Revocation

Forgejo tokens are deleted with the owner's password (`DELETE /api/v1/users/<user>/tokens/<name>`, basic auth only),
which Credroster never has. So:

- **Revoking in Credroster** deletes Credroster's copy and stops it being served, but the token **still works at Forgejo**.
  The credential says it could not be revoked at the source.
- **Offboarding** lists Forgejo credentials under **Revoke these at the source**, with the account when it is known.
  Delete the tokens in Forgejo (the user's *Settings → Applications*, or an admin via *Site administration → User
  accounts*).
- A value replaced by a newer one is deleted from Credroster but not revoked at Forgejo.

## Workload identity

Forgejo Actions can also be a workload-identity **issuer**: a workflow proves itself with Forgejo's OIDC token instead
of holding a credential. That is set up on **People and workloads → Identities**, choosing the **Forgejo Actions**
preset, and is separate from this source (which is about access tokens Credroster stores). See [workload
identity](../tasks/workload-identity.md).

## Troubleshooting

| Shown on the credential | Cause and fix |
|---|---|
| `the source rejected the credential` | Forgejo answered 401: the token is wrong, deleted or expired. Create a new one |
| Stays **Pending**, `not checked yet: Forgejo could not be reached` | The base URL is wrong or not reachable from Credroster |
| Stays **Pending**, `not checked yet: Forgejo answered 403` | Something in front of Forgejo (an IP allow list, a login wall) is refusing Credroster |
| `this credential belongs to a different forgejo account than your existing credentials` | Use a token of the same Forgejo user as your other Forgejo credentials |
