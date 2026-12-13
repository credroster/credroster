# 05. Secret store: Azure Key Vault

Keeps credential values in an Azure Key Vault. Checks sign-in with a client secret, the secret names, deletion and
purging (and what happens when Credroster may not purge), and how sign-in as Credroster's own Azure identity is limited.

This is the backend with the least real-world testing: Credroster calls the Key Vault REST API directly, and so far it
has only been tried against a stand-in. Treat anything unexpected here as a finding.

## You need

- An Azure subscription where you may create a resource group, a Key Vault and an app registration, and the `az` CLI
  signed in (`az login`, then `az account show`).
- Cost: a Standard vault with a few operations costs cents.

## Setup

1. [00-environment](../00-environment/README.md) is running, and [09-provider-api-key](../09-provider-api-key/README.md)
   is set up (spec `Local API`).
2. Create the resource group, vault, app registration and access policy:

   ```
   cd docs/testing/05-secret-store-azure/terraform
   terraform init
   terraform apply -var subscription_id=$(az account show --query id -o tsv)
   terraform output settings
   terraform output -raw client_secret
   ```

   The app may get, set, delete and **purge** secrets (an access policy: the *Key Vault Secrets Officer* role cannot
   purge). Use `-var allow_purge=false` to leave purge out, for step 6.

## Steps

Open **Secrets → Secret store** and choose **Azure Key Vault**.

1. **Client secret.** Vault URL from `settings`, name prefix `credroster-`, sign in with **client-secret**, tenant id,
   client id and client secret from Terraform, authority host unchanged, purge deleted values **yes**. Save.
   **Expect:** saved (a test value was written, read and deleted).
2. **A value lands in the vault.** As alice add `good-az-1` for Local API.

   ```
   az keyvault secret list --vault-name <vault> --query '[].{name:name,tags:tags}' -o json
   az keyvault secret show --vault-name <vault> --name credroster-credentials-<credential id> --query value -o tsv
   ```

   **Expect:** a secret named `credroster-credentials-<id>` (slashes in the path become dashes), tagged
   `managed-by=credroster`; the value is `good-az-1`.
3. **Replace a value.** Add `good-az-2`.
   **Expect:** the new secret exists; the one for `good-az-1` is gone from the list.
4. **Revoke purges.** Revoke the credential, then:

   ```
   az keyvault secret list --vault-name <vault> -o table
   az keyvault secret list-deleted --vault-name <vault> -o table
   ```

   **Expect:** both empty. A revoked value is not left in the vault's soft-delete bin.
5. **Do not purge.** Set **Purge deleted values** to **no**, save, add `good-az-3`, revoke it.
   **Expect:** `list` is empty and `list-deleted` shows the secret (it stays recoverable for 7 days). Purge it by
   hand: `az keyvault secret purge --vault-name <vault> --name <name>`.
6. **Purge wanted but not allowed.** `terraform apply -var allow_purge=false -var subscription_id=...`, set **Purge
   deleted values** back to **yes**, add `good-az-4` and revoke it.
   **Expect:** the revoke succeeds in Credroster, the secret is soft-deleted and stays in `list-deleted`, and Credroster's
   log says it could not purge it (look for the warning in the console where Credroster runs). Apply again with
   `allow_purge=true` afterwards, and purge the leftover by hand.
7. **A wrong client secret.** Change one character of the client secret.
   **Expect:** refused: "signing in to Microsoft Entra ID failed: AADSTS7000215: Invalid client secret provided."
   (the text Entra returns for this). The secret is not echoed back.
8. **A wrong tenant or client id.** Use another tenant id or client id.
   **Expect:** refused with the Entra error text (for example AADSTS700016, application not found in the tenant).
9. **Not a Key Vault.** Vault URL `https://example.com`.
   **Expect:** refused with an error from that host (not a vault), nothing saved.
10. **Bad input.** Tenant id `a/../b`.
    **Expect:** refused: "the tenant id may only contain letters, digits, dots, dashes, underscores and colons".
11. **Own Azure identity, not on Azure.** Choose **managed-identity** (this machine is not an Azure VM).
    **Expect:** refused: "no managed identity endpoint where Credroster runs". Choose **workload-identity**.
    **Expect:** refused: `AZURE_FEDERATED_TOKEN_FILE ... is required` (not set up where Credroster runs).
12. **Own Azure identity turned off.** Start Credroster with `CREDROSTER_SECRET_STORES_AMBIENT_CREDENTIALS=false` and
    choose **managed-identity**.
    **Expect:** refused: "Signing in with Credroster's own Azure identity is turned off on this Credroster." Client secret
    sign-in still works.
13. **The store is locked while it holds values.** Add a credential, then change the vault URL.
    **Expect:** refused until the credential is revoked.
14. **Managed identity on Azure (optional).** On an Azure VM with a system-assigned identity that has the same
    access policy, run Credroster there (with `./docs/testing/00-environment/run-credroster.sh`), choose **managed-identity**,
    vault URL from `settings`. **Expect:** saved, and values go to the vault. (AKS workload identity works the same way,
    through `AZURE_FEDERATED_TOKEN_FILE`, `AZURE_TENANT_ID` and `AZURE_CLIENT_ID`; not automated here.)
15. **Back to the default store.** Revoke the remaining credentials, choose **Credroster's OpenBao**.
    **Expect:** saved.

## Cleanup

```
az keyvault secret list-deleted --vault-name <vault> -o table      # purge anything left
cd docs/testing/05-secret-store-azure/terraform && terraform destroy -var subscription_id=$(az account show --query id -o tsv)
```
