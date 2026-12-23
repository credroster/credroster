# OpenBao and HashiCorp Vault

Source ids: `openbao` and `vault`. They work the same way; pick the one you run.

Credroster validates OpenBao and Vault **tokens**. A token can look itself up, which reports its policies, its expiry
and the entity it belongs to, so the token is **verified** against the spec: its policies must be exactly the spec's.
Credroster revokes the token at the server when the credential is revoked or replaced.

These sources are for tokens people and workloads use. They are separate from using OpenBao or Vault as Credroster's
[secret store](../setup/secret-stores.md).

## Configure the source

**Secrets → Sources → OpenBao** (or **HashiCorp Vault**) **→ Configure**

| Field | Value |
|---|---|
| Base URL | Required. The server address, for example `https://vault.example.com`. A trailing `/v1` is fine |
| Settings | `namespace=<path>` to send the `X-Vault-Namespace` header (Vault Enterprise, or an OpenBao with namespaces). Leave empty otherwise |

The address must be one Credroster may call (see
[which addresses sources may call](README.md#which-addresses-sources-may-call)): a server on a private network needs
its host name in `CREDROSTER_ALLOWED_PRIVATE_HOSTS`.

## Define a spec

**Secrets → Specs → Add spec**, source **OpenBao** or **HashiCorp Vault**.

- **Scopes**: the token's policy names, in lower case, for example `default` and `deploy`. Press Enter after each. A
  spec needs at least one.
- Most tokens carry the `default` policy. Include it in the scopes unless tokens are created with
  `-no-default-policy`.
- The guide shows a command such as `bao token create -policy=deploy`, with `-no-default-policy` when the spec has no
  `default`, and `-namespace=...` when the source has a namespace.

## How to make validation succeed

1. **It works**: `GET /v1/auth/token/lookup-self` answers `200`.
2. **Its policies are exactly the spec's scopes**: the token's own `policies` together with the `identity_policies`
   its entity and groups add, no more and no fewer.

The `default` policy allows `lookup-self` and `revoke-self`. A token without it needs another policy that allows `read`
on `auth/token/lookup-self` and `update` on `auth/token/revoke-self`. OpenBao and Vault answer `403` both to a wrong,
expired or revoked token and to a valid token that may not look itself up, and Credroster cannot tell these apart: it
treats a `403` as refused.

The source account is the token's entity (`entity <id>`), or its display name for a token with no entity, such as a
root token. Expiry comes from `expire_time`; a token that does not expire has none.

Not checked: the token's type (service or batch), its use count, whether it is renewable, its CIDR bindings and its
metadata.

## Revocation

Revoking or replacing a credential calls `POST /v1/auth/token/revoke-self`, which also revokes the token's children.
Batch tokens cannot be revoked; for them the credential shows that revoking at the source failed.

## Troubleshooting

| Shown on the credential | Cause and fix |
|---|---|
| `the source rejected the credential` | The server answered `403`: the token is wrong, expired or revoked, or none of its policies allow `lookup-self`. |
| `granted scopes [...] differ from the spec [...]` | The token has different policies, often `default` or an identity policy. Create one with exactly the spec's, or change the spec. |
| Stays **Pending**, `not checked yet: ... address is not configured` | Set the base URL on Secrets → Sources. |
| Stays **Pending**, `not checked yet: ... could not be reached` | Credroster cannot reach the server, or the address is not allowed. |

Unit-tested against the documented `lookup-self` answer; not yet tried against a real OpenBao or Vault.
