# 17. Provider: Gitea

Checks Gitea access tokens: that Credroster can tell a token works and whose it is, that it is always **attested** (Gitea
cannot report scopes or expiry), that a valid token without the `read:user` scope still counts but has no account, the
"one account per provider" rule, a token deleted in Gitea being noticed, and that **revoking leaves the token alive at
Gitea** and says so (a Gitea token cannot delete itself).

Terraform creates the tokens with the scopes you want for two users, in the Gitea from this folder's compose file.

## Setup

1. [00-environment](../00-environment/README.md) is running and a secret store is chosen.
2. Start Gitea and create the two users (alice, an admin, and bob; password `Passw0rd!x`):

   ```
   docker compose -f docs/testing/17-provider-gitea/docker-compose.yaml up -d
   ./docs/testing/17-provider-gitea/setup-users.sh
   ```

3. Create the tokens:

   ```
   cd docs/testing/17-provider-gitea/terraform
   terraform init
   terraform apply                          # another Gitea: -var base_url=https://gitea.example.com
   terraform output -json tokens | jq -r .alice_full
   ```

   | Output | Owner | Scopes | Used for |
   |---|---|---|---|
   | `alice_full` | alice | `all` | the good token |
   | `alice_full_two` | alice | `all` | a replacement |
   | `alice_read_user` | alice | `read:user` | the smallest token Credroster can identify |
   | `alice_repo_only` | alice | `read:repository` | valid, but its account cannot be read |
   | `bob` | bob | `all` | another account |

4. **Secrets → Sources → Gitea → Configure**: Base URL `http://localhost:3000` (`http` and a local address are allowed
   because the dev environment sets `credroster.providers.allow-private-hosts`).
5. **Secrets → Specs → Add a spec**: name `Gitea token`, provider Gitea, instructions "Create a token with only
   `read:repository`". Key: `gitea-token`. Add a second spec `Gitea other` the same way.

## Steps

As the Keycloak user `alice@example.com` (a Credroster person, not the Gitea user), on **Credentials**:

1. **The spec has no scopes.** Open the spec form (**Secrets → Specs**, Gitea).
   **Expect:** no scope picker and no "Accept credentials the provider cannot verify" switch: Gitea cannot report either,
   and the spec always accepts attested credentials.
2. **A good token.** Add `alice_full` for **Gitea token**. **Expect:** **Active**, **attested** (not verified), no
   scopes shown, no expiry, account `user 1` (Gitea's numeric id for alice). Check it yourself:

   ```
   curl -s -H "Authorization: token $ALICE_FULL" http://localhost:3000/api/v1/user | jq '{id, login}'
   ```

3. **Reveal and audit.** Reveal the credential; **Audit and discovery → Audit log** records it.
4. **A token without `read:user`.** Add `alice_repo_only` for **Gitea other**.
   **Expect:** **Active**, attested, **no account** shown. Check:

   ```
   curl -s -H "Authorization: token $ALICE_REPO_ONLY" http://localhost:3000/api/v1/user
   ```

   **Expect:** `403` "token does not have at least one of required scope(s): [read:user]": Gitea says the token is valid
   but it may not read the user.
5. **The smallest identifiable token.** Replace it with `alice_read_user`.
   **Expect:** **Active**, account `user 1`; the previous value is **Revoked**, "replaced by a newer value" (and no
   mention of revoking at Gitea).
6. **Another account is refused.** Add `bob` for **Gitea other**.
   **Expect:** **Rejected**: "this credential belongs to a different gitea account than your existing credentials" (it is
   Gitea user 2).
7. **A token Gitea refuses.** Add `0000000000000000000000000000000000000000`.
   **Expect:** **Rejected**: "the provider rejected the credential".
8. **A replacement.** Add `alice_full_two` for **Gitea token**.
   **Expect:** Active; `alice_full` is Revoked "replaced by a newer value". At Gitea it **still works**:

   ```
   curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: token $ALICE_FULL" http://localhost:3000/api/v1/user
   ```

   **Expect:** `200`. Credroster cannot revoke it (see step 10).
9. **A token deleted in Gitea.** Stop Credroster and start it with a one minute check interval:

   ```
   CREDROSTER_VALIDATION_INTERVAL=PT1M ./docs/testing/00-environment/run-credroster.sh
   ```

   Then delete the token in Gitea (as alice: *Settings → Applications*, delete `credroster-test-full-two`, or
   `curl -u 'alice:Passw0rd!x' -X DELETE http://localhost:3000/api/v1/users/alice/tokens/credroster-test-full-two`).
   **Expect:** within a few minutes the credential becomes **Revoked** ("the provider rejected the credential").
10. **Revoking does not reach Gitea.** Add `alice_full` again (recreate it with
    `terraform apply -replace='gitea_token.alice["full"]'`), then revoke it in Credroster.
    **Expect:** **Revoked**, with "The provider cannot be asked to revoke it: revoke it there yourself." The token **still
    answers `200`** at Gitea. Delete it there by hand.
11. **Offboarding lists it.** As admin offboard alice's Credroster user with a Gitea credential still active.
    **Expect:** the report lists the Gitea credential under **Revoke these at the provider** (with `user 1` when known).
    Delete the token in Gitea, as the report says.
12. **Base URL forms.** Set the provider's Base URL to `http://localhost:3000/api/v1`, then `http://localhost:3000/`,
    and add a token each time. **Expect:** all three work (`/api/v1` is added when missing).
13. **Wrong or unreachable address.** Set `http://localhost:3999` and add `alice_full`. **Expect:** stays **Pending**,
    "not checked yet: Gitea could not be reached", retried every 15 minutes. Set it back; it resolves on a retry.
14. **Gitea refuses Credroster.** Put something in front of Gitea that answers 403 (or point the Base URL at a service that
    does) and add a token.
    **Expect:** stays **Pending**, "not checked yet: Gitea answered 403": a 403 that is not about scopes says nothing
    about the token, so Credroster does not judge it.
15. **The instructions link.** On the spec's guide, follow the link. **Expect:** your Gitea's *Settings → Applications*
    page (`/user/settings/applications`). Gitea cannot prefill scopes, so the instructions you wrote are what tells the
    engineer which to tick.

## Cleanup

```
cd docs/testing/17-provider-gitea/terraform && terraform destroy
```

Revoke the credentials in Credroster and delete the spec. `docker compose -f
docs/testing/17-provider-gitea/docker-compose.yaml stop` stops Gitea (its data stays in the `credroster-test-gitea_data`
volume; `down -v` removes it).
