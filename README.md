# Credroster

Credroster keeps the credentials your engineers and applications use (personal access tokens, API keys) in a secret
store, makes sure each one matches what it is for, and hands them to applications on request.

- **Specs:** admins declare which credentials exist and what each may do, for example "a GitHub token with
  `read:packages` only".
- **Guided creation:** people follow a source-specific guide to create a matching credential and paste it in.
- **Validation:** Credroster checks every credential with its source (GitHub, GitLab, Gitea, Forgejo, or any API that
  takes a key) when it is added and again every few hours, and flags ones that were revoked, expired or have the wrong
  permissions.
- **Secret storage:** values live in a secret store, never in Credroster's database: Credroster's own store, OpenBao,
  HashiCorp Vault, AWS Secrets Manager, Azure Key Vault or Google Secret Manager.
- **Reading credentials:** applications read `GET /api/v1/credentials/{spec-key}` with a scoped, expiring exchange
  token, and CI jobs, pods and agents with their own OIDC token, so nothing is stored with them.
- **Offboarding and leak response:** see everything a person or a leaked value touches and what reads it, then revoke
  it in Credroster and at the source in one action, by hand or automatically over SCIM.
- **Governance:** notifications, access reviews, and an audit log of every action and every read, with export, SIEM
  streaming and retention.

## Repository layout

| Directory | What it is |
|---|---|
| [`server/`](server/) | The Micronaut service and its API. Gradle builds the web app into its jar. |
| [`web/`](web/) | The React web app (Vite, pnpm). |
| [`docs/`](docs/README.md) | The guide for running and using Credroster, the developer documents and the roadmap. |
| [`docs/testing/`](docs/testing/README.md) | Manual test plans, one directory per feature. |
| [`docs/dev/`](docs/dev/) | Local development environment: the dependency compose file, OpenBao and Keycloak setup. |

Related repositories:

| Repository | What it is |
|---|---|
| [`credroster-cli`](https://github.com/credroster/credroster-cli) | The `credroster` command line (Go), and the CI integrations' source and tests. |
| [`credroster-action`](https://github.com/credroster/credroster-action) | The GitHub Action. |
| [`credroster-buildkite-plugin`](https://github.com/credroster/credroster-buildkite-plugin) | The Buildkite plugin. |
| [`terraform-provider-credroster`](https://github.com/credroster/terraform-provider-credroster) | The Terraform provider. |

## Documentation

Start at [docs/](docs/README.md): the [guide](docs/README.md#guide) for running and using Credroster, and the
[developer](docs/README.md#develop) documents. The website is [credroster.dev](https://credroster.dev).

## Status

An early, working product for one organization per installation. What is built and what is next is in the
[roadmap](docs/roadmap.md).

Quick start for development:

```
mise install
docker compose -f docs/dev/docker-compose.deps.yaml up -d postgres openbao keycloak
CREDROSTER_SETUP_ADMIN_EMAIL=you@example.com mise run keycloak-setup   # realm, client, admin; writes .env.local
cd server && mise exec -- ./gradlew run
```

Then open <http://localhost:9091> and sign in with the user and password the setup printed. Details are in
[development](docs/develop/development.md).

## Security

Report vulnerabilities privately: see [SECURITY.md](SECURITY.md).

## License

Credroster is licensed under the [GNU Affero General Public License v3.0](LICENSE). The CLI, the CI integrations and the
Terraform provider are under the Apache License 2.0, in their own repositories.
