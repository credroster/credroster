# 18. Identities

Checks the one place for a service identity: creating it with the guided flow (and its first trust policy, both or
neither), what its page shows, the warnings that say what looks wrong, renaming, deactivating (there is no delete), and
that people and Credroster's own accounts do not appear among identities.

No cloud is needed: a spec backed by the WireMock stand-in is enough, and the trust is checked in
[14](../14-workload-identity-keycloak/README.md).

## Setup

1. [00-environment](../00-environment/README.md) is running and a secret store is chosen.
2. [09-provider-api-key](../09-provider-api-key/README.md) is set up (provider `local`, spec `Local API`, key
   `local-api`) and the stubs are loaded.
3. Sign in as `admin@example.com` (admin) in one window and `alice@example.com` in another.

## Steps

1. **One place for identities.** **People and workloads → Identities** (the old **Workloads** link is gone; open
   `/admin/workloads` in the address bar). **Expect:** the Identities page, empty or listing what you have ("No
   identities yet" with an explanation when empty). The old address redirects here.
2. **The guided flow.** **New identity**: name `api-deploy`, may read **Local API**, **Next**. Choose **GitHub
   Actions**, repository `example-org/api` (branch `main` is the default). **Create identity**. **Expect:** "api-deploy
   created", the first trust policy in place, a **snippet** to paste (a GitHub Actions workflow reading
   `/api/v1/credentials/local-api` with the job's own token as the bearer, with a Copy button), a yellow notice that
   `api-deploy` holds no credential for Local API yet, and a link **Open api-deploy**.
3. **It needs something before it is done.** Open `api-deploy`. **Expect:** a warning at the top: "Trust policy
   api-deploy may read Local API, but api-deploy holds no active credential for it, so a workload gets a 404." The list
   on **Identities** shows "1 warning" for it, and "1 trust policy" under **Can authenticate**.
4. **Credentials act as the identity.** On the **Credentials** tab, **Add credential**: Local API, value `good-id-1`.
   **Expect:** it goes **Active**; the warning disappears (refresh the page if it is still showing); the **Credentials**
   tab badge says 1. This is the same page a person sees, acting as the identity (the page has no title of its own).
5. **The Trust policies and Exchange tokens tabs.** Open each. **Expect:** under **Workloads** the policy `api-deploy`
   (issuer "GitHub Actions", claims `repository=example-org/api` and `ref=refs/heads/main`, May read Local API, "No
   limit", ACTIVE); under **Applications** the exchange tokens ("No tokens yet.").
6. **Another way to authenticate as it.** **Add trust policy**: name `api-web`, claims `repository=example-org/web`, May
   read Local API, Maximum token age `10`. There is no **Acts as** field: the identity is fixed. **Expect:** both
   policies are listed; `api-web` shows "10 min".
7. **A policy for a spec it holds nothing for.** Define a second spec `Other API` on the same provider (**Secrets →
   Specs**) and add it to `api-web`'s **May read** (**Edit**). **Expect:** a warning: "Trust policy api-web may read
   Other API, but api-deploy holds no active credential for it..." Remove it again.
8. **A credential nobody can read.** **Disable** both policies (Edit → Enabled off). **Expect:** a warning: "Nothing can
   read Local API: no enabled trust policy and no active exchange token covers it." Create an exchange token for Local
   API on the **Exchange tokens** tab (**Create token**, application `billing`). **Expect:** the warning goes away: a
   token counts as a way to read it. "1 token" appears under **Can authenticate** on the list. Enable the policies
   again.
9. **Used by.** Read the credential once as the workload would ([14](../14-workload-identity-keycloak/README.md) shows
   how; or read with the exchange token: `curl -s -H "Authorization: Bearer $TOKEN"
   http://localhost:9091/api/v1/credentials/local-api`). Open **Used by**. **Expect:** Local API with `billing` through
   "exchange token" and each trust policy through "workload identity" (ACTIVE, no expiry), with their reads.
10. **People are not identities.** Open **People and workloads → Users**.
    **Expect:** only people (admin and alice). `api-deploy` is not listed, and there is no "synthetic user" anywhere in the
    menu. The Add button says **Add a person**.
11. **Rename.** On `api-deploy`'s page, **Rename** to `api-prod`.
    **Expect:** the title and the list show the new name; **Audit and discovery → Audit log** records `USER_RENAMED`.
12. **Names are unique.** Create another identity `other` (guided flow, "Nothing yet" for trust), then rename it to
    `API-PROD`. **Expect:** refused: "An identity named API-PROD already exists." (names are compared without case).
    Creating a second identity called `api-prod` is refused the same way.
13. **No trust yet.** The `other` identity: its page shows it holds nothing and nothing can authenticate as it, with no
    warnings. On **Identities** it shows "none" under **Can authenticate**.
14. **Deactivate.** On `api-prod`'s page, **Deactivate** and read the confirmation: every read by a workload or exchange
    token acting as it is refused until you reactivate it. **Expect:** status DEACTIVATED; the page warns that its
    enabled policies are refused ("...is enabled, but api-prod is deactivated, so every read is refused."); a read with
    the exchange token from step 8 answers `401` (a token whose identity is off is not valid), and a workload read
    ([14](../14-workload-identity-keycloak/README.md)) answers `403`: "user is deactivated". **Reactivate**: the warning
    goes away and both work again.
15. **No delete.** Look for a delete on the identity's page and in the list.
    **Expect:** there is none. In the browser console on the page:

    ```
    fetch('/api/admin/identities/<id>', {method: 'DELETE', headers: {'X-Requested-With': 'fetch'}}).then(r => r.status)
    ```

    **Expect:** a `4xx` (no such route), and the identity is still listed.
16. **Both or neither.** In the browser console, create an identity with a trust policy that is not valid (no specific claim):

    ```
    fetch('/api/admin/identities', {method: 'POST', headers: {'Content-Type': 'application/json', 'X-Requested-With': 'fetch'},
      body: JSON.stringify({name: 'broken', trust: {issuer: 'https://token.actions.githubusercontent.com', audience: 'x',
      claims: {repository: '*'}, specIds: ['<the Local API spec id>'], enabled: true}})}).then(r => r.status)
    ```

    **Expect:** `400` ("This issuer is shared by everyone who uses it, so the policy must pin your account ..."), and
    `broken` is **not** in the Identities list: no half-created identity is left behind.
17. **The guided flow checks before it asks.** **New identity** with a GitHub trust but no repository (or a custom
    issuer with only `team=*`). **Expect:** it says what is missing ("Fill in the repository, as owner/name", "...at
    least one specific claim") and sends nothing. Going on without choosing any credential to read says "Choose at least
    one credential it may read".
18. **Other platforms.** Create identities with the **GitLab CI**, **Kubernetes** and **Another OIDC issuer** presets.
    **Expect:** each builds the claims you would expect (`project_path` and `ref`;
    `sub=system:serviceaccount:<namespace>:<account>`; your own claim lines) and shows its own snippet (`.gitlab-ci.yml`
    with `id_tokens`; a pod reading a projected token; a plain curl). Check the claims on the **Trust policies** tab.
19. **Credroster's own accounts are not identities.** After running [13-scim](../13-scim/README.md), look at **Users** and
    **Identities**.
    **Expect:** "Identity provider (SCIM)" is in neither list (it is an internal account, shown in the audit log as the actor).
20. **Audit.** **Audit and discovery → Audit log**. **Expect:** `IDENTITY_CREATED`, `TRUST_POLICY_CREATED`/`UPDATED`,
    `USER_RENAMED` and `USER_STATUS_CHANGED` for what you did, each with who did it.
21. **Only admins.** As alice (not an admin) open `/admin/identities`.
    **Expect:** the admins-only page, and in the console `fetch('/api/admin/identities').then(r => r.status)` is `403`.

## Cleanup

Deactivate the identities you made (they cannot be deleted), delete the trust policies and the exchange token, and
`./docs/testing/09-provider-api-key/reset.sh`.
