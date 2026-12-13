# GitLab

Source id: `gitlab`. Supports GitLab.com and self-managed GitLab.

Credroster validates GitLab **personal, project and group access tokens**. GitLab reports a token's own scopes, expiry
and state, so Credroster checks the scopes exactly, records the expiry, and can revoke the token at GitLab.

## Configure the source

**Secrets → Sources → GitLab → Configure**

| Field | Value |
|---|---|
| Base URL | Leave empty for GitLab.com. For self-managed GitLab: `https://<your-host>/api/v4` |
| Settings | None |

Credroster checks tokens against `<base URL>/personal_access_tokens/self` and links people to
`https://<your-host>/-/user_settings/personal_access_tokens`. The host must be reachable from Credroster over `https` on
a public address (see [which addresses sources may call](README.md#which-addresses-sources-may-call)).

## Define a spec

**Secrets → Specs → Add spec**, source **GitLab**.

- **Scopes**: pick the token scopes the credential must have, for example `read_api` or `read_registry`. GitLab
  reports exactly the scopes that were selected, so the token must have these and no others.
- **Accept credentials the source cannot verify**: leave off; GitLab tokens can always be verified.
- **Revoke replaced values at GitLab**: on by default (see [revocation](#revocation)).

People adding a credential get a link to GitLab's new-token page with the name and scopes already filled in. GitLab
only prefills the form when at least one scope is given; for a spec without scopes the link opens the plain page.

## How to make validation succeed

1. **Its scopes are exactly the spec's scopes**: not fewer, not more.
2. **It works**: GitLab answers `200` for `GET /personal_access_tokens/self` and reports it active and not revoked. A
   revoked, expired or mistyped token gets `401`.
3. **It belongs to the same GitLab user** as the person's credentials for other GitLab specs. Credroster records the
   GitLab user id (shown as `user 1234`); the username would need the `read_user` scope, which a spec may not grant.

GitLab gives the expiry as a date; Credroster treats the token as expiring at midnight UTC at the start of that date.

## Revocation

- **Revoking a credential in Credroster** also revokes it at GitLab (`DELETE /personal_access_tokens/self`). The
  credential shows "Also revoked at the source" when GitLab confirms.
- **Replacing a value**: when a new value passes its check, the old token is revoked at GitLab too, unless the spec's
  **Revoke replaced values at GitLab** is switched off.

## Troubleshooting

| Shown on the credential | Cause and fix |
|---|---|
| `the source rejected the credential` | GitLab answered 401: the token is wrong, revoked or expired. Create a new one. |
| `granted scopes [...] differ from the spec [...]` | The token has different scopes. Create one with exactly the spec's scopes. |
| `this credential belongs to a different gitlab account than your existing credentials` | Use a token of the same GitLab user as your other GitLab credentials. |
| Stays **Pending**, `not checked yet: GitLab answered ...` | Credroster could not get an answer from GitLab. Check the base URL for self-managed GitLab. |
| `Revoking it at the source failed: revoke it there yourself.` | GitLab refused the revocation; revoke the token in GitLab's access token settings. |
