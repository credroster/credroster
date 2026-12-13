# 16. Security and performance regressions

Checks, by hand, the fixes from the security and performance reviews, so they are seen to hold in a running Credroster and
not only in unit tests. Each step names the finding it covers. Run the automated tests first:

```
cd server && mise exec -- ./gradlew test --tests '*StoreSecurityTest' --tests '*OidcTokenVerifierTest' --tests '*ScimApiTest' \
  --tests '*CredentialFlowTest' --tests '*SystemActorTest'
```

## Setup

- [00-environment](../00-environment/README.md) is running; `admin@example.com` signed in.
- [09-provider-api-key](../09-provider-api-key/README.md) is set up (provider `local` with `probeUrl` and `revokeUrl`,
  spec `Local API`) and the stubs are loaded.
- A SCIM token from **People and workloads → Provisioning (SCIM)**: `export SCIM_TOKEN=scim_... CREDROSTER=http://localhost:9091`.
- For the workload steps, [14-workload-identity-keycloak](../14-workload-identity-keycloak/README.md) is set up.

Some steps need Credroster started with a setting changed. The setting goes in front of the usual command, and Credroster
is restarted normally afterwards:

```
CREDROSTER_SECRET_STORES_AMBIENT_CREDENTIALS=false ./docs/testing/00-environment/run-credroster.sh
```

## A. Signing in as Credroster itself (findings 01 and 02)

1. **Off when asked.** Start Credroster with `CREDROSTER_SECRET_STORES_AMBIENT_CREDENTIALS=false`. In **Secrets →
   Secret store** try, one by one, saving: AWS Secrets Manager with credentials **default** (region `eu-west-1`);
   Azure Key Vault with **managed-identity** (vault URL `https://x.vault.azure.net`); Google Secret Manager with
   **metadata** (project `my-project`).
   **Expect:** each refused: "Signing in with Credroster's own AWS credentials / Azure identity / Google service
   account is turned off on this Credroster. Use credentials of your own, or ask the operator to set
   credroster.secret-stores.ambient-credentials=true." The modes with the organization's own credentials (AWS access
   key, Azure client secret, Google key) are not affected.
2. **On by default on a single-organization deployment.** Start normally and repeat step 1.
   **Expect:** no "turned off" message. Each fails later for another reason (no AWS credentials, no managed identity
   endpoint, no metadata server) unless you are on that cloud.
3. **Off when the setting says so.** Start with `CREDROSTER_SECRET_STORES_AMBIENT_CREDENTIALS=false` and repeat step 1.
   **Expect:** refused as in step 1.
4. **The token goes only to the cloud's own hosts.** Start with `CREDROSTER_PROVIDERS_ALLOW_PRIVATE_HOSTS=false` (ambient
   stays on). Try **Azure Key Vault**, **managed-identity**, vault URL `https://example.com`; then **Google Secret
   Manager**, **metadata**, API endpoint `https://example.com`.
   **Expect:** Azure refused: "with managed-identity the vault URL must be an Azure Key Vault address (for example
   <https://my-vault.vault.azure.net>)"; Google refused: "with metadata sign-in the API endpoint must be a Google Secret
   Manager address (<https://secretmanager.googleapis.com> or a regional endpoint)". No request is sent to example.com
   (check with `sudo tcpdump -ni any host $(dig +short example.com | head -1)` if you want proof).
5. **The authority host.** Still with `CREDROSTER_PROVIDERS_ALLOW_PRIVATE_HOSTS=false`, and a real vault from
   [05](../05-secret-store-azure/README.md) (its name must resolve), choose **workload-identity** and set **Authority
   host** to `https://example.com`.
   **Expect:** refused: "with workload-identity the authority host must be a Microsoft Entra ID sign-in host".

## B. Values typed into settings (finding 03)

6. **Identifiers.** Try: Google project id `x/secrets/../../other`; Azure tenant id `a/../b` (with client secret
   sign-in) and managed identity client id `x&resource=https://other`; Vault or OpenBao KV mount `a/../b`, prefix
   `a//b`, namespace `x?y`.
   **Expect:** each refused with a message saying what the field may contain (letters, digits, dots, dashes,
   underscores, colons; paths also allow slashes between names), and no request is made with the value.
7. **Redirects are not followed.** Add the credential `redirect-1` for Local API.

   ```
   ./docs/testing/09-provider-api-key/requests.sh
   ```

   **Expect:** the credential stays **Pending** ("not checked yet", a 302 is not an answer), and the journal shows
   `GET /v1/me  Bearer redirect-1 -> 302` and **no** request to `/redirect-target`. If `/redirect-target` appears,
   redirects are being followed.

## C. SCIM (findings 04, 05, 10)

8. **Smoke script.** `./docs/testing/13-scim/scim-smoke.sh`
   **Expect:** all `PASS`, including "a PUT without active does NOT reactivate" and "a PUT with an unreadable active is
   a 400".
9. **A retry runs a failed offboarding.** Create `retry@example.com` already inactive, then deactivate:

   ```
   curl -s -X POST $CREDROSTER/scim/v2/Users -H "Authorization: Bearer $SCIM_TOKEN" -H 'Content-Type: application/scim+json' \
     -d '{"userName":"retry@example.com","active":false}' | jq -r .id        # the id
   curl -s -o /dev/null -w '%{http_code}\n' -X DELETE $CREDROSTER/scim/v2/Users/<id> -H "Authorization: Bearer $SCIM_TOKEN"
   curl -s -o /dev/null -w '%{http_code}\n' -X DELETE $CREDROSTER/scim/v2/Users/<id> -H "Authorization: Bearer $SCIM_TOKEN"
   ```

   **Expect:** `204` both times; **People and workloads → Users → retry → Report** shows exactly **one** report. (Before
   the fix a person who was deactivated without being offboarded never got offboarded.)
10. **Lookups stay fast.** `./docs/testing/16-security-regressions/scim-load.sh 300`
    **Expect:** each single-person request (by email, by id, create) takes about the same for the first and the last
    person, tens of milliseconds, however many people exist.
11. **One system account, even with parallel first calls.** Stop Credroster, `mise --yes run db-reset`, start it, generate
    a new SCIM token, then fire ten requests at once:

    ```
    seq 10 | xargs -P10 -I{} curl -s -o /dev/null -w '%{http_code} ' -H "Authorization: Bearer $SCIM_TOKEN" $CREDROSTER/scim/v2/Users
    echo
    docker exec credroster-postgres psql -U postgres -d postgres -c \
      "select count(*) from credroster.organization_user where name = 'Identity provider (SCIM)'"
    ```

    **Expect:** ten `200`, and a count of `1`.

## D. Credentials (finding 06)

12. **The same token again.** Add `good-same` for Local API (Active), then add `good-same` again.

    ```
    ./docs/testing/09-provider-api-key/requests.sh | grep good-same
    ```

    **Expect:** the second credential is **Active**; the first row is **Revoked** "replaced by a newer value" but the
    journal shows **no** `DELETE /v1/keys/self` for `good-same`, and reading it (an exchange token, [10](../10-exchange-tokens/README.md))
    still returns `good-same`.
13. **A different token still revokes the old.** Add `good-other`.
    **Expect:** `good-same` becomes Revoked and the journal shows `DELETE /v1/keys/self  Bearer good-same -> 204`.

## E. Workload identity key fetches (finding 08)

14. **Unknown key ids do not hammer the issuer.** Start the counting issuer and add a trust policy for it:

    ```
    ./docs/testing/16-security-regressions/counting-issuer.py            # leave running (port 8765)
    ```

    **People and workloads → Identities → New identity** (name `flood`, may read Local API, **Another OIDC issuer**): Issuer
    `http://localhost:8765`, Audience `http://localhost:9091`, claim `team=payments`. Then:

    ```
    CREDROSTER=http://localhost:9091 ./docs/testing/16-security-regressions/kid-flood.py 60
    ```

    **Expect:** `60 requests ... answers: {401: 60}`, "the issuer was asked for discovery 1 time(s) and keys 1 time(s)",
    `PASS`. Without the fix this was one fetch of each per request.
15. **It recovers.** Wait 31 seconds, run `kid-flood.py 5`.
    **Expect:** one more fetch of each at most: the throttle is an interval, not a ban.
16. **A real rotation still works.** With [14](../14-workload-identity-keycloak/README.md), in Keycloak (realm → Realm
    settings → Keys) add a new RSA key with higher priority, get a new token from the workload, and read with it.
    **Expect:** `200` within about 30 seconds of the rotation (the first request after the interval refetches keys).

## F. The audit log query (finding 09)

17. **The index exists and is usable.**

    ```
    docker exec credroster-postgres psql -U postgres -d postgres -c "set search_path = credroster" -c "\d audit_log"
    ```

    **Expect:** `audit_credential_read_idx` btree (organization_id, exchange_token_id, created_at DESC) INCLUDE
    (target_id) WHERE action = 'CREDENTIAL_READ'.

    ```
    docker exec credroster-postgres psql -U postgres -d postgres -c "set search_path = credroster; set enable_seqscan = off;
      explain select a.exchange_token_id, c.spec_id, count(*) from audit_log a join credential c on c.id::text = a.target_id
      where a.organization_id = (select id from organization limit 1) and a.action = 'CREDENTIAL_READ'
      and a.exchange_token_id in ('00000000-0000-0000-0000-000000000000') group by 1, 2"
    ```

    **Expect:** the plan uses `audit_credential_read_idx` (with a tiny table Postgres would otherwise prefer a sequential
    scan, which is why `enable_seqscan` is off for the check).
18. **The pages that use it.** With several exchange tokens and reads ([10](../10-exchange-tokens/README.md)), open
    **Credentials**, **People and workloads → Users → Impact** and **Audit and discovery → Leaks** for a value held by
    several credentials. **Expect:** each loads without delay and shows the right reads.

## G. Caches (finding 07)

19. **Changing a secret takes effect.** With the AWS, Azure or Google store from [04](../04-secret-store-aws/README.md),
    [05](../05-secret-store-azure/README.md) or [06](../06-secret-store-gcp/README.md) saved, change the secret (a wrong
    key, then the right one). **Expect:** the wrong one is refused at once, and the right one works again: a cached
    client or token for one secret is never used for another. (Two secrets that collide under `hashCode()` cannot be
    made by hand; `StoreSecurityTest` checks that the keys no longer depend on it.)

## Cleanup

Stop the counting issuer, delete the test trust policies, people and credentials, `./docs/testing/09-provider-api-key/reset.sh`,
and start Credroster normally.
