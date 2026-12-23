# Roadmap

What is built and what is next. Credroster is an early, working product for one organization per installation.

## Built

| Area | What |
|---|---|
| Specs and credentials | Admins declare specs; people add matching credentials, checked with the source when added and every few hours. |
| Sources | GitHub (classic tokens), GitLab, Gitea, Forgejo, Cloudflare, Buildkite, OpenBao and HashiCorp Vault tokens, Pocket ID 3 API keys, Atlassian Cloud API tokens, static secrets (stored without a check), and API key sources (25 presets). Buildkite, OpenBao, Vault, Pocket ID and Atlassian are unit-tested against their documented APIs, not yet tried against real services. See [sources](guide/sources/README.md). |
| Secret stores | Credroster's own store, OpenBao, HashiCorp Vault, AWS Secrets Manager, Azure Key Vault, Google Secret Manager. Azure and Google are not yet tried against a real vault or project. |
| Reading credentials | Exchange tokens, and workload identity: CI jobs, pods and agents read with their own OIDC token. GitHub Actions, gitlab.com and Buildkite are built-in issuers; the Buildkite one is not yet tried against a real agent. |
| CLI | `login` (in the browser or with a token), `ls`, `get`, `env`, `run`, `inject`, with log masking in CI. Releases are signed and have build provenance. In [credroster-cli](https://github.com/credroster/credroster-cli). |
| CI integrations | The GitHub Action, the Buildkite plugin and the GitLab template. Tested against stand-ins only, not yet on real runners. |
| Offboarding and leaks | Who depends on what, revoke at the source, one-action offboarding, ending a person's sessions, SCIM, leak response. |
| Teams | Teams from the identity provider's groups (or a claim of your own) and SCIM groups; shared credentials that team admins manage and members read, in the app and the CLI. See [teams](guide/tasks/teams.md). |
| Governance | Notifications, access reviews, the audit log with export, SIEM streaming and retention. |
| Automation | The versioned admin API and the [Terraform provider](https://registry.terraform.io/providers/credroster/credroster/latest), on the Terraform Registry with signed releases. |
| Deployment | The container image (signed, with build provenance and an SBOM), health checks, backup and restore guidance. One instance. |
| Security | A published [threat model](guide/threat-model.md); security response headers; tokens, keys and sessions stored only as hashes; value fingerprints keyed outside the database; outbound calls limited to allowed addresses. |

## Next

- **Short-lived credentials:** a GitHub App source that mints an installation token per read, so nothing long-lived is
  stored.
- **Teams, next steps:** identities owned by a team and managed by its team admins; offboarding and access reviews
  that cover shared credentials; notifications to team admins; moving a person's credential to a team when two people
  hold one source account (accepted and flagged to admins until then).
- **Deployment:** a Helm chart, running several instances, and caching on the machine API so a short outage does not
  fail deploys.
- **CI:** trying the integrations on real runners, and checking the CLI's signature in the Buildkite plugin and GitLab
  template (they check its SHA-256 today).

## Soon

- **Application-only secrets:** specs whose values only applications can read, never people, and admin approval before
  a token for a sensitive spec.
- **Hardening:** rate limits on the machine API and sign-in, a tamper-evident audit log, and an independent security
  review. The [threat model](guide/threat-model.md) lists these gaps and what to do meanwhile.
- **Evidence reports:** least privilege, rotation age, offboarding history and review outcomes, ready for auditors.

## Later

- **Automatic leak reports:** a GitHub secret scanning partner endpoint, so tokens found in public code are reported
  and traced at once.
- **Credentials for AI agents:** an MCP server so agents request the credentials their identity allows, with optional
  human approval.
- **Live checks for more services:** Azure Key Vault and Google Secret Manager tried against real accounts, and more
  presets.

## Not planned for now

- Discovering tokens created outside Credroster.
- Fine-grained GitHub tokens: GitHub does not report their permissions to the token itself.
