# 03. Secret store: HashiCorp Vault

The same checks as [02-secret-store-openbao](../02-secret-store-openbao/README.md), against a real HashiCorp Vault,
which differs from OpenBao in one way Credroster handles: **namespaces** (Vault Enterprise and HCP Vault only).

## Setup

1. [00-environment](../00-environment/README.md) is running, and [09-provider-api-key](../09-provider-api-key/README.md)
   is set up (spec `Local API`).
2. Start a Vault (dev mode, port 8201, root token `root`):

   ```
   cd docs/testing/03-secret-store-vault
   docker compose up -d
   ```

3. Create the mount, policy, AppRole and token:

   ```
   cd terraform
   terraform init
   terraform apply
   terraform output settings
   terraform output -raw secret_id
   terraform output -raw token
   ```

## Steps

Open **Secrets → Secret store** and choose **HashiCorp Vault**.

1. **AppRole.** Address `http://localhost:8201`, KV mount `credroster-test`, path prefix `credroster`, **approle** with the
   role id, secret id and AppRole mount `approle-test` from Terraform. Save.
   **Expect:** saved.
2. **A value lands in Vault.** As alice add `good-vault-1` for Local API; then

   ```
   curl -s -H 'X-Vault-Token: root' 'http://localhost:8201/v1/credroster-test/metadata/credroster/credentials?list=true' | jq .data.keys
   ```

   **Expect:** one key. Revoke the credential; **Expect:** the list is empty.
3. **Token sign-in.** Switch to **token** with `terraform output -raw token`. Save.
   **Expect:** saved.
4. **Outside the policy.** KV mount `secret`.
   **Expect:** refused with status 403 from Vault; nothing saved.
5. **Namespace field.** The **Namespace** field is shown for Vault (not for OpenBao). Set it to `team-a` and save.
   **Expect:** on this dev server, saved: open-source Vault ignores the `X-Vault-Namespace` header, so this does **not**
   prove namespace support. Only Vault Enterprise or HCP Vault can: there, with a real namespace and the mount, policy
   and AppRole created inside it (point Terraform at it with the `VAULT_NAMESPACE` environment variable), **Expect:**
   saved, and values appear inside that namespace only; a namespace that does not exist is refused. Clear the field
   again before the next step.
6. **Bad input.** Namespace or mount `a/../b`.
   **Expect:** refused before any request is made ("may only contain letters, digits, dots, dashes, underscores and
   slashes between names").
7. **Vault sealed or down.** `docker compose stop`, then try to save.
   **Expect:** refused: Vault could not be reached. `docker compose start` brings it back (dev mode loses its data, so
   run `terraform apply` again after a restart).
8. **Back to the default store** (**Credroster's OpenBao**). **Expect:** saved.

## Cleanup

```
cd docs/testing/03-secret-store-vault/terraform && terraform destroy
cd .. && docker compose down
```
