# 13. SCIM provisioning

Checks that Credroster behaves as an identity provider expects: people are created, renamed, deactivated (which
offboards them) and reactivated. A script sends the requests the way Okta and Entra do; the manual steps then check
the result in the web app. Terraform is not used: an identity provider's provisioning job is set up in its own console
(Okta, Entra) or needs a community extension (Keycloak), and none of those can be created from here in a way that
works the same for everyone.

## Setup

1. [00-environment](../00-environment/README.md) is running; `admin@example.com` is signed in.
2. [09-provider-api-key](../09-provider-api-key/README.md) is set up (spec `Local API`), so there is a credential to
   revoke.
3. **People and workloads → Provisioning (SCIM) → Generate token.** Copy the token (shown once):

   ```
   export SCIM_TOKEN=scim_...
   export CREDROSTER=http://localhost:9091
   ```

## Steps

1. **Run the smoke script.**

   ```
   ./docs/testing/13-scim/scim-smoke.sh
   ```

   **Expect:** every line `PASS`, exit code 0. A `FAIL` line says what was expected and what came back.
2. **The person it made.** In **People and workloads → Users** find `scim-smoke-<n>@example.com`.
   **Expect:** present, shown deactivated, named `Smoke Put`, with a **Report** (the deactivations offboarded them).
3. **Who did it.** **Audit and discovery → Audit log**.
   **Expect:** the entries for this person are by **Identity provider (SCIM)**, not by `admin@example.com`.
4. **A person with a credential leaves.** Create a person by hand and give them a credential:

   ```
   curl -s -X POST $CREDROSTER/scim/v2/Users -H "Authorization: Bearer $SCIM_TOKEN" \
     -H 'Content-Type: application/scim+json' \
     -d '{"userName":"dana@example.com","name":{"formatted":"Dana Leaver"},"active":true}' | jq '{id, active}'
   ```

   Create `dana@example.com` in Keycloak, sign in as Dana, add `good-dana-1` for Local API (Active), and create an
   exchange token for it. Then deactivate with a boolean `false` (Okta-style):

   ```
   curl -s -X PATCH $CREDROSTER/scim/v2/Users/<id> -H "Authorization: Bearer $SCIM_TOKEN" \
     -H 'Content-Type: application/scim+json' \
     -d '{"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],"Operations":[{"op":"replace","value":{"active":false}}]}'
   ```

   **Expect:** Dana's credential is Revoked (a `DELETE /v1/keys/self` for `good-dana-1` in
   `./docs/testing/09-provider-api-key/requests.sh`), her token stops working, she cannot sign in, and the report says it
   was started by **Identity provider (SCIM)**.
5. **Retrying a deactivation.** Send the same PATCH again.
   **Expect:** `200`, and **no** second report in her list of reports.
6. **A profile sync does not reactivate.** Send a PUT without `active`:

   ```
   curl -s -X PUT $CREDROSTER/scim/v2/Users/<id> -H "Authorization: Bearer $SCIM_TOKEN" \
     -H 'Content-Type: application/scim+json' \
     -d '{"userName":"dana@example.com","displayName":"Dana L."}' | jq '{displayName, active}'
   ```

   **Expect:** renamed, `"active": false` (still deactivated). Dana still cannot sign in.
7. **Reactivation needs an explicit true.** PATCH `{"op":"replace","value":{"active":true}}`.
   **Expect:** `active: true`, she can sign in again, her revoked credential stays revoked.
8. **Revoking the SCIM token.** **People and workloads → Provisioning (SCIM) → Revoke**, then repeat
   `curl -si $CREDROSTER/scim/v2/Users -H "Authorization: Bearer $SCIM_TOKEN" | head -1`.
   **Expect:** `401`. Generate a new token: **Expect:** the old one stays refused.
9. **Discovery.** `curl -s $CREDROSTER/scim/v2/ResourceTypes -H "Authorization: Bearer $SCIM_TOKEN" | jq`
   and `/Schemas`. **Expect:** a User resource type and schema. Groups are not offered.
10. **Paging.** Create three more people with the script (run it three times), then
    `curl -s "$CREDROSTER/scim/v2/Users?startIndex=1&count=2" -H "Authorization: Bearer $SCIM_TOKEN" | jq
    '{totalResults, itemsPerPage}'`. **Expect:** `itemsPerPage` 2, `totalResults` the number of people SCIM provisioned.
    `admin@example.com`, who signed in and was never provisioned, is not listed.
11. **A real identity provider (optional).** Point one at `$CREDROSTER/scim/v2` with the token and repeat steps 4 and 7
    from there:
    - **Keycloak:** [Keycloak: send SCIM to Credroster](../../guide/setup/keycloak-scim.md) (needs a community
      extension; tried here is not claimed).
    - **Entra ID or Okta:** [SCIM provisioning](../../guide/setup/scim.md). Credroster must be reachable from the
      internet (a tunnel such as `cloudflared tunnel --url http://localhost:9091` works for a test).
    - **Pocket ID:** set SCIM provisioning on the Credroster OIDC client, with an allowed user group that holds
      `admin@example.com` and one other user. Run a sync.
      **Expect:** no `SCIM request failed` in Pocket ID's log. `admin@example.com` is linked (a `SCIM_USER_LINKED`
      audit entry), still an admin and still signed in. The other user is added, and the group is listed at
      `/scim/v2/Groups` with both as members. People in Credroster who are not in Pocket ID are not offboarded. Remove
      the other user from the group and sync again: **Expect:** they are offboarded.

## Cleanup

Revoke the SCIM token. The people created stay as deactivated users, which is how SCIM leaves them.
