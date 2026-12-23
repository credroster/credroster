# Deploying Credroster

A documented single-instance deployment: the container image, the configuration it needs, health checks, and how to back
up and restore its data. For local development use [development](../../develop/development.md) instead; for the design,
see [architecture](../../develop/architecture.md).

Credroster is a single stateless Java service that also serves its web app. It keeps metadata in **Postgres** and
credential **values** in a secret store (**OpenBao** by default), and signs people in through an **OIDC provider**
(Keycloak). Nothing is stored on the container's filesystem, so the service itself needs no volume — but the Postgres
and OpenBao it points at do, and both must be backed up (see [Backup and restore](#backup-and-restore)).

## What you need

| Dependency | Purpose | Notes |
|---|---|---|
| Postgres 14+ | Credroster's metadata, in the `credroster` schema | Flyway creates the schema and runs migrations on start. |
| OpenBao (or Vault) | Credroster's platform secret store: credential values, the value-fingerprint key, store secrets | Another backend can hold the platform store; see [secret stores](secret-stores.md). |
| An OIDC provider | Sign-in (Keycloak is the tested one) | Credroster is an OIDC client; it needs issuer, client id and client secret. |
| A TLS-terminating reverse proxy | HTTPS and a stable public URL | So the session cookie can be marked `Secure`. |

## The image

The image is published to `ghcr.io/credroster/credroster` with these tags:

| Tag | Points at |
|---|---|
| `latest` | The newest release. Prerelease tags (`v1.2.0-rc.1`) do not move it. |
| `0.1.0` | That release (the git tag `v0.1.0`, without the `v`). |
| `main` | The newest merge to `main`, not released. Each merge replaces it; individual commits are not published. |

Each image is signed and has a build provenance attestation and an
SBOM, made by the image workflow with its GitHub identity (Sigstore; there is no key to download). Check an image
before you run it:

```bash
gh attestation verify oci://ghcr.io/credroster/credroster:latest -R credroster/credroster
```

With cosign, use version 3 or later. The workflow signs with cosign 3, which stores the signature in the newer
bundle format; cosign 2 answers "no signatures found".

```bash
cosign verify ghcr.io/credroster/credroster:latest \
  --certificate-identity-regexp '^https://github\.com/credroster/credroster/\.github/workflows/docker-image\.yaml@' \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com
```

Pin the digest you verified (`ghcr.io/credroster/credroster@sha256:...`) rather than `latest` in production.

Each tag is built for `linux/amd64` and `linux/arm64`, as one multi-platform index: Docker and Kubernetes pull the
image for the machine they run on. Pin and verify the index's digest, the `Digest` that
`docker buildx imagetools inspect ghcr.io/credroster/credroster:latest` prints. The attestation names that digest;
the signature covers it and each platform's image.

To build it yourself, the [`Dockerfile`](../../../Dockerfile) at the repository root builds the web app and the
server into one image. Build from the repository root:

```
docker build -t credroster:latest .
```

That builds for your own machine's platform. For another one, `docker buildx build --platform linux/arm64 .` also
works on an amd64 machine with QEMU set up: the web app and the jar are built natively, and only the last stage runs
emulated.

The image runs as a non-root user and listens on `9091`. Run it with the configuration below, for example:

```
docker run --rm -p 9091:9091 --env-file credroster.env credroster:latest
```

In a compose or Kubernetes setup, pass the same variables as the container's environment and add a health probe (see
[Health and readiness](#health-and-readiness)).

## Configuration

Credroster reads configuration from environment variables only (it does not read `.env` files; that is a development
convenience of `mise`). Micronaut maps an environment variable to a configuration property by upper-casing and
replacing `.`/`-` with `_`, so any property in `application.yml` can be overridden this way.

**Do not set `MICRONAUT_ENVIRONMENTS=dev`.** The `dev` profile opens the management endpoints anonymously, allows
private-network outbound calls, and enables the control panel. A production container runs the default profile (no
`MICRONAUT_ENVIRONMENTS`). Images built before December 2026 fell back to `dev` when the variable was unset; see
[Upgrades](#upgrades).

### Required

| Variable | What it sets |
|---|---|
| `DATASOURCES_DEFAULT_URL` | Postgres JDBC URL. Keep `?currentSchema=credroster`, e.g. `jdbc:postgresql://db.internal:5432/credroster?currentSchema=credroster`. |
| `DATASOURCES_DEFAULT_USERNAME` | Postgres user (needs rights to create and migrate the `credroster` schema). |
| `DATASOURCES_DEFAULT_PASSWORD` | Postgres password. |
| `CREDROSTER_SECRET_STORE_PLATFORM_TYPE` | Credroster's platform secret store backend: `bao` (OpenBao), `vault`, `aws`, `azure` or `gcp`. The backend's own fields follow as `CREDROSTER_SECRET_STORE_*` — see [secret stores](secret-stores.md) for each. There is no default; Credroster will not start without a platform store (or `CREDROSTER_SECRET_STORE_MEMORY_ENABLED=true` for dev/test only). |
| `CREDROSTER_SECRET_STORE_ADDRESS`, `CREDROSTER_SECRET_STORE_TOKEN` | For `bao`/`vault`: the server address and a token with create/read/update/delete on the mount (`CREDROSTER_SECRET_STORE_MOUNT`, default `secret`) and the `credroster/` path inside your prefix (`CREDROSTER_SECRET_STORE_PREFIX`, default empty). AppRole and the cloud backends' ambient/workload identity are in [secret stores](secret-stores.md). |
| `OAUTH_ISSUER` | OIDC issuer URL (its `.well-known/openid-configuration` must be reachable from the container). The sign-in route is `/oauth/login/oidc`. |
| `OAUTH_CLIENT_ID` | OIDC client id. |
| `OAUTH_CLIENT_SECRET` | OIDC client secret. |
| `CREDROSTER_PUBLIC_URL` | The address people use, e.g. `https://credroster.example.com`. Its scheme marks the session cookie `Secure` behind a TLS-terminating proxy, and it must match the OIDC redirect URI registered at the provider. |

The `OAUTH_*` names are read in every environment. The Micronaut names they stand for
(`MICRONAUT_SECURITY_OAUTH2_CLIENTS_OIDC_OPENID_ISSUER`, `_CLIENT_ID`, `_CLIENT_SECRET`) also work, and win when
both are set.

Register the OIDC client at the provider with the redirect URI `${CREDROSTER_PUBLIC_URL}/oauth/callback/oidc` and
the post-logout redirect URI `${CREDROSTER_PUBLIC_URL}/logout`. See [Keycloak](keycloak.md) for the realm, client and
admin-group setup.

### Admins and organization

At least one of these so someone can administer the instance; admin membership is re-read from configuration on every
request, so it always restores access. There is no default bootstrap admin: with `CREDROSTER_ADMINS` unset, only
members of the admin groups are admins.

| Variable | What it sets |
|---|---|
| `CREDROSTER_ADMINS` | Comma-separated emails that are always admins (bootstrap). No default. |
| `CREDROSTER_ADMIN_GROUPS` | Comma-separated identity-provider groups/roles whose members are admins (default `credroster-admins`). |
| `CREDROSTER_ORG_NAME` | First start only: the default organization's display name (default `Credroster`). |
| `CREDROSTER_ORG_DOMAIN` | People whose email is on this domain join by signing in. Without it (and without `CREDROSTER_OPEN_SIGNUP=true`), only people an admin adds, SCIM provisions, bootstrap admins and admin-group members get in. |

### Optional

| Variable | Default | What it sets |
|---|---|---|
| `CREDROSTER_SECRET_STORE_MOUNT`, `CREDROSTER_SECRET_STORE_PREFIX` | `secret`, empty | `bao`/`vault`: the KV v2 mount, and your own prefix. Credroster writes under `<prefix>/credroster/` ([where Credroster writes](secret-stores.md#where-credroster-writes)). |
| `CREDROSTER_SECRET_STORE_PLATFORM_VERIFY_ON_START` | `true` | Round-trip a probe value at boot and refuse to start if the platform store cannot hold it. |

## First start

On start the service applies the Flyway migrations in the `credroster` schema (creating it if missing) and seeds the
default organization from `CREDROSTER_ORG_*`. It then listens on `9091`. Open `CREDROSTER_PUBLIC_URL`, sign in through the
provider, and the first bootstrap admin (an email in `CREDROSTER_ADMINS`, or a member of an admin group) can configure
sources, specs and the organization's secret store.

## Health and readiness

The service exposes the management module's health endpoints, which need no sign-in so that a load balancer or
orchestrator can probe them:

| Endpoint | Use |
|---|---|
| `GET /health` | Overall status (`{"status":"UP"}` / `"DOWN"`), aggregating the built-in indicators including the Postgres datasource. Component details are hidden from anonymous callers. |
| `GET /health/liveness` | Liveness probe: restart the container if this fails. |
| `GET /health/readiness` | Readiness probe: stop routing traffic if this fails. |

Probe over HTTP against port `9091` — prefer an HTTP probe the platform performs itself, so nothing extra has to be
installed in the container:

- **Kubernetes:** `livenessProbe` → `httpGet` on `/health/liveness`, `readinessProbe` → `httpGet` on
  `/health/readiness`, both port `9091`. No in-container tooling is needed.
- **Docker and Compose:** the image has its own `HEALTHCHECK` on `/health` (it uses bash, since the image has no
  `curl` or `wget`). The container turns healthy once the server answers `UP`, so `depends_on` with
  `condition: service_healthy` and `docker compose up --wait` wait for a working server. It probes
  `MICRONAUT_SERVER_PORT` (default `9091`) inside the container.

The other management endpoints (`/prometheus`, `/metrics`, `/env`, `/beans`, …) require authentication and are not
reachable anonymously; scrape Prometheus over an internal network or with a credentialed scraper.

## Logs

Credroster logs to standard output. `CREDROSTER_LOG_FORMAT` picks the format:

| Value | Format |
|---|---|
| `text` (default) | One line per entry: time, thread, level, logger, message. No colors. |
| `json` | One JSON object per line, for a log collector: `timestamp` (epoch milliseconds), `level`, `threadName`, `loggerName`, `formattedMessage`, `throwable`. The startup banner is left out. |
| `color` | Text with ANSI colors, for a terminal. `./gradlew run` uses it unless the variable is set. |

Log lines never contain credential values.

## Behind a reverse proxy

Run Credroster behind a proxy that terminates TLS. Set `CREDROSTER_PUBLIC_URL` to the external `https://` address so the
session cookie is marked `Secure`, forward `Host` and the standard `X-Forwarded-*` headers, and make sure the OIDC
redirect URI registered at the provider is `${CREDROSTER_PUBLIC_URL}/oauth/callback/oidc`. The web app shares the
service's origin (no CORS), so nothing else needs to be exposed.

## Backup and restore

Credroster's own container is stateless; its state lives in Postgres and OpenBao. **Back up both, and keep them
consistent** — a credential row in Postgres references a value in OpenBao, so a Postgres backup without the matching
OpenBao state (or the reverse) leaves dangling references. Take the two backups close together, ideally during low
activity, and restore them as a pair.

> Losing OpenBao loses every credential value **and** the value-fingerprint key (`<prefix>/credroster/value-fingerprint-key`),
> which cannot be regenerated without re-fingerprinting. Treat the OpenBao backup and its unseal/recovery keys as the
> most sensitive artifact you hold.

### Postgres

Back up the `credroster` schema (or the whole database):

```
pg_dump --format=custom --schema=credroster "$DATABASE_URL" > credroster-db-$(date +%F).dump
```

Restore into an empty database/schema:

```
pg_restore --clean --if-exists --dbname "$DATABASE_URL" credroster-db-YYYY-MM-DD.dump
```

### OpenBao

How you back up OpenBao depends on its storage backend:

- **Integrated storage (raft):** take a snapshot, which captures all data and can be restored into a fresh cluster:

  ```
  bao operator raft snapshot save credroster-bao-$(date +%F).snap
  # restore into a running, unsealed target:
  bao operator raft snapshot restore credroster-bao-YYYY-MM-DD.snap
  ```

- **Other backends (file, Consul, a cloud KV):** back up and restore that backend's storage directly, per OpenBao's
  storage documentation.

Store the **unseal (or recovery) keys** and the snapshot separately and securely: a restored OpenBao is sealed and
cannot serve values until it is unsealed with those keys. After restoring OpenBao, give Credroster a valid
`CREDROSTER_SECRET_STORE_TOKEN` for the restored instance.

### Verifying a restore

Restore both into a staging environment, start Credroster against them, sign in, and reveal a known credential: a value
that reveals correctly confirms the Postgres reference and the OpenBao value line up and that the fingerprint key
survived.

## Upgrades

Replace the image with a newer tag and restart. Flyway applies any new migrations in the `credroster` schema on start;
take a Postgres backup first so a bad migration can be rolled back. Roll out one version at a time.

### Upgrading from an image that ran the `dev` profile

Until December 2026 the image used the `dev` profile whenever `MICRONAUT_ENVIRONMENTS` was unset (its log said
`Established active environments: [dev]`). It no longer does. A deployment that relied on that, without knowing it,
changes in these ways:

| Was allowed by `dev` | Now | What to do |
|---|---|---|
| Sign-in from `OAUTH_ISSUER`, `OAUTH_CLIENT_ID`, `OAUTH_CLIENT_SECRET` | Still read, in every environment | Nothing |
| A default client id (`credroster`) and issuer (`http://localhost:8180/realms/credroster`) | No defaults | Set `OAUTH_CLIENT_ID` and `OAUTH_ISSUER` |
| Secret stores, sources, issuers and SMTP on private addresses or plain `http` | Refused; a platform store on a private address stops the start | Use public `https` addresses, or list the hosts on your own network in `CREDROSTER_ALLOWED_PRIVATE_HOSTS` |
| Management endpoints (`/env`, `/beans`, `/prometheus`, ...) without sign-in, the control panel, `/swagger/` | Sign-in required; the control panel and the API document are not served | Scrape metrics with credentials |

Check the log line after the upgrade: it should name no environment, or the ones you set.

## Running several instances

This guide is for a single instance, which is enough for an evaluation. The service is stateless and the background job
queue claims work with `FOR UPDATE SKIP LOCKED`, so several replicas can run against the same Postgres and OpenBao
without extra coordination; a Helm chart and a full high-availability story are [roadmap D2](../../roadmap.md#next).
