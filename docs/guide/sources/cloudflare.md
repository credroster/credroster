# Cloudflare

Source id: `cloudflare`.

Credroster validates Cloudflare **API tokens**, user-owned or account-owned. The global API key is not supported. Any
token can tell Cloudflare it works and when it expires, so Credroster always checks that. A token's permissions can only
be read by a token that has **API Tokens Read** (or **Account API Tokens Read** for an account-owned token). With it, the
token is verified against the spec; without it, the credential is attested.

The [Cloudflare API key preset](api-key.md#presets) (`apikey:cloudflare`) still exists. It only checks that the token
works. Use this source for new specs.

## Configure the source

**Secrets → Sources → Cloudflare → Configure**

| Field | Value |
|---|---|
| Base URL | Leave empty (`https://api.cloudflare.com/client/v4`) |
| Settings | `accountId=<32-character account id>` for account-owned tokens. Leave empty for user tokens |

With an `accountId`, Credroster checks a token as account-owned first (`/accounts/<id>/tokens/verify`) and then as a
user token (`/user/tokens/verify`), and links people to the account's API tokens page. Without it, only user tokens are
checked and people are linked to `https://dash.cloudflare.com/profile/api-tokens`.

## Define a spec

**Secrets → Specs → Add spec**, source **Cloudflare**.

- **Scopes**: Cloudflare permission group names, for example `DNS Write` or `Zone Read`. The scope field suggests
  Cloudflare's permission groups, grouped as **User**, **Account** and **Zone** as on Cloudflare's token page; pick
  them or type a name and press Enter.
- Use the names Cloudflare's API reports, which are the suggested ones. The dashboard shows **Edit** where the API
  says **Write**: a permission the dashboard calls `DNS Edit` is `DNS Write` in the spec.
- The suggestions come from Cloudflare's
  [permissions reference](https://developers.cloudflare.com/fundamentals/api/reference/permissions/) (December 2026).
  Cloudflare adds permission groups, so a name that is not suggested is still accepted, but not checked: a typo means
  no token will ever match.
- Permission groups whose names contain a comma (`Access: Organizations, Identity Providers, and Groups ...`) cannot
  be in a spec, since a spec stores its scopes separated by commas. A token that needs one can only be attested: turn
  on **Accept credentials the source cannot verify** and create the token without API Tokens Read, so Cloudflare
  does not report its permissions.
- To verify tokens, include `API Tokens Read` (user tokens) or `Account API Tokens Read` (account-owned tokens) in the
  scopes. Credroster refuses a spec that has neither, unless **Accept credentials the source cannot verify** is on.
  API Tokens Read lets the token read the details (not the values) of its owner's other tokens; decide whether that is
  acceptable for your use.
- **Accept credentials the source cannot verify**: on, if tokens should not need API Tokens Read. Such credentials
  are attested: Credroster checks only that they work and when they expire.

## How to make validation succeed

1. **It works**: Cloudflare answers `200` at `tokens/verify` with status `active`. A wrong token gets `400`, `401` or
   `403`; a disabled or expired one is reported as such. Either way it is rejected.
2. **Its permissions are exactly the spec's scopes** (when the token can read itself): the permission groups of its
   **allow** policies, no more and no fewer. Deny policies are ignored, since they only take permissions away.

Not checked: which zones or accounts a policy covers, client IP filters, and the token's start date (`not_before`).
Cloudflare does not say which account or user a token belongs to without further permissions, so the
[one account per source](README.md#how-validation-works) rule does not apply to Cloudflare.

## Revocation

Credroster does not revoke Cloudflare tokens: a token can only delete itself with API Tokens Write, which a spec should
not grant. Revoking a credential in Credroster stops it being served and deletes its value; delete the token in
Cloudflare yourself.

## Troubleshooting

| Shown on the credential | Cause and fix |
|---|---|
| `the source rejected the credential` | Cloudflare refused the token, or reports it disabled or expired. Create a new one. |
| `granted scopes [...] differ from the spec [...]` | The token has different permission groups. Create one with exactly the spec's. |
| Rejected as unverifiable | The token lacks API Tokens Read and the spec does not accept attested credentials. Add the permission to the token. |
| Stays **Pending**, `not checked yet: ...accountId...` | The `accountId` setting is not a 32-character account id. Fix it on Secrets → Sources. |
| Stays **Pending**, `not checked yet: Cloudflare answered ...` | Cloudflare gave an unexpected answer; it is retried. |
