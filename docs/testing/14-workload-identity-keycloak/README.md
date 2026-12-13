# 14. Workload identity with a local OIDC issuer

A CI job, pod or agent reads credentials with its **own identity token** instead of a stored secret. Here the local
Keycloak is the issuer and a Keycloak client plays the workload, so the whole flow can be tried on your machine,
including every way it can be refused. [15-workload-identity-github-actions](../15-workload-identity-github-actions/README.md)
does the same from a real GitHub Actions job.

```
workload ──(Keycloak token as the bearer)──► GET /api/v1/credentials/<spec key>
```

## Setup

1. [00-environment](../00-environment/README.md) is running, and [09-provider-api-key](../09-provider-api-key/README.md)
   is set up with spec `Local API` (key `local-api`) and the stubs loaded.
2. Make Keycloak an issuer for a pretend workload:

   ```
   cd docs/testing/14-workload-identity-keycloak/terraform
   terraform init
   terraform apply          # realm credroster, audience http://localhost:9091; see variables.tf
   ../get-oidc-token.sh --claims
   ```

   **Expect** claims including `"iss": "http://localhost:8180/realms/credroster"`, `"aud"` containing
   `http://localhost:9091`, `"team": "payments"` and `"env": "prod"`. (A terraform apply that fails to log in means
   Keycloak's admin user or URL differ: see `variables.tf`.)
3. In Credroster, as admin:
   - **People and workloads → Identities → New identity**, name `ci-api`, may read **Local API**. On the next step
     choose **Another OIDC issuer**:

     | Field | Value |
     |---|---|
     | Issuer URL | `http://localhost:8180/realms/credroster` |
     | Required claims | `team=payments` |
     | Audience | `http://localhost:9091` |
     | Maximum token age | (empty) |

     **Create identity.** The flow names the trust policy after the identity, so open `ci-api`, go to its **Trust
     policies** tab and **Edit** the policy to rename it `payments-keycloak` (the steps below use that name).
   - Open `ci-api` and on its **Credentials** tab add `good-ci-1` for Local API (Active). The warning about the policy
     naming a spec it holds nothing for disappears.

## Steps

1. **Read.**

   ```
   ./docs/testing/14-workload-identity-keycloak/read.sh local-api
   ```

   **Expect:** `read local-api: HTTP 200` and the credential: `"value": "good-ci-1"`, `"verification": "ATTESTED"`. One call:
   nothing is exchanged and no token is issued.
2. **The same by hand**, as a workload would:

   ```
   OIDC=$(./docs/testing/14-workload-identity-keycloak/get-oidc-token.sh)
   curl -s -H "Authorization: Bearer $OIDC" http://localhost:9091/api/v1/credentials/local-api | jq
   curl -s -H "Authorization: Bearer $OIDC" http://localhost:9091/api/v1/credentials | jq     # what this workload may read
   ```

   **Expect:** the credential, then a list with one entry (`local-api`).

   **With the CLI** (built from [credroster-cli](https://github.com/credroster/credroster-cli), see [22-cli](../22-cli/README.md)):

   ```
   export CREDROSTER_URL=http://localhost:9091 OIDC
   credroster ls --oidc env:OIDC
   credroster run --oidc env:OIDC local-api=API_KEY -- sh -c 'echo "${#API_KEY} chars"'
   GITHUB_ACTIONS=true GITHUB_ENV=/tmp/ghenv credroster env --oidc env:OIDC local-api --format github-env
   credroster get --oidc env:OIDC other-api
   ```

   **Expect:** the list, `9 chars`, `::add-mask::good-ci-1` on stderr with a `LOCAL_API<<…` block in `/tmp/ghenv`, and
   for `other-api` exit 1 with "no trust policy lets this token read" followed by the token's `iss`, `aud`, `team` and
   `env` (never the token itself).
3. **It is audited.** **Audit and discovery → Audit log**.
   **Expect:** `CREDENTIAL_READ` for each read, application `workload: payments-keycloak`, subject `ci-api`. There is no
   `WORKLOAD_TOKEN_ISSUED`: nothing is issued.
4. **It shows up as a dependent.** the `ci-api` page, **Used by** tab.
   **Expect:** `workload: payments-keycloak`, through "workload identity", status ACTIVE, no expiry, with the reads you made.
5. **No exchange route.**

   ```
   curl -si -X POST http://localhost:9091/api/v1/token -H 'Content-Type: application/json' -d "{\"token\":\"$OIDC\"}" | head -1
   ```

   **Expect:** `HTTP/1.1 401` (not `200`): there is no longer a route that turns an OIDC token into an exchange token.
6. **Garbage.**

   ```
   curl -si -H 'Authorization: Bearer not.a.jwt' http://localhost:9091/api/v1/credentials/local-api | head -1
   curl -si http://localhost:9091/api/v1/credentials/local-api | head -1
   ```

   **Expect:** `HTTP/1.1 401` both times.
7. **A claim that does not match.** `terraform apply -var team=other`, get a new token and read (step 1).
   **Expect:** `403`: "no trust policy matches this token's audience and claims". `terraform apply` (default) restores it.
8. **A different audience.** Edit the policy's **Audience** to `http://elsewhere`, repeat.
   **Expect:** `403`, the same message. Set it back.
9. **Disabling takes effect at once.** Keep the `$OIDC` token from step 2, disable the policy (**Enabled** off) and read
   with the same token. **Expect:** `401`: "the workload token is not trusted: no trust policy for this issuer". The
   token that worked a moment ago is refused on the very next read, because nothing was issued that could outlive the
   policy. Enable it again; **Expect:** the same token reads again.
10. **An issuer nobody trusts.** Change the policy's **Issuer** to `http://localhost:9999/realms/x`.
    **Expect:** `401`, the same message. Set it back.
11. **A policy needs a specific claim.** Try to save a policy with no claims, and one with only `team=*`. **Expect:**
    refused both times: "Require at least one claim with no wildcard (for example repository=example-org/api), so the
    issuer alone cannot let a workload in."
12. **Two policies match.** Add `payments-env` with the same issuer and audience, claim `env=prod`, same identity and spec.

    ```
    ./docs/testing/14-workload-identity-keycloak/read.sh local-api
    ./docs/testing/14-workload-identity-keycloak/read.sh local-api payments-env
    ```

    **Expect:** the first `409`: "several trust policies match this token (payments-env, payments-keycloak); choose one with
    policy"; the second `200` (`?policy=payments-env`). A name that matches nothing (`?policy=nope`) gives `403`.
13. **Only what the policy covers.** Add a second spec `Other API` and a credential for `ci-api`; do not add it to the policy.

    ```
    curl -si -H "Authorization: Bearer $OIDC" http://localhost:9091/api/v1/credentials/other-api | head -1
    ```

    **Expect:** `403`. Add it to the policy's **May read** without giving `ci-api` a credential for it: **Expect:**
    `404` (no active credential).
14. **Maximum token age.** Set the policy's **Maximum token age** to `1`, wait a little over a minute, and read with the
    `$OIDC` token from step 2 (do not fetch a new one). **Expect:** `403`: "the token is older than the matching trust
    policy allows (at most 1 minute since it was issued): ask the platform for a fresh one". Fetch a fresh token and
    read: **Expect:** `200`. Clear the field; **Expect:** the old token reads again (until its own expiry).
15. **A deactivated identity.** Deactivate `ci-api` (its page, **Deactivate**).
    **Expect:** a read is refused with `403`: "user is deactivated". Reactivate it; **Expect:** reads work again (`200`).
16. **Exchange tokens still exist for applications without an identity.** Create an exchange token for `ci-api` (its
    **Exchange tokens** tab, **Create token**, as in [10](../10-exchange-tokens/README.md)) and read with it.
    **Expect:** `200`. It is a different kind of caller: audited under its application name, and a `cst_` value is never
    tried as an OIDC token.
17. **A signed-by-someone-else token.** Create a second client in a different realm (or sign a JWT yourself with another
    key) that claims the same `iss`, `aud` and `team`. **Expect:** `401`: the signature does not verify against
    Keycloak's published keys.

## Cleanup

```
cd docs/testing/14-workload-identity-keycloak/terraform && terraform destroy
```

Delete the trust policies and deactivate the `ci-api` identity (identities cannot be deleted).
