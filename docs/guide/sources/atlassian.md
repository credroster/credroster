# Atlassian

Source id: `atlassian`.

Credroster validates Atlassian Cloud **API tokens** for Jira or Confluence, with or without scopes. Atlassian does not
let a token report its scopes or expiry, so these credentials are always **attested**: Credroster checks that the
token works and which Atlassian account it belongs to, and the person adding it vouches that it matches the spec.

Atlassian API tokens are used with HTTP Basic auth together with the account's email, so the value is pasted as
`email:token` (for example `you@example.com:ATATT3x...`). Applications reading the credential get the same value,
ready for Basic auth.

Jira and Confluence Data Center are not supported.

## Configure the source

**Secrets → Sources → Atlassian → Configure**

| Field | Value |
|---|---|
| Base URL | Required. Your site, for example `https://example.atlassian.net` |
| Settings | `product=jira` (the default) or `product=confluence`: which product's API Credroster checks the token with |

## Define a spec

**Secrets → Specs → Add spec**, source **Atlassian**. Atlassian specs have no scopes. Put the scopes or the kind of
token you expect in the spec's instructions.

The guide links to `https://id.atlassian.com/manage-profile/security/api-tokens`.

## How to make validation succeed

1. A token **without scopes** is checked at the site: `GET /rest/api/3/myself` (Confluence:
   `/wiki/rest/api/user/current`) answers `200`.
2. A token **with scopes** only works through Atlassian's API gateway. When the site refuses the token, Credroster
   reads the site's cloud id from `/_edge/tenant_info` and asks
   `https://api.atlassian.com/ex/<product>/<cloud id>/...` instead. The token needs `read:jira-user` (Confluence:
   `read:confluence-user`) for that call.

A token refused at both is rejected. A scoped token that is refused only for a missing user scope (`403` at the
gateway) cannot be judged, so it stays **Pending** with that reason.

The source account is the Atlassian `accountId`; the email is shown.

Not checked: the token's scopes and its expiry (Atlassian tokens expire after at most a year, but the API does not say
when).

## Revocation

Credroster does not revoke Atlassian tokens: a token cannot revoke itself. Revoking a credential in Credroster stops it
being served and deletes its value; revoke the token at `id.atlassian.com` yourself.

## Troubleshooting

| Shown on the credential | Cause and fix |
|---|---|
| `the source rejected the credential` | Atlassian refused the token at the site and the gateway, or the value is not `email:token`. |
| Stays **Pending**, `not checked yet: Atlassian would not say whose the token is (403)...` | A scoped token without `read:jira-user` (or `read:confluence-user`). Add the scope. |
| Stays **Pending**, `not checked yet: the site refused the token and its cloud id could not be read` | The base URL is not an Atlassian Cloud site. |

Unit-tested against Atlassian's documented requests; not yet tried against a real Atlassian site.
