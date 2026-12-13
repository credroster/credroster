# 15. Workload identity from GitHub Actions

A real GitHub Actions job reads a credential from Credroster with no secret stored in GitHub: it asks GitHub for an OIDC
token and sends it to Credroster as the bearer on the call that reads the credential. Nothing is exchanged and no token is
issued. Terraform creates the repository, the workflow and the two variables it needs.

For the same flow without GitHub, see [14-workload-identity-keycloak](../14-workload-identity-keycloak/README.md).

## You need

- A GitHub account, and a token of yours that may create repositories, variables and files, for Terraform only
  (classic: `repo` scope).
- **Credroster reachable from GitHub's runners over public https.** A tunnel does it for a test:

  ```
  cloudflared tunnel --url http://localhost:9091      # prints https://<random>.trycloudflare.com
  ```

  (or `ngrok http 9091`). Use that address as `credroster_url` below, and as the policy's Audience. People still sign
  in at `http://localhost:9091`; only the machine API (`/api/v1/...`) is used through the tunnel. Anyone with the tunnel
  address can reach Credroster's API while it runs: stop it when you are done.
- Credroster must reach GitHub's issuer, `https://token.actions.githubusercontent.com`, over the internet.

## Setup

1. [00-environment](../00-environment/README.md) is running, and [09-provider-api-key](../09-provider-api-key/README.md)
   is set up with spec `Local API` (key `local-api`).
2. In Credroster, nothing yet: the identity and its trust policy are created in step 4 from Terraform's output.
3. Create the repository and workflow:

   ```
   cd docs/testing/15-workload-identity-github-actions/terraform
   export TF_VAR_github_token=<your token>
   terraform init
   terraform apply -var owner=<your github login> -var credroster_url=https://<random>.trycloudflare.com
   terraform output trust_policy
   ```

4. **People and workloads → Identities → New identity**, name `ci-api`, may read **Local API**. On the next step choose **GitHub
   Actions** with the repository and branch from the `trust_policy` output (`<owner>/credroster-oidc-test`, branch
   `main`), and keep the audience as the `credroster_url` (the flow builds the issuer and claims for you):

   | Field | Value |
   |---|---|
   | Repository | `<owner>/credroster-oidc-test` |
   | Branch | `main` |
   | Audience | the `credroster_url` |
   | Maximum token age | (empty) |

   **Create identity**, then open `ci-api`: on its **Credentials** tab add `good-ci-1` for Local API, and on its **Trust
   policies** tab **Edit** the trust policy to rename it `github-main` (the flow names it after the identity; the steps
   below use that name).

## Steps

1. **Run the workflow.** Open the `run_it_at` link (Actions → read-credential → **Run workflow**) and run it on `main`.
   **Expect:** the job succeeds. In its log: the OIDC token's claims (`iss` is GitHub's, `aud` your address, `repository`
   and `ref` as in the policy); `Credroster answered HTTP 200`; and "got a value of 9 characters (masked in the log)". The
   credential's value does not appear in the log.
2. **Audited.** **Audit and discovery → Audit log**. **Expect:** `CREDENTIAL_READ` as `workload: github-main`, subject
   `ci-api`. There is no `WORKLOAD_TOKEN_ISSUED`: nothing is issued.
3. **Another branch is refused.** Create a branch `feature` in the repository (copy the workflow to it, since workflows
   run from the branch they are started on) and run it there.
   **Expect:** Credroster answers `403`: "no trust policy matches this token's audience and claims" (the `ref` claim is
   `refs/heads/feature`). The job fails at the second step.
4. **Allow branches by pattern.** Change the policy's `ref` claim to `refs/heads/*` and run the workflow on `feature`.
   **Expect:** `200`.
5. **Another repository is refused.** Make a second repository (any), copy the workflow and variables, run it.
   **Expect:** `403`, because the `repository` claim differs: the issuer alone is not enough, which is the point of
   requiring a specific claim.
6. **An environment claim.** In the repository create an environment `production`, add `environment: production` to the
   job in the workflow (`jobs.read.environment`), and require the claim `environment=production`.
   **Expect:** runs with the environment succeed; runs without it get `403`.
7. **Wrong audience.** `terraform apply -var credroster_url=https://wrong.example.com`, re-run.
   **Expect:** GitHub issues a token for that audience and Credroster refuses it with `403` (or the job cannot reach it).
   Restore the variable.
8. **A disabled policy.** Disable `github-main`.
   **Expect:** `401`: "the workload token is not trusted: no trust policy for this issuer". Enable it again.
9. **Access ends with the token.** Add `sleep 700` before the read step (so the job's token is more than ten minutes
   old), run. **Expect:** GitHub's token has expired by then and the read fails with `401`: access never outlives the
   token. (Set the policy's **Maximum token age** to `5` instead and run without the sleep after a few minutes of
   queueing to see the age limit: `403`, "the token is older than the matching trust policy allows".)
10. **No credential available.** Revoke the credential on `ci-api`, run.
    **Expect:** Credroster answers `404` (no active credential).
11. **Used by.** The `ci-api` page, **Used by** tab.
    **Expect:** `workload: github-main` listed as a dependent with its reads.

## Cleanup

```
cd docs/testing/15-workload-identity-github-actions/terraform
terraform destroy -var owner=<your github login> -var credroster_url=https://<random>.trycloudflare.com
```

Stop the tunnel, delete the trust policy, deactivate the `ci-api` identity (identities are not deleted), and delete your
Terraform token if it is not needed again.
