# 07. Provider: GitHub

Checks GitHub personal access tokens against specs: exact scopes, extra scopes, fine-grained tokens, a refused token,
replacing a value (the old token is revoked at GitHub), revoking, the "one account per provider" rule, and a later check
noticing a token that died.

There is no Terraform here: GitHub does not let anything create a personal access token through an API (that is by
design), so the tokens are made by hand. Use a throwaway GitHub account, or at least tokens you can delete.

## You need

- A GitHub account (call it **A**), and for step 8 a second one (**B**).
- A browser. Optional: the `gh` CLI or `curl` to look at a token yourself.

## Setup

1. [00-environment](../00-environment/README.md) is running; the provider needs no configuration for github.com
   (**Secrets → Sources → GitHub** shows it as available; leave the **Base URL** empty).
2. **Secrets → Specs → Add a spec**: name `GitHub read packages`, provider GitHub, scopes `read:packages`, **Accept
   credentials the provider cannot verify** off, **Revoke replaced values at GitHub** on. Key: `github-read-packages`.
3. At *GitHub → Settings → Developer settings → Personal access tokens → Tokens (classic)* create (expiration 7 days):

   | Token | Ticked scopes | Used for |
   |---|---|---|
   | `exact-1` | only `read:packages` | the good token |
   | `exact-2` | only `read:packages` | a replacement |
   | `extra` | `read:packages` and `repo:status` | too much access |
   | `broad` | `repo` | a parent scope instead of the spec's |

   And, under *Fine-grained tokens*, `fine` with no extra permissions. Copy each value when GitHub shows it; it is shown
   once. Check one: `curl -s -i -H "Authorization: Bearer $T" https://api.github.com/user | grep -i x-oauth-scopes`.

## Steps

As alice, on **Credentials**:

1. **Exact scopes.** Add `exact-1`.
   **Expect:** **Active**, **verified**, scopes `read:packages`, the expiry date, the account `<your github login>`.
2. **Too many scopes.** Add `extra`. **Expect:** **Rejected**: "granted scopes [read:packages, repo:status] differ from
   the spec [read:packages]". `exact-1` is unchanged.
3. **A broader parent scope.** Add `broad`.
   **Expect:** **Rejected**: granted scopes [repo] differ from the spec. (GitHub reports only the parent, so
   it cannot be told apart from a token with everything under it.)
4. **A fine-grained token.** Add `fine`.
   **Expect:** **Rejected**: "the provider cannot verify this credential's scopes and the spec does not allow that".
   Then turn on **Accept credentials the provider cannot verify** on the spec and add `fine` again.
   **Expect:** **Active**, **attested** (not verified). Turn the switch back off.
5. **A token GitHub refuses.** Add `ghp_0000000000000000000000000000000000ab`.
   **Expect:** **Rejected**: "the provider rejected the credential".
6. **Replace a value.** Add `exact-2`.
   **Expect:** `exact-2` is Active; `exact-1` becomes **Revoked**, "replaced by a newer value; revocation requested at
   the provider". Check at GitHub:

   ```
   curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: Bearer $EXACT1" https://api.github.com/user
   ```

   **Expect:** `401` (GitHub revoked it; the next check in Credroster would confirm). `$EXACT2` answers `200`.
7. **Revoke by hand.** Revoke `exact-2`.
   **Expect:** **Revoked**, "Revocation requested at the provider"; `$EXACT2` now answers `401`. GitHub's revocation API
   does not say whether the token existed, so Credroster reports that it *asked*.
8. **One account per provider.** Add a second spec `GitHub repo status` with scope `repo:status`. On account **B**
   create a classic token `b-status` with only `repo:status`. Make sure account A has an Active credential for **GitHub
   read packages** (add a fresh token if you revoked the last one), then add `b-status` for **GitHub repo status**.
   **Expect:** **Rejected**: "this credential belongs to a different github account than your existing credentials". Its
   scopes are right; the account is what is wrong. Replacing the *same* spec's value with a token from B is allowed (it
   replaces the old one), so adding a B token for **GitHub read packages** instead is accepted.
9. **Do not revoke replaced values.** Edit the spec, turn off **Revoke replaced values at GitHub**, add another good
   token, then another.
   **Expect:** the replaced token is Revoked "replaced by a newer value" with no provider note, and still answers `200`
   at GitHub. Turn the switch back on.
10. **A token that dies at GitHub.** Stop Credroster and start it with a one minute check interval:

    ```
    CREDROSTER_VALIDATION_INTERVAL=PT1M ./docs/testing/00-environment/run-credroster.sh
    ```

    Add a good token, then delete it at GitHub (Settings → Tokens → Delete).
    **Expect:** within a few minutes it becomes **Revoked** (**Expired** if its expiry has passed): "the provider
    rejected the credential".
11. **Scopes changed after adding.** Add a good token, then at GitHub edit it and tick `repo:status`.
    **Expect:** at the next check it becomes **Degraded** (scopes differ from the spec).
12. **Reveal and audit.** Reveal an Active credential; open **Audit and discovery → Audit log**.
    **Expect:** the reveal and each revocation are recorded with who did it.
13. **The instructions link.** On the spec's guide, follow the link to create a token.
    **Expect:** GitHub's classic token page with the note and the `read:packages` scope already ticked.
14. **GitHub Enterprise Server (optional).** Set **Base URL** to `https://<host>/api/v3`, and repeat steps 1 and 7 with
    tokens from that instance. **Expect:** the same results; the guide link points at your host.
15. **SAML SSO (optional).** For an organization that enforces SAML, a token that is not authorised for it still shows
    Active in Credroster (the check uses `/user`), as the [GitHub guide](../../guide/sources/github.md#organizations-with-saml-sso)
    says. Confirm that this is what you see.

## Cleanup

Delete the test tokens at GitHub (revoked ones are already dead), and revoke what is left in Credroster.
