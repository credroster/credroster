# 09. API key providers

Checks the whole life of a credential for an API key provider: adding it, how it is judged, replacing it, revoking it
at the provider, and re-checking it later. The "service" is WireMock, so no account is needed, and you decide what
each key does by its name.

## Setup

1. [00-environment](../00-environment/README.md) is running, with WireMock on `http://localhost:8089` (`up.sh` starts
   it; by hand: `docker compose -f docs/testing/09-provider-api-key/docker-compose.yaml up -d`).
2. Load the stand-in service:

   ```
   ./docs/testing/09-provider-api-key/load-stubs.sh
   ```

   Its behaviour, by the key's first letters (`stubs.json`):

   | Key starts with | `GET /v1/me` answers | Meaning in Credroster |
   |---|---|---|
   | `good-` | 200 | works |
   | `forbidden-` | 403 | refused (403 is in the default `deadStatuses`) |
   | `flaky-` | 503 | unknown: the credential stays pending |
   | `redirect-` | 302 to `/redirect-target` | used by [16-security-regressions](../16-security-regressions/README.md) |
   | anything else | 401 | refused |

   `DELETE /v1/keys/self` answers 204 for `good-` keys and 401 for anything else. `./requests.sh` lists what WireMock
   received, so you can see exactly what Credroster sent.

3. **Secrets → Sources → Add API key source**: key `local`, name `Local test service`, no preset. Then
   **Configure** and enter:

   ```
   probeUrl=http://localhost:8089/v1/me
   revokeUrl=http://localhost:8089/v1/keys/self
   ```

   (`http` and a local address are allowed because the dev environment sets `credroster.providers.allow-private-hosts`.)
4. **Secrets → Specs → Add a spec**: name `Local API`, provider `Local test service`, instructions "Make up a key that
   starts with `good-`". Its key becomes `local-api` (used by the machine API in the other scenarios).

## Steps

Add credentials on the **Credentials** page, as `alice@example.com` unless a step says otherwise. Watch the credential's
state; the check runs in the background, so refresh after a few seconds.

1. **A good key.** Add `good-one` for **Local API**.
   **Expect:** **Active**, shown as attested (not verified). `./requests.sh` shows `GET /v1/me  Bearer good-one -> 200`.
2. **A refused key.** Add `nope-1`.
   **Expect:** **Rejected**, reason "the provider rejected the credential". The value is not kept (you cannot reveal
   it).
3. **A key refused with 403.** Add `forbidden-1`.
   **Expect:** **Rejected** (403 counts as refused).
4. **The service is failing.** Add `flaky-1`.
   **Expect:** stays **Pending** with a reason beginning "not checked yet". `./requests.sh` shows it is asked again
   after about 30 seconds, 1 minute and 2 minutes, then every 15 minutes.
5. **Reveal.** On the Active credential choose **Reveal** (the credential id page).
   **Expect:** the value `good-one` is shown, and **Audit and discovery → Audit log** records the reveal.
6. **Replace a value.** Add `good-two` for the same spec.
   **Expect:** `good-two` becomes **Active**; `good-one` becomes **Revoked**, reason "replaced by a newer value;
   revocation requested at the provider". `./requests.sh` shows `DELETE /v1/keys/self  Bearer good-one -> 204`.
7. **A replacement that fails changes nothing.** Add `nope-2`.
   **Expect:** `nope-2` is Rejected and `good-two` is still Active; no `DELETE` was sent.
8. **Do not revoke replaced values.** In **Secrets → Specs**, edit `Local API` and turn off **Revoke replaced values**.
   Add `good-three`.
   **Expect:** `good-two` is Revoked "replaced by a newer value" and `./requests.sh` shows **no** `DELETE` for it.
   Turn the switch back on.
9. **Revoke by hand.** On `good-three` choose **Revoke**.
   **Expect:** **Revoked**, "Also revoked at the provider", and a `DELETE` for `good-three` in `./requests.sh`.
10. **Revoke when the provider refuses.** Add `good-four`, then change what the service does:

    ```
    curl -s -X POST http://localhost:8089/__admin/mappings -H 'Content-Type: application/json' -d '{
      "priority": 0,
      "request": {"method": "DELETE", "urlPath": "/v1/keys/self"},
      "response": {"status": 500}}'
    ```

    Revoke `good-four`.
    **Expect:** Revoked in Credroster, with a note that revoking it at the provider failed and you must do it yourself.
    Run `./load-stubs.sh` to restore the stubs.
11. **Checked again later.** Stop Credroster and start it with a one minute check interval:

    ```
    CREDROSTER_VALIDATION_INTERVAL=PT1M ./docs/testing/00-environment/run-credroster.sh
    ```

    Add `good-five` (Active). Then make the service refuse it:

    ```
    curl -s -X POST http://localhost:8089/__admin/mappings -H 'Content-Type: application/json' -d '{
      "priority": 0,
      "request": {"method": "GET", "urlPath": "/v1/me", "headers": {"Authorization": {"equalTo": "Bearer good-five"}}},
      "response": {"status": 401}}'
    ```

    **Expect:** within a few minutes `good-five` becomes **Revoked** ("the provider rejected the credential"), and
    **Audit and discovery → Audit log** shows the change.
12. **Auth header and scheme.** In the provider's settings add `authHeader=X-Api-Key` and `authScheme=none`, then
    add `good-six`.
    **Expect:** the probe now fails (the stub looks at `Authorization`): the credential is **Rejected**, and
    `./requests.sh` shows the request had no `Authorization` header. Remove the two lines to restore.
13. **Probe URL required.** Add a second API key provider `empty` with no settings, then try **Add a spec** for it.
    **Expect:** refused: "configure a probeUrl for the apikey provider before adding specs".
14. **Presets.** **Add an API key provider** and choose **Start from** `OpenAI`.
    **Expect:** the settings are filled in (`probeUrl=https://api.openai.com/v1/models`). Do not add a real key.
15. **Delete rules.** Try to delete provider `local` while spec `Local API` exists, then delete the spec first.
    **Expect:** the first is refused (a spec uses it). Deleting the spec is refused too while it has credentials, even
    revoked or rejected ones ("Archive it instead"). Revoke any live credentials, then **Archive** the spec: it leaves
    the list (**Show archived** brings it back), is not offered when adding a credential, token or trust policy, and
    **Unarchive** restores it. A spec that never had a credential can still be deleted; an archived spec still counts as
    using its provider, so the provider can only be deleted once the spec is deleted.
16. **Private addresses.** Stop Credroster and start it with
    `CREDROSTER_PROVIDERS_ALLOW_PRIVATE_HOSTS=false ./docs/testing/00-environment/run-credroster.sh`, then try to save
    `probeUrl=http://localhost:8089/v1/me`.
    **Expect:** refused ("URL must use https" or "points at a private or local address"). Restart normally after.

## Cleanup

`./docs/testing/09-provider-api-key/reset.sh`, and revoke or delete the credentials and spec you made.
