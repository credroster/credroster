# Gitea

Source id: `gitea`. Supports any Gitea instance. With no base URL it checks against gitea.com. (Forgejo shares Gitea's
API but has its own source — see [forgejo.md](forgejo.md).)

Credroster can tell that a Gitea **access token works and which account it belongs to**, and nothing more. Reading a
token's scopes means listing the owner's tokens, which Gitea allows only with the owner's password (basic auth), never
with a token — so Credroster cannot do it, and Gitea credentials are always **attested**. (Forgejo relaxed that, so the
[Forgejo source](forgejo.md) can verify scopes; Gitea has not.) Gitea reports no token expiry either, and a token
cannot revoke itself (deleting one needs the owner's password), so revoking at Gitea is left to you.

## Configure the source

**Secrets → Sources → Gitea → Configure**

| Field | Value |
|---|---|
| Base URL | Your instance, for example `https://gitea.example.com`. Empty means gitea.com. `/api/v1` is added if you leave it off, so `https://gitea.example.com/api/v1` works too, and an instance under a path (`https://example.com/gitea`) too |
| Settings | None |

The host must be reachable from Credroster over `https` on a public address (see
[which addresses sources may call](README.md#which-addresses-sources-may-call)).

## Define a spec

**Secrets → Specs → Add spec**, source **Gitea**.

- There are no **Scopes** and no **Accept credentials the source cannot verify** switch: Gitea cannot report either,
  so the spec always accepts attested credentials.
- **Instructions for engineers** are the whole guide, so say which scopes to tick (for example "read:repository and
  read:package, nothing else") and for which account. Credroster cannot check they did.

People adding a credential get a link to the **Applications** page of your Gitea (`/user/settings/applications`).

## How validation works

Credroster calls `GET /api/v1/user` with the token.

| Gitea answers | Result |
|---|---|
| `200` with the user | **Active**, attested. The account is matched on `user <id>` (the numeric id, so renaming the user is not a different account) and shown with the login, as `alice (user 7)` |
| `403` "token does not have at least one of required scope(s): [read:user]" | **Active**, attested, **account unknown**. The token is valid but lacks the `read:user` scope, so Credroster cannot see whose it is |
| `401` | The token is wrong, deleted or its owner is gone: **Rejected** on first check, **Revoked** later |
| Anything else (a 403 for another reason, a 5xx, a login page), or no answer | Unknown: Credroster retries and the credential stays as it is |

So **to have the account tracked, the token needs the `read:user` scope** (or `all`). Without it the credential still
works, but the rule that all of a person's Gitea credentials come from one account cannot be applied to it.

Active credentials are checked again every 6 hours; a token deleted in Gitea becomes **Revoked** then.

## Revocation

Gitea tokens are deleted with the owner's password (`DELETE /api/v1/users/<user>/tokens/<name>`, basic auth only), which
Credroster never has. So:

- **Revoking in Credroster** deletes Credroster's copy and stops it being served, but the token **still works at Gitea**.
  The credential says it could not be revoked at the source.
- **Offboarding** lists Gitea credentials under **Revoke these at the source**, with the account when it is known.
  Delete the tokens in Gitea (the user's *Settings → Applications*, or an admin via *Site administration → User
  accounts*).
- A value replaced by a newer one is deleted from Credroster but not revoked at Gitea.

## Troubleshooting

| Shown on the credential | Cause and fix |
|---|---|
| `the source rejected the credential` | Gitea answered 401: the token is wrong, deleted or expired. Create a new one |
| Stays **Pending**, `not checked yet: Gitea could not be reached` | The base URL is wrong or not reachable from Credroster |
| Stays **Pending**, `not checked yet: Gitea answered 403` | Something in front of Gitea (an IP allow list, a login wall) is refusing Credroster |
| `this credential belongs to a different gitea account than your existing credentials` | Use a token of the same Gitea user as your other Gitea credentials |
