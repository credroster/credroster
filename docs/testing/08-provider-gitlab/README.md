# 08. Provider: GitLab

Checks GitLab tokens against specs: exact scopes, extra scopes, a refused token, replacing a value (the old token is
revoked at GitLab), revoking, the "one account per provider" rule, and a later check noticing a token that died.

Terraform creates a private project with four project access tokens, so you do not have to click through GitLab for
each one. Project tokens are accepted by Credroster like personal ones; note each project token is its own GitLab bot
user, which matters for step 7.

## You need

- A GitLab.com account (or a self-managed GitLab you administer) and a **personal access token of yours with the `api`
  scope**, for Terraform only. Create it at *Preferences → Access tokens*.
- Creating project access tokens needs a paid GitLab.com tier or a self-managed GitLab (free GitLab.com accounts may not
  create them; then `terraform apply` fails on the tokens and you must make personal tokens by hand, see the end).

## Setup

1. [00-environment](../00-environment/README.md) is running.
2. Create the project and tokens:

   ```
   cd docs/testing/08-provider-gitlab/terraform
   export TF_VAR_gitlab_token=<your api token>
   terraform init
   terraform apply                           # self-managed: -var base_url=https://<host>/api/v4/
   terraform output token_scopes
   terraform output -json tokens | jq -r .exact       # the token to paste for "exact"
   ```

   | Token | Scopes | Used for |
   |---|---|---|
   | `exact` | `read_api` | the good token |
   | `exact_two` | `read_api` | a replacement for it |
   | `extra_scope` | `read_api`, `read_repository` | too much access |
   | `wrong_scope` | `read_repository` | a different spec's scopes |

3. In Credroster: **Secrets → Sources → GitLab → Configure**. Leave **Base URL** empty for GitLab.com, or
   `https://<host>/api/v4` for self-managed.
4. **Secrets → Specs → Add a spec**: name `GitLab read API`, provider GitLab, scopes `read_api`. Leave **Revoke replaced
   values at GitLab** on. Key: `gitlab-read-api`.

## Steps

As alice, on **Credentials**:

1. **Exact scopes.** Add the `exact` token for GitLab read API.
   **Expect:** **Active**, **verified** (not attested), with the scopes `read_api`, the token's expiry (a date a week
   away, shown as midnight UTC) and the account `user <number>`.
2. **Check it yourself.**

   ```
   curl -s -H "PRIVATE-TOKEN: $EXACT" https://gitlab.com/api/v4/personal_access_tokens/self | jq '{scopes, active, revoked, expires_at, user_id}'
   ```

   **Expect:** the same scopes, expiry and user id Credroster shows.
3. **Too many scopes.** Add `extra_scope`.
   **Expect:** **Rejected**: "granted scopes [read_api, read_repository] differ from the spec [read_api]". The value is not
   kept. The `exact` credential is unchanged.
4. **A token GitLab refuses.** Add `glpat-not-a-real-token`.
   **Expect:** **Rejected**: "the provider rejected the credential".
5. **Replace a value.** Add `exact_two`.
   **Expect:** `exact_two` is **Active** (a different bot user than `exact`: replacing a spec's value from another
   account is allowed). `exact` becomes **Revoked**, "replaced by a newer value; ...". Check at GitLab:

   ```
   curl -s -o /dev/null -w '%{http_code}\n' -H "PRIVATE-TOKEN: $EXACT" https://gitlab.com/api/v4/personal_access_tokens/self
   ```

   **Expect:** `401`: GitLab revoked the old token. `exact_two` still answers `200`.
6. **Revoke by hand.** Revoke `exact_two`.
   **Expect:** **Revoked**, "Also revoked at the provider"; the same `curl` with `$EXACT_TWO` now answers `401`.
7. **One account per provider.** Recreate a good token and add it, then add a token of another bot user for another spec:

   ```
   terraform apply -replace='gitlab_project_access_token.token["exact"]'
   terraform output -json tokens | jq -r .exact
   ```

   Add that to GitLab read API (Active). Add a second spec `GitLab read repository` with scope `read_repository`, then
   add `wrong_scope` to it.
   **Expect:** **Rejected**: "this credential belongs to a different gitlab account than your existing credentials"
   (its scopes match, but it is another GitLab user). The rule is what is being tested.
8. **Do not revoke replaced values.** Edit **GitLab read API** and turn off **Revoke replaced values at GitLab**. Create
   another token (`terraform apply -replace='gitlab_project_access_token.token["exact_two"]'`), add it.
   **Expect:** the old one is Revoked "replaced by a newer value" with **no** mention of the provider, and its token still
   answers `200` at GitLab. Turn the switch back on.
9. **A token that dies at GitLab.** Stop Credroster and start it with a one minute check interval:

   ```
   CREDROSTER_VALIDATION_INTERVAL=PT1M ./docs/testing/00-environment/run-credroster.sh
   ```

   Then remove the token at GitLab (`terraform destroy -target='gitlab_project_access_token.token["exact_two"]'`).
   **Expect:** within a few minutes the credential becomes **Revoked** ("the provider rejected the credential").
10. **Wrong base URL.** Set the provider's **Base URL** to `https://gitlab.example.invalid/api/v4` and add a token.
    **Expect:** stays **Pending**, "not checked yet: ..." (it cannot be reached), retried every 15 minutes. Clear the URL;
    it resolves on a later retry.
11. **The instructions link.** On the spec, open the guide link for engineers.
    **Expect:** GitLab's new personal token page with the name and `read_api` scope already filled in.

## Without paid project tokens

Create personal access tokens by hand at *Preferences → Access tokens* with exactly the scopes in the table above. They
all belong to your one GitLab user, so step 7 will pass instead of being rejected: its expected result changes to
**Active** for `wrong_scope`.

## Cleanup

```
cd docs/testing/08-provider-gitlab/terraform && terraform destroy
```

Revoke or delete the credentials in Credroster, and remove your Terraform token if you will not use it again.
