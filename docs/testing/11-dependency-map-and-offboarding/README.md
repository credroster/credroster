# 11. Dependency map and offboarding

Checks what Credroster shows about who depends on a person, and that offboarding ends their access, revokes what it
can, and says what is left.

## Setup

- [00-environment](../00-environment/README.md), [09-provider-api-key](../09-provider-api-key/README.md) (spec
  `Local API`, key `local-api`) and [10-exchange-tokens](../10-exchange-tokens/README.md) done up to creating tokens.
- Users: `admin@example.com` (admin) and `alice@example.com`.
- WireMock loaded: `./docs/testing/09-provider-api-key/load-stubs.sh`.

Prepare alice's footprint:

1. As alice add the credential `good-alice-1` for Local API (Active).
2. As alice create tokens `billing-job` and `reporting` for Local API.
3. Read it a few times with each, so there are reads to show:

   ```
   for i in 1 2 3; do curl -s -H "Authorization: Bearer $BILLING" http://localhost:9091/api/v1/credentials/local-api >/dev/null; done
   curl -s -H "Authorization: Bearer $REPORTING" http://localhost:9091/api/v1/credentials/local-api >/dev/null
   ```

## Steps: the dependency map

1. **Credentials page.** As alice open **Credentials**.
   **Expect:** Local API shows `billing-job` (3 reads) and `reporting` (1 read), with last-read times.
2. **Impact.** As admin open **People and workloads → Users**, alice's row → **Impact**.
   **Expect:** the credential, with the provider account, and both applications (marked active), with their reads.
   It also lists the number of active tokens (2).
3. **A revoked token drops out.** Revoke `reporting` as alice, then look at Impact again.
   **Expect:** `reporting` is no longer an active dependent. Create it again before the next part.

## Steps: offboarding

4. **You cannot offboard yourself.** As admin try **Offboard** on your own row.
   **Expect:** refused: "You cannot offboard yourself. Ask another admin to do it."
5. **Offboard alice.** Alice's row → **Offboard**, confirm.
   **Expect:** a report opens straight away.
6. **The report.** **Expect:**
   - Credentials: Local API for `good-alice-1`, revoked, with the provider result "revocation requested" or "revoked
     at the provider" (the stub accepts the revoke);
   - Tokens: both marked revoked;
   - **Applications that need a new owner**: `billing-job` and `reporting`, each with spec key `local-api`;
   - **Revoke these at the provider** is empty (the stub supports revoking).
7. **WireMock saw the revoke.** `./docs/testing/09-provider-api-key/requests.sh`
   **Expect:** `DELETE /v1/keys/self  Bearer good-alice-1 -> 204`.
8. **Access ended.**
   - Alice signs in again (or reloads): **Expect:** refused or sent to a "deactivated" page.
   - `curl -si -H "Authorization: Bearer $BILLING" http://localhost:9091/api/v1/credentials/local-api | head -1`
     **Expect:** `401`.
9. **Audit.** **Audit and discovery → Audit log** **Expect:** `USER_OFFBOARDED` with counts ("1 credentials, 2 tokens, 2
   application dependencies, 0 to revoke at the provider by hand").
10. **A provider that cannot revoke.** Create a second spec on an API key provider with **no** `revokeUrl` (add a
    provider `norevoke` with only `probeUrl=http://localhost:8089/v1/me`). Offboard another person, `carol@example.com`
    (create in Keycloak), who holds a `good-` credential for it.
    **Expect:** the report lists the credential under **Revoke these at the provider**, with the account, so you
    know to revoke it by hand.
11. **Reports are kept.** On alice's row choose **Report**.
    **Expect:** the same report as in step 6, later too.
12. **Restore an application.** Follow the report: **Identities → New identity** `billing-shared` (choose "Nothing yet"
    for who may act as it). On its page, **Credentials** tab: add `good-shared-1` for Local API; **Exchange tokens**
    tab: create an exchange token `billing-job` for it. **Expect:** reading with that token returns `good-shared-1`.
13. **Identities are not offboarded.** `billing-shared` is not on the Users page (that is for people); on its own page
    there is **Deactivate**, not Offboard, and no delete. Deactivate it; **Expect:** its token stops working (`401`),
    its credential stays.
14. **Reactivation.** Reactivate alice on the Users page.
    **Expect:** she can sign in; her old credential and tokens stay revoked; she must add a new credential.

## Cleanup

`./docs/testing/09-provider-api-key/reset.sh`; deactivate the test users.
