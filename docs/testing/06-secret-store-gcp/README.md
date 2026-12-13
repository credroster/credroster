# 06. Secret store: Google Secret Manager

Keeps credential values in a Google Cloud project. Checks sign-in with a service account key, the secret ids, deletion,
the minimum permissions, and how sign-in as Credroster's own service account (the metadata server) is limited.

Like Azure, this backend has only been tried against a stand-in so far: treat anything unexpected as a finding.

## You need

- A throwaway Google Cloud project with billing enabled, where you may enable APIs and create service accounts and
  keys, and the `gcloud` CLI signed in (`gcloud auth application-default login`, then
  `gcloud config set project <id>`). Terraform uses the same login.
- An organization policy may forbid service account keys (`iam.disableServiceAccountKeyCreation`); then `terraform
  apply` fails at the key and this scenario cannot use the key sign-in.
- Cost: cents (a handful of secret versions for minutes).

## Setup

1. [00-environment](../00-environment/README.md) is running, and [09-provider-api-key](../09-provider-api-key/README.md)
   is set up (spec `Local API`).
2. Enable the API and create the service account, its role and a key:

   ```
   cd docs/testing/06-secret-store-gcp/terraform
   terraform init
   terraform apply -var project_id=<project>
   terraform output settings
   terraform output -raw service_account_key_json > /tmp/credroster-test-key.json   # keep out of the repository
   ```

   The service account gets a custom role with the four permissions in
   [the secret store guide](../../guide/setup/secret-stores.md#google-secret-manager). If a step fails with a
   permission error, try `-var use_admin_role=true` and report which extra permission was missing.

## Steps

Open **Secrets → Secret store** and choose **Google Secret Manager**.

1. **Service account key.** Project id, secret id prefix `credroster-`, sign in with **service-account-key** and paste the
   contents of `/tmp/credroster-test-key.json`, API endpoint unchanged. Save.
   **Expect:** saved (a test value was written, read and deleted).
2. **A value lands in Google.** As alice add `good-gcp-1` for Local API.

   ```
   gcloud secrets list --filter="labels.managed-by=credroster" --format="table(name,labels)"
   gcloud secrets versions access latest --secret=credroster-credentials-<credential id>
   ```

   **Expect:** a secret `credroster-credentials-<id>` labelled `managed-by=credroster`; the value is `good-gcp-1`.
   (Slashes in the path become dashes.)
3. **Replace a value.** Add `good-gcp-2`.
   **Expect:** the new secret exists and the old one is gone.
4. **Revoke deletes the secret.** Revoke the credential.

   ```
   gcloud secrets list --filter="labels.managed-by=credroster"
   ```

   **Expect:** empty: the secret and all its versions are deleted, not only disabled.
5. **A broken key.** Paste the key with the `private_key` line changed, then paste something that is not JSON.
   **Expect:** refused: "the service account key's private_key could not be used" and "the service account key is not
   valid JSON". Neither echoes the key.
6. **A deleted or disabled key.** `gcloud iam service-accounts keys list --iam-account=<email>`, disable the key
   (`gcloud iam service-accounts keys disable <key id> --iam-account=<email>`) and save again.
   **Expect:** refused: "signing in to Google failed: ..." with Google's reason. Enable it again.
7. **Missing permission.** Remove `secretmanager.versions.access` from the custom role (Console: IAM → Roles) and save.
   **Expect:** refused with a permission denied message from Google. Restore the role (`terraform apply`).
8. **Wrong project.** Project id of a project the account has no access to.
   **Expect:** refused with a permission denied (or not found) message; nothing saved.
9. **Bad input.** Project id `x/secrets/../../other`.
   **Expect:** refused: "the project id may only contain letters, digits, dots, dashes, underscores and colons" before
   any request is made.
10. **Own service account, not on Google.** Choose **metadata** (this machine is not on Google Cloud).
    **Expect:** refused: "no metadata server where Credroster runs".
11. **Own service account turned off.** Start Credroster with `CREDROSTER_SECRET_STORES_AMBIENT_CREDENTIALS=false` and
    choose **metadata**.
    **Expect:** refused: "Signing in with Credroster's own Google service account is turned off on this Credroster." Key
    sign-in still works.
12. **Metadata on Google Cloud (optional).** On a Compute Engine VM whose service account has the role, run Credroster
    and choose **metadata**. **Expect:** saved. (GKE workload identity and Cloud Run work the same way; not automated
    here.)
13. **A regional endpoint.** Set **API endpoint** to `https://secretmanager.europe-west1.rep.googleapis.com` and a
    region-matching setup.
    **Expect:** saves if regional endpoints are enabled for your project; otherwise a clear error from Google.
    Set it back to the default.
14. **The store is locked while it holds values.** Add a credential, then change the project id.
    **Expect:** refused until the credential is revoked.
15. **Back to the default store.** Choose **Credroster's OpenBao**. **Expect:** saved.

## Cleanup

```
rm /tmp/credroster-test-key.json
gcloud secrets list --filter="labels.managed-by=credroster" --format="value(name)" | xargs -r -n1 gcloud secrets delete --quiet
cd docs/testing/06-secret-store-gcp/terraform && terraform destroy -var project_id=<project>
```
