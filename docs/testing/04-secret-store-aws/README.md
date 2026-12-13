# 04. Secret store: AWS Secrets Manager

Keeps credential values in an AWS account, one secret per value. Checks the three ways of signing in (access key,
Credroster's own AWS identity, an assumed role), a customer managed KMS key, immediate deletion on revoke, and that the
permissions cover exactly the name prefix.

## You need

- An AWS account you may create IAM users, roles and KMS keys in, and the `aws` CLI signed in to it
  (`aws sts get-caller-identity`).
- Cost: a few secrets for minutes (cents) and one KMS key (about 1 USD for the days until it is deleted).

## Setup

1. [00-environment](../00-environment/README.md) is running, and [09-provider-api-key](../09-provider-api-key/README.md)
   is set up (spec `Local API`).
2. Create the user, role, KMS key and policy:

   ```
   cd docs/testing/04-secret-store-aws/terraform
   terraform init
   terraform apply            # eu-west-1, prefix credroster-test/ ; change with -var region=... -var prefix=...
   terraform output settings
   terraform output access_key_id
   terraform output -raw secret_access_key
   ```

   A new access key takes about 10 seconds to work everywhere. If step 1 fails with an invalid key, wait and retry.

## Steps

Open **Secrets → Secret store** and choose **AWS Secrets Manager**.

1. **Access key.** Region `eu-west-1`, name prefix `credroster-test/`, credentials **access-key** with the key id and secret
   from Terraform. Save.
   **Expect:** saved (Credroster wrote, read back and deleted a test value).
2. **A value lands in AWS.** As alice add `good-aws-1` for Local API.

   ```
   aws secretsmanager list-secrets --region eu-west-1 --filters Key=tag-key,Values=managed-by \
     --query 'SecretList[].{Name:Name,Tags:Tags}'
   aws secretsmanager get-secret-value --region eu-west-1 --secret-id credroster-test/credentials/<credential id> \
     --query SecretString --output text
   ```

   **Expect:** one secret named `credroster-test/credentials/<id>`, tagged `managed-by=credroster`; the value is
   `good-aws-1`.
3. **Replace a value.** Add `good-aws-2` for the same spec.
   **Expect:** the new value is stored, and the secret for `good-aws-1` is gone (list shows only the new one).
4. **Revoke deletes at once.** Revoke the credential.

   ```
   aws secretsmanager get-secret-value --region eu-west-1 --secret-id credroster-test/credentials/<id>
   ```

   **Expect:** `ResourceNotFoundException`, **not** "marked for deletion": there is no recovery window, because a
   revoked value must be gone.
5. **Customer managed KMS key.** Set **KMS key** to `alias/credroster-test` (or the `kms_key` output). Add `good-aws-3`.

   ```
   aws secretsmanager describe-secret --region eu-west-1 --secret-id credroster-test/credentials/<id> --query KmsKeyId
   ```

   **Expect:** the key's ARN (or alias), not the default `aws/secretsmanager` key. If saving or writing fails with an
   access error naming a `kms:` action that is not in the policy (for example `kms:DescribeKey`), that is a gap in
   [the documented permissions](../../guide/setup/secret-stores.md#aws-secrets-manager): report it.
   Revoke the credential afterwards.
6. **Role to assume.** Clear the KMS key. Set **Role to assume** to the `role_arn` output. Save, add `good-aws-4`.
   **Expect:** works. Check the assumption happened: in CloudTrail (event history, event name `AssumeRole`, user name
   `credroster-test`) there is an entry for the role. Revoke the credential afterwards.
7. **Credroster's own AWS identity.** Stop Credroster, export the same access key as environment variables, and start it
   again:

   ```
   export AWS_ACCESS_KEY_ID=<access_key_id> AWS_SECRET_ACCESS_KEY=<secret> AWS_REGION=eu-west-1
   ./docs/testing/00-environment/run-credroster.sh
   ```

   Set credentials to **default**, clear **Role to assume**, save.
   **Expect:** saved: Credroster used the key from its environment, and no key is stored for this organization. Add and
   revoke a credential to confirm.
8. **Own identity turned off.** Stop Credroster and start it with
   `CREDROSTER_SECRET_STORES_AMBIENT_CREDENTIALS=false` (and the same AWS variables). Save credentials **default**.
   **Expect:** refused: "Signing in with Credroster's own AWS credentials is turned off on this Credroster." The
   access-key mode still works. Restart normally after.
9. **Outside the policy.** Change the name prefix to `somewhere-else/`.
   **Expect:** refused: AWS Secrets Manager write failed with an access denied message (the policy allows only
   `credroster-test/*`). Nothing is saved.
10. **Bad input.** Region `EU West`.
    **Expect:** refused: "the region may only contain lowercase letters, digits and dashes".
11. **A wrong secret.** Change one character of the secret access key.
    **Expect:** refused with an AWS signature or invalid token message; the key is not echoed back.
12. **The store is locked while it holds values.** Add a credential, then try to change the region.
    **Expect:** refused until the credential is revoked.
13. **Back to the default store.** Revoke any remaining credential first. Choose **Credroster's OpenBao**.
    **Expect:** saved, and `aws secretsmanager list-secrets` shows nothing under `credroster-test/`.

## Cleanup

```
aws secretsmanager list-secrets --region eu-west-1 --query "SecretList[?starts_with(Name,'credroster-test/')].Name"
cd docs/testing/04-secret-store-aws/terraform && terraform destroy
```

Delete any secret that is still listed (`aws secretsmanager delete-secret --force-delete-without-recovery
--secret-id <name>`). The KMS key is scheduled for deletion in 7 days.
