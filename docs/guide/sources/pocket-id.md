# Pocket ID

Source id: `pocket-id`.

Credroster validates **API keys** of a [Pocket ID](https://pocket-id.org) server, version 3.0 or later (the version that
added scoped keys). It always checks that a key works and whose account it is on. Pocket ID has no way for a key to
describe itself, so a key's permissions and expiry can only be read when:

- the key has the `account:api-keys` permission, which lets it list its account's API keys, and
- it is the **only** API key on its account, so the list says which key it is.

Then the key is **verified** against the spec. Otherwise the credential is attested. Use an account just for the key,
such as a service account, if you want keys verified.

## Configure the source

**Secrets → Sources → Pocket ID → Configure**

| Field | Value |
|---|---|
| Base URL | Required. Your Pocket ID address, for example `https://id.example.com` |
| Settings | None |

API keys must be turned on in Pocket ID (**Administration → Configuration → Features → API keys**) before people can
create them.

## Define a spec

**Secrets → Specs → Add spec**, source **Pocket ID**.

- **Scopes**: pick the key's permissions, for example `users:read` and `groups:read`. Pocket ID's permissions are flat:
  `users:write` does not include `users:read`.
- To verify keys, include `account:api-keys`. Credroster refuses a spec without it, unless **Accept credentials the
  source cannot verify** is on. `account:api-keys` also lets the key delete its account's API keys; decide whether
  that is acceptable.
- Include `account:read` so Credroster can tell whose key it is. Without it the key still counts as working, but its
  account is unknown and the [one account per source](README.md#how-validation-works) rule cannot apply.

People create keys in Pocket ID under **My account → Developers → API keys**.

## How to make validation succeed

1. **It works**: `GET /api/users/me` answers `200`, or `403` naming a missing permission (the key works but may not
   read its account). `401`, or another `403` (for example a disabled account), means the key is refused.
2. **Its permissions are exactly the spec's scopes**, when they can be read (see above): the permissions stored on the
   key. What a key can actually do is also limited by its owner's role (only admins use admin permissions), so a key
   may be able to do less than it reports, never more.

The source account is the Pocket ID user id; the username is shown.

Not checked: the server's version, and a key's previous value during rotation (Pocket ID keeps the old value working
for the grace period; both count as the same key).

## Revocation

Credroster does not revoke Pocket ID keys: deleting one needs its id, which a key cannot reliably learn. Revoking a
credential in Credroster stops it being served and deletes its value; delete the key in Pocket ID yourself.

## Troubleshooting

| Shown on the credential | Cause and fix |
|---|---|
| `the source rejected the credential` | Pocket ID refused the key: it is wrong, expired or revoked, or its account is disabled. |
| `granted scopes [...] differ from the spec [...]` | The key has different permissions. Create one with exactly the spec's. |
| Rejected as unverifiable | The key cannot list its account's keys (no `account:api-keys`), or the account has more than one key. |
| Stays **Pending**, `not checked yet: ... address is not configured` | Set the base URL on Secrets → Sources. |

Unit-tested against Pocket ID's documented API and source code; not yet tried against a real Pocket ID server.
