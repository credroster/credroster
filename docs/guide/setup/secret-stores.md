# Secret stores

Credroster never keeps secret values in its database; it writes them to a **secret store** and keeps only a reference
(`<store type>:<path>`). It uses secret stores at **two levels** — don't confuse them.

## Two kinds of secret store

| | The organization's store | Credroster's own (platform) store |
|---|---|---|
| **Holds** | The organization's **credential values**. | **Credroster's own secrets**: the value-fingerprint key and the credentials the organization hands over for *its* store — plus the credential values, when the organization uses "Credroster's platform store" (under `orgs/<id>/`). |
| **How many** | One, chosen on **Secrets → Secret store**. | **One per deployment.** |
| **Chosen by** | An organization admin, in **Secrets → Secret store**. | The **operator**, from environment variables, at startup. No UI, no wizard. |
| **Tied to an organization** | Yes. | **No** — it is organization-independent. |
| **Configured in** | The database (the choice and non-secret settings). | The environment only (see [below](#credrosters-own-platform-secret-store)). |

The platform store is the **root**: a per-org store's own secret parts (a Vault token, an AWS secret key) are themselves
kept in the platform store, not the database. So the platform store must be configured first, and it is the one place a
bootstrap secret lives. The rest of this page — the table, "How saving works", and the per-backend sections — describes
the **per-organization** stores; the platform store reuses the same backends and is covered in its
[own section](#credrosters-own-platform-secret-store).

## Per-organization secret stores

Each value is written to the organization's store, and the database keeps only the reference. An admin chooses the
store on **Secrets → Secret store**.

| Store | When to use it |
|---|---|
| **Credroster's platform store** (default) | Nothing to set up: values go to [Credroster's own platform store](#credrosters-own-platform-secret-store) — whatever backend the operator configured — under `orgs/<id>/`. |
| **HashiCorp Vault** | You run Vault (including Vault Enterprise and HCP Vault). See [below](#hashicorp-vault-and-openbao). |
| **OpenBao** | You run OpenBao. See [below](#hashicorp-vault-and-openbao). |
| **In memory** | Development only (when enabled); values are lost on restart. |
| **AWS Secrets Manager** | Your values in your AWS account. See [below](#aws-secrets-manager). |
| **Azure Key Vault** | Your values in your Azure subscription. See [below](#azure-key-vault). |
| **Google Secret Manager** | Your values in your Google Cloud project. See [below](#google-secret-manager). |

## Credroster's own (platform) secret store

Configured once at startup, from the environment. `CREDROSTER_SECRET_STORE_PLATFORM_TYPE` picks the backend; it reuses
the same backends as the per-organization stores, so every setting means exactly what its per-backend section below
says — only the input differs. A per-org store reads its settings from the Settings form; the platform store reads them
from `CREDROSTER_SECRET_STORE_<FIELD>` environment variables, where `<FIELD>` is the setting's name upper-snake-cased
(`secretAccessKey` → `CREDROSTER_SECRET_STORE_SECRET_ACCESS_KEY`). The IAM policies, roles and permissions in those
sections apply to the platform store's identity too.

There is **no built-in default**: a deployment must choose a type. With the type unset, Credroster uses the in-memory
store only when it is switched on (`CREDROSTER_SECRET_STORE_MEMORY_ENABLED=true`, development and tests), and otherwise
refuses to start. Local development configures the platform store with the same variables a deployment uses (see
`.env.example`). Ambient / workload identity is the recommended production path for the cloud backends — no secret in
the environment at all. In the tables below, ✓\* marks a field that is required only when its `AUTH` value applies, and
every `CREDROSTER_SECRET_STORE_*` variable is shown without that prefix.

### Where Credroster writes

Everything Credroster writes to its platform store is under `credroster/`, inside your own `PREFIX`. `PREFIX` is empty by
default; set it to your company's or team's name when the store also holds other secrets.

| What | Path (OpenBao or Vault, mount `secret`) | With `PREFIX=example-org` |
|---|---|---|
| The value-fingerprint key | `secret/credroster/value-fingerprint-key` | `secret/example-org/credroster/value-fingerprint-key` |
| An organization's settings secrets | `secret/credroster/orgs/<org>/config/...` | `secret/example-org/credroster/orgs/<org>/config/...` |
| Credential values, for an organization on Credroster's platform store | `secret/credroster/orgs/<org>/credentials/<id>` | `secret/example-org/credroster/orgs/<org>/credentials/<id>` |

AWS names use the same path (`example-org/credroster/orgs/...`). Azure Key Vault and Google Secret Manager names cannot
hold a slash, so each slash becomes a dash (`example-org-credroster-orgs-...`). A policy for Credroster's identity covers
`<prefix>/credroster/` and nothing else.

An organization's own store (below) is different: there, `Path prefix` is where Credroster writes, `credroster` by default.

### `bao` / `vault` — OpenBao / HashiCorp Vault (full settings)

`vault` is `bao` plus `NAMESPACE`. See [HashiCorp Vault and OpenBao](#hashicorp-vault-and-openbao).

| Variable | Req. | Default | Applies |
|---|---|---|---|
| `ADDRESS` | ✓ | — | always |
| `NAMESPACE` | | — | `vault` only (Vault Enterprise / HCP) |
| `MOUNT` | | `secret` | always |
| `PREFIX` | | empty | always; Credroster adds `credroster/` ([where Credroster writes](#where-credroster-writes)) |
| `AUTH` | | `token` | `token` or `approle` |
| `TOKEN` | ✓\* | — | `AUTH=token` (secret) |
| `ROLE_ID` | ✓\* | — | `AUTH=approle` |
| `SECRET_ID` | ✓\* | — | `AUTH=approle` (secret) |
| `APPROLE_MOUNT` | | `approle` | `AUTH=approle` |

### `aws` — AWS Secrets Manager

See [AWS Secrets Manager](#aws-secrets-manager).

| Variable | Req. | Default | Applies |
|---|---|---|---|
| `REGION` | ✓ | — | always |
| `PREFIX` | | empty | always; Credroster adds `credroster/` |
| `KMS_KEY_ID` | | — | optional customer managed key |
| `AUTH` | | `default` | `default` (credential chain) or `access-key` |
| `ACCESS_KEY_ID` | ✓\* | — | `AUTH=access-key` |
| `SECRET_ACCESS_KEY` | ✓\* | — | `AUTH=access-key` (secret) |
| `ROLE_ARN` | | — | optional role to assume |
| `ENDPOINT` | | — | optional VPC endpoint |

### `azure` — Azure Key Vault

See [Azure Key Vault](#azure-key-vault). For `workload-identity`, Azure also reads `AZURE_FEDERATED_TOKEN_FILE`,
`AZURE_TENANT_ID` and `AZURE_CLIENT_ID` (set by AKS) — standard Azure variables, not `CREDROSTER_SECRET_STORE_*`.

| Variable | Req. | Default | Applies |
|---|---|---|---|
| `VAULT_URL` | ✓ | — | always |
| `PREFIX` | | empty | always; Credroster adds `credroster-` |
| `AUTH` | | `client-secret` | `client-secret`, `workload-identity`, or `managed-identity` |
| `TENANT_ID` | ✓\* | — | `AUTH=client-secret` |
| `CLIENT_ID` | ✓\* | — | `AUTH=client-secret` |
| `CLIENT_SECRET` | ✓\* | — | `AUTH=client-secret` (secret) |
| `MANAGED_CLIENT_ID` | | — | `AUTH=managed-identity`, user-assigned only |
| `AUTHORITY_HOST` | | `https://login.microsoftonline.com` | sovereign clouds only |
| `PURGE` | | `yes` | `yes` or `no` |

### `gcp` — Google Secret Manager

See [Google Secret Manager](#google-secret-manager).

| Variable | Req. | Default | Applies |
|---|---|---|---|
| `PROJECT_ID` | ✓ | — | always |
| `PREFIX` | | empty | always; Credroster adds `credroster-` |
| `AUTH` | | `service-account-key` | `service-account-key` or `metadata` (workload identity) |
| `SERVICE_ACCOUNT_KEY` | ✓\* | — | `AUTH=service-account-key` (secret; the JSON contents) |
| `ENDPOINT` | | `https://secretmanager.googleapis.com` | regional endpoint only |

### `memory` — development and tests only

Requires `CREDROSTER_SECRET_STORE_MEMORY_ENABLED=true`; no other variables. Values are lost on restart — never in
production.

### Startup verification

Unless `CREDROSTER_SECRET_STORE_PLATFORM_VERIFY_ON_START=false`, Credroster writes, reads back and deletes a probe value
at startup and refuses to boot if the store cannot hold it, so a misconfiguration or unreachable store fails fast with a
clear message. This runs in development too, since dev configures the platform store from the environment like a
deployment; only the `test` environment skips it (tests use the in-memory store). **Switching backend does not move
existing secrets** — a new backend starts empty; migration is out of scope for now.

## How saving works

- **Each backend asks for its own settings** (a region, a vault URL, a project...) and secrets (keys, client secrets).
  Some only apply to one way of signing in, and are only asked for then.
- **Secrets are kept in Credroster's own (platform) secret store**, not in the database, and are never shown again.
  Leaving a secret field blank keeps the stored one.
- **Saving checks the store** by writing, reading back and deleting a test value. If it fails, nothing is saved and the
  reason is shown.
- **Signing in as Credroster itself is a deployment choice.** The AWS default credential chain, Azure
  `workload-identity` and `managed-identity`, and Google `metadata` use the identity Credroster runs as. They are on
  by default; set `credroster.secret-stores.ambient-credentials` to `false` to turn them off, so a store must use
  credentials of its own. With them on, Azure and
  Google send that identity's token only to their own hosts (`*.vault.azure.net` and the sovereign-cloud equivalents,
  `secretmanager.googleapis.com` and its regional endpoints).
- **Values are checked before they become part of a request.** Tenant, client and project ids, and the mount, prefix
  and namespace of a Vault or OpenBao store, may contain only letters, digits and a few separators. Credroster does not
  follow HTTP redirects on outbound calls.
- **The store is locked while credentials hold values in it.** Moving values between stores is not supported yet:
  revoke those credentials first.

## Restricting access to the store

Credroster controls who can read a value through Credroster. Anyone with access to the store itself can read the values
in it directly, and Credroster cannot see or stop that (see [who can read values](../concepts.md#who-can-read-values)).
Restrict and watch the store itself:

| What | How |
|---|---|
| Give Credroster only its own part of the store | Its token, role or service account should reach only the prefix it writes under, as each backend's section below shows (a Vault policy on `<mount>/<prefix>/*`, an IAM policy on `secret:credroster/*`, and so on). |
| Keep the people who can read the store few | Grant store access to as few operators as you can, and not to everyone who is a Credroster admin. |
| Log every read in the store | Vault and OpenBao: an audit device. AWS: CloudTrail, which records `GetSecretValue`. Azure: Key Vault diagnostic logs. Google: Data Access audit logs. Alert on reads by anyone other than Credroster's own identity. |
| Optionally, a key only Credroster may decrypt with | AWS: a customer managed KMS key whose key policy grants `kms:Decrypt` to Credroster's role only. Store operators without that key cannot read values, although whoever administers the key's policy still can. |
| Treat the platform store the same, or more strictly | It holds Credroster's own secrets (the fingerprint key and store secrets) and, when the organization uses it, its values. |

Whoever runs Credroster (its configuration, its store credentials, the identity it runs as) can read values through
Credroster's own access. Keep that group just as small.

## HashiCorp Vault and OpenBao

Both serve the same KV version 2 secrets engine, so they are set up the same way. Values are written under
`<mount>/<prefix>/credentials/<id>` (data and metadata paths).

| Setting | Meaning |
|---|---|
| Address | Where Credroster reaches the server, e.g. `https://vault.example.com:8200`. |
| Namespace | Vault Enterprise and HCP Vault only (e.g. `admin`); sent as `X-Vault-Namespace`. |
| KV mount | A KV version 2 secrets engine; default `secret`. |
| Path prefix | Where under the mount Credroster writes; default `credroster`. |
| Sign in with | `token`, or `approle` (recommended): Credroster signs in with the role id and secret id and reuses the token until shortly before its lease ends. |

A policy that allows exactly what Credroster needs, for mount `secret` and prefix `credroster`:

```hcl
path "secret/data/credroster/*" {
  capabilities = ["create", "read", "update", "delete"]
}
path "secret/metadata/credroster/*" {
  capabilities = ["read", "delete"]
}
```

For AppRole:

```
vault auth enable approle
vault policy write credroster credroster.hcl
vault write auth/approle/role/credroster token_policies=credroster token_ttl=1h
vault read auth/approle/role/credroster/role-id          # the role id
vault write -f auth/approle/role/credroster/secret-id    # the secret id
```

(`bao` instead of `vault` for OpenBao.) Deleting a value removes all of its versions.

## AWS Secrets Manager

One secret per value, named `<prefix>credentials/<id>` (prefix `credroster/` by default) and tagged
`managed-by=credroster`. Deleting a value deletes the secret at once, without a recovery window: a revoked credential's
value must be gone.

| Setting | Meaning |
|---|---|
| Region | e.g. `eu-west-1`. |
| Name prefix | Secret names start with it; default `credroster/`. |
| KMS key | Optional: a customer managed key (id, ARN or alias). Without it, the AWS managed key is used. |
| Credentials | `default`: the AWS credential chain where Credroster runs (an IAM role for EKS service accounts, an instance profile, environment variables). `access-key`: an IAM user's access key id and secret access key. |
| Role to assume | Optional: a role ARN to assume with those credentials, for example in another account. |
| Endpoint | Optional: a VPC endpoint. Leave empty for AWS. |

Prefer `default` credentials with a role, over an access key. The role needs (for prefix `credroster/`):

```json
{
  "Version": "2012-10-17",
  "Statement": [{
    "Effect": "Allow",
    "Action": [
      "secretsmanager:CreateSecret", "secretsmanager:PutSecretValue", "secretsmanager:GetSecretValue",
      "secretsmanager:DeleteSecret", "secretsmanager:TagResource"
    ],
    "Resource": "arn:aws:secretsmanager:<region>:<account>:secret:credroster/*"
  }]
}
```

With a customer managed KMS key, also allow `kms:Encrypt`, `kms:Decrypt` and `kms:GenerateDataKey` on that key.

## Azure Key Vault

One secret per value. Key Vault names allow only letters, digits and dashes, so the name is
`<prefix>credentials-<id>` (prefix `credroster-` by default), tagged `managed-by=credroster`.

| Setting | Meaning |
|---|---|
| Vault URL | e.g. `https://my-vault.vault.azure.net`. |
| Name prefix | Secret names start with it; default `credroster-`. |
| Sign in with | `client-secret`: an app registration's tenant id, client id and client secret. `workload-identity`: AKS workload identity where Credroster runs (`AZURE_FEDERATED_TOKEN_FILE`, `AZURE_TENANT_ID`, `AZURE_CLIENT_ID`, set by AKS). `managed-identity`: the managed identity of the VM Credroster runs on (optionally a user-assigned identity's client id). |
| Authority host | Microsoft Entra ID's sign-in host; change only for sovereign clouds. |
| Purge deleted values | `yes` (default): a deleted value is purged after Key Vault's soft-delete, so it is gone. `no`: it stays soft-deleted for the vault's retention period. |

Permissions, with Azure RBAC on the vault: **Key Vault Secrets Officer** (set, get, delete), plus purge when "Purge
deleted values" is `yes` (Key Vault Secrets Officer does not purge; grant a custom role with
`Microsoft.KeyVault/vaults/secrets/purge/action`, or use an access policy with the purge permission). Without purge,
deleted values stay soft-deleted and Credroster logs it.

Credroster calls the Key Vault REST API (api-version 7.4) directly. It has been tested against a stand-in that follows
the documented API, not yet against a real vault.

## Google Secret Manager

One secret per value, with automatic replication, labelled `managed-by=credroster`; the value is the latest version.
Secret ids allow letters, digits, dashes and underscores, so the id is `<prefix>credentials-<id>` (prefix `credroster-`
by default). Deleting a value deletes the secret and all its versions.

| Setting | Meaning |
|---|---|
| Project id | The project the secrets live in. |
| Secret id prefix | Secret ids start with it; default `credroster-`. |
| Sign in with | `service-account-key`: a service account's JSON key. `metadata`: the service account where Credroster runs (GKE workload identity, Compute Engine, Cloud Run). |
| API endpoint | Default `https://secretmanager.googleapis.com`; change only for a regional endpoint. |

Prefer `metadata` (workload identity) over a key. The service account needs **Secret Manager Admin**
(`roles/secretmanager.admin`) on the project, or a custom role with `secretmanager.secrets.create`,
`secretmanager.secrets.delete`, `secretmanager.versions.add` and `secretmanager.versions.access`.

Credroster calls the Secret Manager REST API (v1) directly. It has been tested against a stand-in that follows the
documented API, not yet against a real project.
