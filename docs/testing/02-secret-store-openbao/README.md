# 02. Secret store: OpenBao

Credroster keeps every credential value in a secret store. This scenario points an organization at an OpenBao of its
own, on a separate mount, with a policy that allows only what Credroster needs, and signs in two ways: token and
AppRole.

In this local setup the "own OpenBao" is the same server Credroster uses by default (`http://localhost:8200`), but a
different mount (`credroster-test`), so you can see values land there.

## Setup

1. [00-environment](../00-environment/README.md) is running, and [09-provider-api-key](../09-provider-api-key/README.md)
   is set up (spec `Local API`) so there is something to store.
2. Create the mount, policy, AppRole and token:

   ```
   cd docs/testing/02-secret-store-openbao/terraform
   terraform init
   terraform apply
   terraform output settings
   terraform output -raw secret_id     # the AppRole secret id
   terraform output -raw token         # the limited token
   ```

   Variables (`-var name=value` or `terraform.tfvars`): `address` (default `http://localhost:8200`), `admin_token`
   (default `root`), `mount` (default `credroster-test`), `prefix` (default `credroster`), `approle_mount` (default
   `approle-test`).

## Steps

Open **Secrets → Secret store** and choose **OpenBao**.

1. **Sign in with AppRole.** Address `http://localhost:8200`, KV mount `credroster-test`, path prefix `credroster`, sign
   in with **approle**, role id from `terraform output settings`, secret id from the output, AppRole mount
   `approle-test`. Save. **Expect:** saved. The secret id field is blank afterwards (it is never shown again).
2. **A value goes to this store.** As alice add `good-bao-1` for Local API.
   **Expect:** Active. Then look in OpenBao:

   ```
   curl -s -H 'X-Vault-Token: root' 'http://localhost:8200/v1/credroster-test/metadata/credroster/credentials?list=true' | jq .data.keys
   ```

   **Expect:** one key, the credential's id. Read it: the value is `good-bao-1`:

   ```
   curl -s -H 'X-Vault-Token: root' http://localhost:8200/v1/credroster-test/data/credroster/credentials/<id> | jq .data.data
   ```

3. **The store is locked while values are in it.** Try to change the mount or switch back to Credroster's own OpenBao.
   **Expect:** refused: values are stored here; revoke those credentials first. Saving with nothing changed works.
4. **Revoking deletes the value.** Revoke `good-bao-1`.
   **Expect:** the list in step 2 is empty (all versions are deleted, not only hidden).
5. **Sign in with a token.** Now change to **token**, paste `terraform output -raw token`. Save.
   **Expect:** saved.
6. **A token that may not write there.** Set KV mount to `secret` (the default mount; the policy does not cover it).
   **Expect:** refused: "Could not use that secret store: OpenBao write failed with status 403." Nothing is saved.
7. **A wrong secret id.** Switch back to approle with secret id `00000000-0000-0000-0000-000000000000`.
   **Expect:** refused: "OpenBao AppRole sign-in failed with status 400."
8. **Unreachable server.** Address `http://localhost:18299`.
   **Expect:** refused: the server could not be reached.
9. **Bad mount or prefix.** KV mount `a/../b`.
   **Expect:** refused: "the mount may only contain letters, digits, dots, dashes, underscores and slashes between
   names." Try the same for the path prefix and AppRole mount.
10. **Private addresses are refused in production settings.** Stop Credroster and start it with
    `CREDROSTER_PROVIDERS_ALLOW_PRIVATE_HOSTS=false ./docs/testing/00-environment/run-credroster.sh`. Save step 1's settings.
    **Expect:** refused: the address points at a private or local address. (Restart normally after.)
11. **Test connectivity.** With step 1's AppRole settings saved, open **Secrets → Secret store** and press
    **Test connectivity** on the summary.
    **Expect:** a green **Reachable** result (Credroster wrote, read back and deleted a test value). Then stop OpenBao
    (`docker compose -f docs/dev/docker-compose.deps.yaml stop openbao`) and press it again.
    **Expect:** a red **Not reachable** result naming the reason; nothing is saved. Start OpenBao again afterwards.
12. **Back to the default.** Choose **Credroster's OpenBao**, save.
    **Expect:** saved (no values are left in the test mount).

## Cleanup

```
cd docs/testing/02-secret-store-openbao/terraform && terraform destroy
```
