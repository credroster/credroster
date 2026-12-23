# Manual testing

One directory per test scenario. Each has a `README.md` with the goal, what you need, how to set it up, numbered steps
with the result to expect, and how to clean up. Where a cloud or another service can be prepared with code, the
directory has a `terraform/` folder that creates the resources and permissions the
scenario needs and prints the values to paste into Credroster.

Nothing here runs automatically. The automated tests are `cd server && mise exec -- ./gradlew test`; these scenarios
cover what those cannot: real clouds, real providers, a real browser, and how the pieces behave together.

## Start here

1. Do [00-environment](00-environment/README.md) once: it starts the local services and Credroster.
2. Pick the scenarios you want. They are independent unless a README says otherwise.

| Scenario | What it covers | Needs | Terraform |
|---|---|---|---|
| [00-environment](00-environment/) | Local services, Keycloak, running Credroster, resetting | Docker, mise | |
| [01-sign-in-and-admin](01-sign-in-and-admin/) | Sign in with Keycloak, admin groups, email domain, roles | 00 | |
| [02-secret-store-openbao](02-secret-store-openbao/) | OpenBao as the secret store: token and AppRole sign-in | 00 | yes (vault provider) |
| [03-secret-store-vault](03-secret-store-vault/) | HashiCorp Vault as the secret store | 00 | yes (vault provider) |
| [04-secret-store-aws](04-secret-store-aws/) | AWS Secrets Manager: access key, default chain, assumed role, KMS | AWS account | yes |
| [05-secret-store-azure](05-secret-store-azure/) | Azure Key Vault: client secret, purge | Azure subscription | yes |
| [06-secret-store-gcp](06-secret-store-gcp/) | Google Secret Manager: service account key | GCP project | yes |
| [07-provider-github](07-provider-github/) | GitHub tokens: scopes, fine-grained, replace, revoke | GitHub account | no (tokens cannot be created by API) |
| [08-provider-gitlab](08-provider-gitlab/) | GitLab tokens: scopes, replace, revoke | GitLab account | yes |
| [09-provider-api-key](09-provider-api-key/) | API key providers against a local stand-in service | 00 | no (WireMock stubs) |
| [10-exchange-tokens](10-exchange-tokens/) | Exchange tokens (for applications without a platform identity) and the machine API | 00, 09 | |
| [11-dependency-map-and-offboarding](11-dependency-map-and-offboarding/) | Who depends on a credential, offboarding a person | 00, 09, 10 | |
| [12-leak-response](12-leak-response/) | Find a leaked value, revoke it | 00, 09, 10 | |
| [13-scim](13-scim/) | SCIM provisioning as an identity provider sends it | 00 | |
| [14-workload-identity-keycloak](14-workload-identity-keycloak/) | Workload identity with a local OIDC issuer: reading with the platform token, every refusal | 00 | yes (keycloak provider) |
| [15-workload-identity-github-actions](15-workload-identity-github-actions/) | Workload identity from a real GitHub Actions job | GitHub, a public Credroster URL | yes (github provider) |
| [16-security-regressions](16-security-regressions/) | The fixes from the security and performance review | 00, 09, 13, 14 | |
| [17-provider-gitea](17-provider-gitea/) | Gitea tokens: always attested, account tracking, revoking is left to you | Docker (its own compose Gitea) | yes (gitea provider) |
| [18-identities](18-identities/) | Identities: the guided flow, trust and tokens, warnings, rename, deactivate | 00, 09 | |
| [19-notifications](19-notifications/) | Owner emails, admin notices, email channels, expiry, failures | 00, 09 | |
| [20-access-reviews](20-access-reviews/) | Start, answer, answer for others, deadline revoke and flag, cancel | 00, 09 | |
| [21-audit-export](21-audit-export/) | Audit filters and exports, a read-only key, HTTP and syslog streams, retention | 00 | |
| [22-cli](22-cli/) | The `credroster` CLI: login, ls, get, env, run, refusals | 00, 09, 10, Go | |
| [23-teams](23-teams/) | Teams from Keycloak groups, team admins, shared credentials in the app and the CLI, End sessions | 00, 09, 22, Go | |

## Conventions

- **Credroster** is at `http://localhost:9091` unless a README says otherwise. Scripts read `CREDROSTER` to change that.
- Steps say **section → page** for the web app's navigation (for example **Secrets → Secret store**), and show `curl`
  for the machine and SCIM APIs. Admin actions are done in the web app (the admin API at `/api/v1/admin` needs an admin
  API key, which most scenarios do not create). Calls from the browser console that change something need the header
  `X-Requested-With` (any value), or they answer "cross-site request refused".
- Each step ends with **Expect:** the result that means it passed. Anything else is a finding: note the step number,
  what you did and what you saw.
- Use throwaway accounts, projects and subscriptions. Terraform state files contain the secrets it creates, so they
  stay on your machine (the `.gitignore` here keeps them out of git). Run `terraform destroy` when a scenario is done:
  most clouds bill for what is left.
- Terraform modules are validated with `terraform validate`, but only run against the real services by you.

## Recording results

Copy this into your notes per scenario:

```
Scenario: 04-secret-store-aws      Date:        Commit:
Step  Result (pass / fail / skipped)  Notes
1     
```
