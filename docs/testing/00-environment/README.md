# 00. Environment

Gets Credroster and the services every scenario needs running on your machine.

## You need

| Tool | Used for | Check |
|---|---|---|
| Docker with Compose | Postgres, OpenBao, Keycloak, WireMock | `docker compose version` |
| [mise](https://mise.jdx.dev) | Java 25, Node 26, pnpm, and `.env.local` | `mise --version` (or `~/.local/bin/mise`) |
| `curl`, `jq`, `python3` | The examples in the scenarios | `jq --version` |
| Terraform 1.6 or later | The scenarios that have a `terraform/` folder | `terraform version` |

Cloud CLIs (`aws`, `az`, `gcloud`) are only needed for the matching scenario, to log in and to look at the result.

## Start the services

From the repository root:

```
docker compose -f docs/dev/docker-compose.deps.yaml up -d postgres openbao keycloak
docker compose -f docs/testing/09-provider-api-key/docker-compose.yaml up -d   # WireMock
```

| Service | Address | Login |
|---|---|---|
| Postgres | `localhost:5432` | `postgres` / `postgres`, database `postgres`, schema `credroster` |
| OpenBao | `http://localhost:8200` | token `root` |
| Keycloak | `http://localhost:8180` | `admin` / `admin` |
| WireMock | `http://localhost:8089` | none |

Or run `./docs/testing/00-environment/up.sh`, which does the same and waits until everything answers.

## Set up sign-in

```
CREDROSTER_SETUP_ADMIN_EMAIL=admin@example.com mise run keycloak-setup
```

It asks for a realm (take `credroster`), creates the client and the `credroster-admins` group, creates the user
`admin@example.com` in that group, **prints its generated password** (note it), and writes `.env.local`. To also have
a person who is not an admin, create `alice@example.com` in the Keycloak admin console (`http://localhost:8180/admin`,
realm `credroster` → Users → Add user, set a password under Credentials, turn Temporary off, and set Email verified).

## Run Credroster

```
cd server && mise exec -- ./gradlew run
```

Or `./docs/testing/00-environment/run-credroster.sh`, which also accepts extra settings:

```
CREDROSTER_SECRET_STORES_AMBIENT_CREDENTIALS=false ./docs/testing/00-environment/run-credroster.sh
```

Open `http://localhost:9091`. Swagger UI is at `http://localhost:9091/swagger-ui` in the dev environment.

## Check it works

1. Open `http://localhost:9091` in a private window and sign in as `admin@example.com`.
   **Expect:** you land in the web app and see the **Admin** area.
2. `curl -s http://localhost:9091/health | jq .` **Expect:** `"status": "UP"`.
3. `curl -s http://localhost:8089/__admin/health` **Expect:** a WireMock health answer.

## Reset

| To reset | Run | Notes |
|---|---|---|
| Credroster's data (people, specs, credentials, tokens, audit) | `mise --yes run db-reset`, then restart Credroster | Values already written to OpenBao stay there |
| Credroster's OpenBao | `docker compose -f docs/dev/docker-compose.deps.yaml down openbao && docker volume rm credroster_openbao-data` then `up -d openbao` | Do this together with `db-reset`, or credentials will point at values that are gone |
| WireMock stubs and request journal | `./docs/testing/09-provider-api-key/reset.sh` | |
| Everything | `./docs/testing/00-environment/reset.sh` | Asks first |

`./docs/testing/00-environment/reset.sh` runs the first three, so the next scenario starts clean.
