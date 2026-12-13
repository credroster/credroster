# Credroster

Self-hosted credential governance. Admins declare credential **specs** ("a GitHub token with `read:packages` only").
People add matching **credentials**, which are checked against the **source** (GitHub, GitLab, Gitea, Forgejo, API keys)
and stored in a secret store. Applications and workloads read them from `GET /api/v1/credentials/{spec-key}`. Start
with [docs/README.md](docs/README.md) and [concepts](docs/guide/concepts.md).

## Layout

| Path | What |
|---|---|
| `server/` | Micronaut service (Java 25, Gradle). Packages under `server/src/main/java/dev/credroster/`, one per area (`credential`, `source`, `secretstore`, `workload`, `audit`, `notification`, `review`, `scim`, ...). `web/api` is the browser API, `adminapi` the versioned admin API. |
| `server/src/main/resources/db/migration/` | Flyway migrations, `V<n>__<name>.sql`. Add a new one; never edit an applied one. |
| `web/` | React 19 + TypeScript + Mantine 9 app (Vite, pnpm). Gradle builds it into the server jar. |
| `docs/guide/` | For people running and using Credroster: setup, sources, tasks, concepts, configuration, APIs. |
| `docs/roadmap.md` | What is built and what is next; the one place that tracks status. |
| `docs/develop/` | Architecture, development, design (data model and decisions), implementation map. |
| `docs/testing/` | Manual test plans, one directory per feature. |
| `docs/dev/` | Local services (compose), Keycloak setup, the docs link checker. |

Other repositories in the `credroster` GitHub organization: `credroster-cli` (the CLI, and the CI integrations' source
and tests), `credroster-action` and `credroster-buildkite-plugin` (release copies of those integrations), and
`terraform-provider-credroster`.

## Commands

Run tools through mise (it installs Java 25, Node 26 and pnpm, and loads `.env.local`).

```
mise install
docker compose -f docs/dev/docker-compose.deps.yaml up -d postgres openbao keycloak
CREDROSTER_SETUP_ADMIN_EMAIL=you@example.com mise run keycloak-setup   # writes .env.local
cd server && mise exec -- ./gradlew run    # http://localhost:9091, with the dev profile

cd server && mise exec -- ./gradlew test                 # Java and frontend tests (needs Docker: Testcontainers)
cd server && mise exec -- ./gradlew test -PskipFrontend  # Java only
cd server && mise exec -- ./gradlew test --tests '*SpecEditingTest'
cd web && mise exec -- pnpm test        # Vitest
cd web && mise exec -- pnpm typecheck
mise run docs-check                     # every relative link and anchor in the Markdown resolves
mise run lint                           # Checkstyle, oxlint and Prettier (docs/develop/code-style.md)
mise run format                         # Prettier rewrites the web app
mise run db-reset                       # drop the local credroster schema
```

A full `./gradlew test` takes about two and a half minutes; run it in the background. Java tests sign in with an
`X-Test-User: email|group1,group2` header (test classpath only). `docs/develop/development.md` has the rest, including
the seeded `DevServer`.

## Rules

- **No shipped secrets or admins.** Secrets (the OIDC client secret, store tokens)
  and bootstrap admins have no defaults in `application.yml`; keep it that way. `application-dev.yml` is for local
  development only.
- **No "acme" or other made-up company names outside tests.** Use `example.com`, `example-org/api`, `Example`.
- **"Source" means the service a credential belongs to** (GitHub, an API key service). A Terraform provider is still a
  "provider". Do not mass-rename words across the docs; an earlier provider→source rename broke Terraform wording.
- **Outbound calls go through `OutboundUrlGuard`/`SourceHttp`** (no private hosts, no redirects). Never follow a URL from
  a token or setting without it.
- **Every action is an `AuditAction`.** A new action also goes in the catalogue in `docs/guide/tasks/audit.md`;
  `AuditCatalogueTest` fails if they differ.
- **The versioned admin API (`/api/v1/admin`) is a contract** for the Terraform provider: add fields, do not change or
  remove them. The browser API (`/api/...`) is private to the web app.
- **Web app conventions:** list pages with the main action top right (`PageHeader`), every form in a modal
  (`FormModal`), destructive actions confirmed (`ConfirmModal`). API types in `web/src/api/` mirror the server DTOs.

## Docs

- A change people can see or configure updates its guide page in `docs/guide/`, and a new setting goes in
  `docs/guide/configuration.md`. Status changes go in `docs/roadmap.md` (and `docs/develop/implementation.md`
  for the code map); other docs link to the roadmap rather than restating status.
- Style: plain, short sentences; tables for settings and states; say what is not built or not verified.
- Run `mise run docs-check` after moving or renaming a page; CI runs it too.

## Git and pull requests

- The repository is `credroster/credroster` on GitHub; use the `gh` CLI for pull requests.
- Work on a branch off `main` (short names, for example `audit-export`). Commit subjects are imperative ("Add ...",
  "Fix ..."), with a body that says what changed and why.
- Pushing to `main` builds and publishes the image `ghcr.io/credroster/credroster` (`.github/workflows/`).
