# Development

How to build, run and test Credroster on your machine. For how the code is organised, see
[architecture](architecture.md).

## Tools

[mise](https://mise.jdx.dev) installs the toolchain listed in `mise.toml`: Java 25 (Temurin), Node 26, pnpm, and Go
(for the CLI). Run
commands through it so the right versions are used:

```
mise install
cd server && mise exec -- ./gradlew test
```

Docker is needed for the local services and for the tests (Testcontainers).

## Local services

`docs/dev/docker-compose.deps.yaml` runs what Credroster needs locally:

| Service | Address | Used for |
|---|---|---|
| Postgres | `localhost:5432`, user `postgres` / `postgres` | Credroster's data, in the `credroster` schema of database `postgres` |
| OpenBao | `http://localhost:8200`, token `root` | Credroster's secret store (KV v2 at `secret/`) |
| Keycloak | `http://localhost:8180`, admin `admin` / `admin` | Sign-in (see [Keycloak](../guide/setup/keycloak.md)) |

```
docker compose -f docs/dev/docker-compose.deps.yaml up -d postgres openbao keycloak
```

All services keep their data in Docker volumes, so it survives restarts. The manual test plans that need other
services start them from their own compose files: WireMock in `docs/testing/09-provider-api-key/`, Gitea in
`docs/testing/17-provider-gitea/`, Vault in `docs/testing/03-secret-store-vault/`.

### OpenBao

OpenBao runs as a real (not dev-mode) server with persistent storage. `docs/dev/openbao/start.sh` initialises it on first
start, enables KV v2 at `secret/`, creates a root token with the id `root` (`OPENBAO_DEV_ROOT_TOKEN` changes it), and
unseals it on every start. The unseal key is stored in the volume next to the data, which is fine for local use only.

To start with an empty OpenBao:

```
docker compose -f docs/dev/docker-compose.deps.yaml down openbao
docker volume rm credroster_openbao-data
docker compose -f docs/dev/docker-compose.deps.yaml up -d openbao
```

### Postgres

Flyway creates the `credroster` schema and runs the migrations in `server/src/main/resources/db/migration` on startup. To
start over with an empty database:

```
mise run db-reset
```

It asks before dropping the schema; `mise --yes run db-reset` skips the question. The next start of Credroster recreates
everything, including the default organization. Credential values already written to OpenBao are not removed.

### Keycloak

Set up the realm with one command:

```
CREDROSTER_SETUP_ADMIN_EMAIL=you@example.com mise run keycloak-setup
```

It asks which realm to set up, listing the existing ones and suggesting `credroster` (set `CREDROSTER_REALM` to skip the
question; without a terminal it is required). Then it creates or completes that realm, the `credroster` client, the groups
claim and the `credroster-admins` group, creates you as a user in that group (printing a generated password), and writes
the issuer, client id and client secret to `.env.local`. It only adds what is missing, so it is safe to run again and
against an existing realm. Settings such as `KEYCLOAK_URL`, `CREDROSTER_REALM` and `CREDROSTER_URL` are listed in
`.env.example` and at the top of `docs/dev/keycloak/setup.py`. Set `KEYCLOAK_URL` and `CREDROSTER_URL` to the addresses
your browser uses: Keycloak puts that address in the token's issuer, and Credroster's sign-in callback must match it.

To do it by hand, or for a Keycloak that is not yours, follow [Keycloak](../guide/setup/keycloak.md).

## Secrets and local settings

Micronaut reads configuration from environment variables; it does not read `.env` files. mise does: `mise.toml` loads
`.env.local` into every command it runs (`cd server && mise exec -- ./gradlew run`, `pnpm`, tasks). `.env.local` is not committed.

```
cp .env.example .env.local     # or let mise run keycloak-setup create it
```

`application-dev.yml` has no default client secret on purpose: without `OAUTH_CLIENT_SECRET`, the app stops at
startup. Do not put `MICRONAUT_ENVIRONMENTS` in `.env.local`, because the tests would pick it up too.

If you start the app from an IDE instead of through mise, give the run configuration the same variables.

## Run the app

```
cd server && mise exec -- ./gradlew run
```

Credroster listens on port 9091. `./gradlew run` uses the `dev` environment unless `MICRONAUT_ENVIRONMENTS` names
another one (`MICRONAUT_ENVIRONMENTS=prod` runs with the production settings, which then need the database user and
password). Only the `run` task does this; the tests, the jar and the image do not. The `dev` environment loads
`application-dev.yml`: the local database login, the Keycloak client, open management endpoints, Swagger UI at
`/swagger-ui`, and `credroster.sources.allow-private-hosts: true` so sources on your network can be probed.

Useful settings (environment variables):

| Variable | Default | Meaning |
|---|---|---|
| `OAUTH_ISSUER` | `http://localhost:8180/realms/credroster` | The Keycloak realm |
| `OAUTH_CLIENT_ID`, `OAUTH_CLIENT_SECRET` | `credroster`, none | The Keycloak client |
| `CREDROSTER_SECRET_STORE_PLATFORM_TYPE` + `CREDROSTER_SECRET_STORE_ADDRESS`/`TOKEN` | `bao`, `http://localhost:8200`, `root` (in `.env.example`) | Credroster's platform secret store — configured the same way as a deployment |
| `CREDROSTER_ADMIN_GROUPS` | `credroster-admins` | Identity provider groups or roles that make admins |
| `CREDROSTER_ADMINS` | | Emails that are always admins |
| `CREDROSTER_ORG_NAME`, `CREDROSTER_ORG_DOMAIN` | `Credroster`, any | The default organization's name and email domain, on first start only |

The full list, with comments, is in `server/src/main/resources/application.yml`.

## Work on the web app

The React app is in `web/`. Gradle builds it into the jar, but for quick changes run Vite:

```
cd web
mise exec -- pnpm install
mise exec -- pnpm dev
```

Vite serves `http://localhost:5173` and forwards API calls and sign-in redirects to the backend on port 9091
(`CREDROSTER_BACKEND` points it elsewhere; `CREDROSTER_DEV_HOSTS` lists other host names it answers to, comma separated).
Sign in through `http://localhost:9091` first if the redirect URI in Keycloak only lists that address.

`pnpm build`, `pnpm typecheck` and `pnpm test` work on their own too.

## Tests

```
cd server && mise exec -- ./gradlew test                 # Java and frontend tests
cd server && mise exec -- ./gradlew test -PskipFrontend  # Java only, without building the web app
cd web && mise exec -- pnpm test       # frontend only (Vitest)
```

The CLI and the CI integrations are in [credroster-cli](https://github.com/credroster/credroster-cli), with their own
tests and release steps. To try the CLI against a real server, start `DevServer` (below), sign in as alice, create a
token on **Tokens**, and run `go run ./cmd/credroster login --url http://127.0.0.1:18080` in that repository.

Java tests start a throwaway Postgres with Testcontainers and use an in-memory secret store, so they do not touch your
local services. Tests sign in by sending an `X-Test-User: email|group1,group2` header, which only exists on the test
classpath.

One test is a tool that only runs when asked:

- `DevServer` starts the whole app with seeded data and a fake source, without Keycloak:

  ```
  cd server && mise exec -- ./gradlew test --tests '*DevServer' -Ddevserver=20 -i
  ```

  It runs for the given number of minutes on `http://127.0.0.1:18080`. Sign in by opening
  `http://127.0.0.1:18080/__login?user=alice@example.com&next=/` (or `user=root@example.com|credroster-admins` for an
  admin).

## Manual testing

[`docs/testing/`](../testing/README.md) has one directory per scenario (sign-in, each secret store, each source, SCIM,
workload identity, leak response, offboarding), with setup, numbered steps and the result to expect. Scenarios that need
a cloud or another service include Terraform to create it with the right permissions.

## Where things are written down

- [`design.md`](design.md): what Credroster does, its data model and decisions.
- [`implementation.md`](implementation.md): what is built, what is not, and decisions made while building.
- [Architecture](architecture.md): how the code is organised.
- The [guide](../guide/concepts.md) for people running and using Credroster; the [index](../README.md) lists every page.
  A change that alters what people see or configure updates the guide page for it, and the
  [configuration reference](../guide/configuration.md) for a new setting.

`mise run docs-check` checks that every relative link and anchor in the Markdown resolves; CI runs it too.
