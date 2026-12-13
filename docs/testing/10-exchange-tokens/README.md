# 10. Exchange tokens and the machine API

An application reads a person's credentials with an **exchange token**. This checks creating, using, limiting and
revoking tokens.

## Setup

- [00-environment](../00-environment/README.md) is running.
- [09-provider-api-key](../09-provider-api-key/README.md) is set up, with spec `Local API` (key `local-api`) and a
  second spec `Other API` on the same provider (key `other-api`).
- As `alice@example.com`, add an Active credential for both specs: `good-alice-1` for Local API and `good-alice-2` for
  Other API.

```
export CREDROSTER=http://localhost:9091
```

## Steps

1. **Create a token.** As alice open **Tokens → Create a token**: application `billing-job`, may read **Local API**
   only, valid for 1 hour. **Expect:** the token (`cst_...`) is shown once ("Copy it now"). Put it in `TOKEN`.
2. **List what it may read.**

   ```
   curl -s -H "Authorization: Bearer $TOKEN" $CREDROSTER/api/v1/credentials | jq
   ```

   **Expect:** one entry, `"key": "local-api"`, `"available": true`.
3. **Read a credential.**

   ```
   curl -s -H "Authorization: Bearer $TOKEN" $CREDROSTER/api/v1/credentials/local-api | jq
   ```

   **Expect:** `"value": "good-alice-1"`, `"verification": "ATTESTED"`, the spec key and name.
4. **A spec the token does not cover.**

   ```
   curl -si -H "Authorization: Bearer $TOKEN" $CREDROSTER/api/v1/credentials/other-api | head -1
   ```

   **Expect:** `HTTP/1.1 403`.
5. **A wrong token.**

   ```
   curl -si -H "Authorization: Bearer cst_not-a-token" $CREDROSTER/api/v1/credentials | head -1
   curl -si $CREDROSTER/api/v1/credentials | head -1
   ```

   **Expect:** `401` both times.
6. **Reads are audited.** As admin open **Audit and discovery → Audit log**.
   **Expect:** a `CREDENTIAL_READ` entry for step 3, naming application `billing-job` and alice. Step 2 and the
   refused reads are not reads of a value.
7. **The dependency map.** As alice open **Credentials**.
   **Expect:** under Local API, `billing-job` is listed with its last read and 1 read in the last 30 days.
8. **Maximum lifetime.** As admin set **Secrets → Token settings → Maximum lifetime (hours)** to `2`. As alice try to
   create a token valid for 24 hours. **Expect:** refused: "expiry exceeds the organization's maximum of PT2H". Set the
   maximum back to its old value.
9. **Several specs.** Create a token `multi` for both specs.
   **Expect:** step 2's list now shows both, and both can be read.
10. **No value available.** As alice revoke the credential for Other API, then read it with the `multi` token.

    ```
    curl -si -H "Authorization: Bearer $MULTI" $CREDROSTER/api/v1/credentials/other-api | head -1
    ```

    **Expect:** `404` (no active credential), and the list marks `"available": false`.
11. **Revoke a token.** On **Tokens** revoke `billing-job`, then repeat step 3.
    **Expect:** `401`. The token stays in the list as revoked.
12. **A deactivated person's tokens stop.** As admin, **People and workloads → Users** → deactivate alice (not offboard).
    Read with the `multi` token.
    **Expect:** `401`. Reactivate alice; **Expect:** the token works again (its own expiry still applies).
13. **A token cannot read as someone else.** As bob (another person), create a token for Local API; he has no credential.
    **Expect:** reading gives `404` ("no active credential"), never alice's value.
14. **Tokens are not the credential.** Look at **Audit and discovery → Audit log** and the Tokens page for the full
    token string. **Expect:** it is never shown again after step 1, and never appears in the audit log.

## Cleanup

Revoke the tokens and the credentials you created.
