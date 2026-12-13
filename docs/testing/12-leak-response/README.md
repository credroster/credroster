# 12. Leak response

You found a value in a log or repository. Checks that **Audit and discovery → Leaks** identifies whose it is, what
depends on it, and revokes it, including values that were already revoked.

## Setup

- [00-environment](../00-environment/README.md), [09-provider-api-key](../09-provider-api-key/README.md) (spec
  `Local API`, key `local-api`), WireMock loaded.
- As alice add `good-leak-1` for Local API and create an exchange token `report-job` for it (note the `cst_...` value).
  Read the credential once with the token.
- As alice add `good-leak-2` (replaces `good-leak-1`, which becomes Revoked, replaced).
- As admin open **Audit and discovery → Leaks**.

## Steps

1. **A current credential.** Paste `good-leak-2`, **Look up**.
   **Expect:** one match: spec Local API (`local-api`), owner alice (active), provider account, state **Active**, and
   `report-job` as an application that reads it.
2. **An old, revoked value.** Paste `good-leak-1`.
   **Expect:** a match with state **Revoked** ("replaced by a newer value"): a value that was replaced still
   identifies. Nothing reads it any more.
3. **An exchange token.** Paste the `cst_...` token.
   **Expect:** a token match: application `report-job` and who created it (alice).
4. **An unknown value.** Paste `good-never-seen`.
   **Expect:** no match, with the advice to revoke it at the service it belongs to.
5. **Whitespace and empty.** Paste the value with a trailing newline; then submit empty.
   **Expect:** the first still matches; the second is refused ("Paste the value that leaked").
6. **The value is not kept.** Check **Audit and discovery → Audit log** and the browser's network tab for the lookup.
   **Expect:** audit has `LEAK_CHECKED` with counts ("1 credential, no exchange token matched"), never the value. The
   response contains no secret value.
7. **Revoke the credential.** On the `good-leak-2` match choose **Revoke**.
   **Expect:** Revoked, and `./docs/testing/09-provider-api-key/requests.sh` shows `DELETE /v1/keys/self  Bearer good-leak-2
   -> 204`. Reading it with `report-job` gives `404`.
8. **Revoke the token.** Look up the `cst_...` token again, **Revoke token**.
   **Expect:** reading with it gives `401`.
9. **Look up again after revoking.** Paste `good-leak-2`.
   **Expect:** still identified, now shown as Revoked.
10. **A person who left.** Offboard alice ([11](../11-dependency-map-and-offboarding/README.md)), then look up
    `good-leak-1`.
    **Expect:** still identified, with the owner shown as no longer active.
11. **Only admins.** As alice (or bob, not admin) call the lookup:

    ```
    fetch('/api/admin/leaks', {method: 'POST', headers: {'Content-Type': 'application/json', 'X-Requested-With': 'fetch'}, body: JSON.stringify({value: 'x'})}).then(r => r.status)
    ```

    **Expect:** `403`.

## Cleanup

`./docs/testing/09-provider-api-key/reset.sh`.
