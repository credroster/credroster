# Credroster documentation

- **[Guide](#guide):** for people running and using Credroster.
- **[Develop](#develop):** for people working on Credroster's code.
- **[Roadmap](roadmap.md):** what is built and what is next.

Manual test plans, one per feature, are in [`testing/`](testing/README.md). The local development services (the
compose file, OpenBao and Keycloak setup) and the docs link checker are in [`dev/`](dev/).

## Guide

Start with [concepts](guide/concepts.md): organizations, specs, credentials and their states, identities, and how
applications read credentials. The [threat model](guide/threat-model.md) says what Credroster holds, who can read what,
and what an attacker gets from each part of a deployment.

### Set up

- [Deployment](guide/setup/deployment.md): the container image, configuration, health checks, and Postgres/OpenBao
  backup and restore.
- [Configuration reference](guide/configuration.md): every setting and environment variable.
- [Keycloak](guide/setup/keycloak.md): the realm, the client for Credroster, and the admin group.
- [Secret stores](guide/setup/secret-stores.md): Credroster's own store, and where each organization's values are kept
  (OpenBao, HashiCorp Vault, AWS, Azure, Google).
- [SCIM provisioning](guide/setup/scim.md): let the identity provider add people and offboard them when they leave.
- [Keycloak: send SCIM to Credroster](guide/setup/keycloak-scim.md): the community extensions that make Keycloak
  provision users.

### Sources

- [How validation works](guide/sources/README.md): what Credroster checks, and what verified and attested mean.
- [GitHub](guide/sources/github.md): classic personal access tokens (verified), GitHub Enterprise.
- [GitLab](guide/sources/gitlab.md): personal, project and group access tokens (verified), self-managed GitLab.
- [Gitea](guide/sources/gitea.md): access tokens (attested; cannot revoke at Gitea).
- [Forgejo](guide/sources/forgejo.md): access tokens (verified on a recent Forgejo; cannot revoke at Forgejo).
- [Buildkite](guide/sources/buildkite.md): API access tokens (verified; revokes at Buildkite).
- [OpenBao and HashiCorp Vault](guide/sources/openbao-vault.md): tokens, checked against their policies (verified;
  revokes at the server).
- [Pocket ID](guide/sources/pocket-id.md): API keys, Pocket ID 3.0 or later (verified when a key is its account's
  only one; cannot revoke at Pocket ID).
- [Atlassian](guide/sources/atlassian.md): Jira and Confluence Cloud API tokens (attested; cannot revoke at
  Atlassian).
- [Static secrets](guide/sources/static.md): secrets no service can check, stored and served without a check.
- [API key sources](guide/sources/api-key.md): one per service (OpenAI, Datadog, an internal API...), checked with a
  probe URL; 25 presets.

### Day to day

- [Reading credentials from a terminal or a pipeline](guide/tasks/cli.md): the `credroster` CLI, with an exchange token
  or a CI job's or pod's own OIDC token: run a program with its credentials as environment variables.
- [Reading credentials in CI](guide/tasks/ci.md): the GitHub Action (GitHub, Forgejo, Gitea), the Buildkite plugin
  and the GitLab template, with the job's OIDC token.
- [Workload identity](guide/tasks/workload-identity.md): identities, trust policies and issuers, so CI jobs, pods and
  agents read credentials with their own identity token.
- [Teams and shared credentials](guide/tasks/teams.md): teams from your identity provider's groups or SCIM, credentials
  a team owns, team admins, and reading them from the CLI.
- [Offboarding](guide/tasks/offboarding.md): when someone leaves, revoke everything they hold and see what needs a new
  owner.
- [Responding to a leak](guide/tasks/leaks.md): paste a leaked value to see whose it is and what uses it, then revoke
  and replace it.
- [Notifications](guide/tasks/notifications.md): owner emails, admin notices and email channels.
- [Access reviews](guide/tasks/access-reviews.md): owners confirm or revoke what they hold, kept as evidence.
- [The audit log](guide/tasks/audit.md): what is recorded, export, SIEM streaming and retention.

### Reference

- [APIs](guide/api.md): reading credentials, the admin API for automation, SCIM.
- [Threat model](guide/threat-model.md): assets, callers, what each part gives an attacker, and the known gaps.
- [Configuration reference](guide/configuration.md).

## Develop

- [Development](develop/development.md): local services, running the app, tests.
- [Architecture](develop/architecture.md): how the service and the web app are structured.
- [Design](develop/design.md): goals, the data model and the decisions behind it.
- [Implementation](develop/implementation.md): what is built, mapped to the code, and decisions made while building.
- [Code style](develop/code-style.md): how code is written here, and the checks that hold it there.
