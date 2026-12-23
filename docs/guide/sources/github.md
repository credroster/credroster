# GitHub

Source id: `github`. Supports GitHub.com and GitHub Enterprise Server.

Credroster validates **classic personal access tokens**. GitHub reports a classic token's scopes, so Credroster can
check them exactly, read the token's expiry, and record which GitHub account it belongs to.

## Configure the source

**Secrets → Sources → GitHub → Configure**

| Field | Value |
|---|---|
| Base URL | Leave empty for GitHub.com. For GitHub Enterprise Server: `https://<your-host>/api/v3` |
| Settings | None |

For GitHub Enterprise, Credroster links people to `https://<your-host>/settings/tokens/new` and checks tokens against
`https://<your-host>/api/v3/user`. The host must be reachable from Credroster over `https` on a public address (see
[which addresses sources may call](README.md#which-addresses-sources-may-call)).

## Define a spec

**Secrets → Specs → Add spec**, source **GitHub**.

- **Scopes**: pick the classic token scopes the credential must have, for example `read:packages` or `repo:status`.
  The list is GitHub's own scopes, grouped the way GitHub nests them: a broader scope (such as `repo`) includes the
  ones listed under it. Choosing one drops the other, because GitHub reports only the broader one and a spec naming
  both could never match.
- **Accept credentials the source cannot verify**: leave **off** for classic tokens. Turn it on only if you want to
  accept fine-grained tokens (see below).

People adding a credential get a link to GitHub's new-token page with the description and scopes already filled in.

## How to make validation succeed

A token is accepted when all of these hold:

1. **It is a classic personal access token**, created at *Settings → Developer settings → Personal access tokens →
   Tokens (classic)*. The link in Credroster's guide opens that page.
2. **Its scopes are exactly the spec's scopes**: not fewer and not more. Ticking an extra box makes the token
   *Rejected*, because Credroster enforces least privilege.
3. **It works**: GitHub answers `200` for `GET /user` with it. A revoked, expired or mistyped token gets `401`.
4. **It belongs to the same GitHub account** as the person's other GitHub credentials in Credroster.

### Scopes must match what GitHub reports

GitHub reports a token's scopes as ticked, and a parent scope is reported on its own: a token with **repo** ticked
reports `repo`, not `repo, repo:status, public_repo, ...`. So write the spec the way you want the token created:

- Spec `repo:status` → tick only **repo:status**. A token with **repo** ticked is rejected (it has more access).
- Spec `repo` → tick **repo**.
- Spec with no scopes → a token with nothing ticked (it can read public data only).

The reason a credential was rejected is shown on it, for example
`granted scopes [repo] differ from the spec [repo:status]`.

### Organizations with SAML SSO

If the token must access an organization that enforces SAML single sign-on, the person also has to authorize the
token for that organization on GitHub (*Configure SSO* next to the token). Credroster's check uses `/user`, which works
without that authorization, so the credential can be Active in Credroster and still be refused by the organization.

## Fine-grained tokens

Fine-grained personal access tokens use permissions instead of scopes, and GitHub does not report them. Credroster can
confirm such a token works but not what it may do, so it is **unverifiable**:

- With **Accept credentials the source cannot verify** off (the default), it is rejected.
- With it on, it becomes Active and **attested**.

## Revocation

- **Revoking a credential in Credroster** also asks GitHub to revoke it, through GitHub's credential revocation API.
  GitHub accepts the request without saying whether the token existed, so the credential shows "Revocation requested
  at the source"; the next check confirms GitHub refuses it.
- **Replacing a value**: when a new value passes its check, the old token is revoked at GitHub too, unless the spec's
  **Revoke replaced values at GitHub** is switched off.
- For GitHub Enterprise Server, the same API is called on your instance's base URL.

## Expiry and later checks

GitHub reports when a token expires; Credroster shows it. Every 6 hours Credroster checks the token again. If GitHub
starts refusing it, the credential becomes **Expired** (when its expiry has passed) or **Revoked** (otherwise). If its
scopes change, or the spec's scopes change, it becomes **Degraded**. GitHub lets you edit a classic token's scopes: fix
them there, then press **Check again** on the value, and it becomes **Active** again without a new token.

## Troubleshooting

| Shown on the credential | Cause and fix |
|---|---|
| `the source rejected the credential` | GitHub answered 401: the token is wrong, revoked or expired. Create a new one. |
| `granted scopes [...] differ from the spec [...]` | The token has different scopes. Create one with exactly the spec's scopes. For a Degraded value, you can instead edit the token's scopes at GitHub and press **Check again**. |
| `the source cannot verify this credential's scopes and the spec does not allow that` | A fine-grained token was used. Use a classic token, or allow unverified credentials on the spec. |
| `this credential belongs to a different github account than your existing credentials` | Use a token from the same GitHub account as your other GitHub credentials. |
| Stays **Pending**, `not checked yet: ...` | Credroster could not get an answer from GitHub; the text after the colon is GitHub's own message. `GitHub answered 403: API rate limit exceeded` means waiting; a 403 about an IP allow list means Credroster's address must be allowed; no answer at all means a network, proxy, or GitHub Enterprise address problem. It is tried again every 15 minutes. |
