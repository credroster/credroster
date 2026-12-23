# Reading credentials in CI

A pipeline reads credentials with its job's own OIDC token, so nothing secret is stored in the CI system. There are
three integrations:

| Platform | Integration | Masks values in the log |
|---|---|---|
| GitHub Actions, Forgejo Actions, Gitea Actions | the GitHub Action `credroster-action` | yes (`::add-mask::`, each line too) |
| Buildkite | the plugin `credroster-buildkite-plugin` | yes (`buildkite-agent redactor add`, each line too) |
| GitLab CI | the template `integrations/gitlab/credroster.gitlab-ci.yml` in credroster-cli | no: GitLab cannot mask values set at runtime |

Each one asks the platform for a token with the audience `<url>/w/<identity>`, reads the specs from
`/api/v1/credentials`, and sets an environment variable per spec for the rest of the job. A failed read fails the step
before any variable is set. The GitHub Action makes the calls itself (a JavaScript action; nothing is downloaded). The
Buildkite plugin and the GitLab template install a release of the
[`credroster` CLI](cli.md#in-ci-and-pods-with-the-workloads-own-token), checking its SHA-256, and run it.

Status: built and tested against stand-ins (a fake Credroster, runner and agent), not yet on a real GitHub, Forgejo or
Gitea runner, Buildkite agent or GitLab runner. The action (`v0.1.0`) and the plugin (`v1.0.0`) are released from their
own repositories; see the [roadmap](../../roadmap.md).

## Before you start

Credroster must trust the job: an identity holding the specs, with a trust policy for the platform's issuer and the
pipeline. See [workload identity](workload-identity.md), and its section for your platform. Note the identity's id
(on its page); every integration needs it, or the policy's audience.

## Inputs

The same in every integration (`CREDROSTER_*` variables in GitLab):

| Input | Meaning |
|---|---|
| `url` | Credroster's address |
| `identity` | The identity's id; the token's audience is `<url>/w/<identity>`. Not used on GitLab, where the audience is in `id_tokens:` |
| `credentials` | Spec keys, each optionally `spec-key=ENV_NAME`. The default name is the key in upper case with `-` and `.` as `_` (`deploy-key` → `DEPLOY_KEY`) |
| `policy` | The trust policy's name, when several match (`409`) |
| `audience` | Instead of `identity`, when the policy's audience is something else |
| `cli-version`, `cli-sha256`, `cli-download-url`, `cli-path` | Buildkite and GitLab only: which CLI to install, its archive's expected SHA-256, a mirror of the release, or an installed binary to use instead |

For Buildkite and GitLab, the CLI is downloaded from its [GitHub
release](https://github.com/credroster/credroster-cli/releases). Runners that cannot reach it can use a mirror holding
the same archives and `SHA256SUMS` (`cli-download-url`), or a CLI baked into the image (`cli-path`). Pin `cli-sha256` so
that a changed release cannot change the binary.

## GitHub, Forgejo and Gitea Actions

```yaml
permissions:
  id-token: write                 # lets the job ask for an OIDC token
  contents: read

jobs:
  deploy:
    runs-on: ubuntu-latest
    steps:
      - uses: credroster/credroster-action@v0      # pin a commit SHA in production
        with:
          url: https://credroster.example.com
          identity: 0f3b6c1e-...
          credentials: |
            deploy-key
            npm-token=NPM_TOKEN
      - run: ./deploy.sh                          # sees DEPLOY_KEY and NPM_TOKEN
```

- **Forgejo and Gitea:** `uses: https://github.com/credroster/credroster-action@v0`. Forgejo also needs
  `enable-openid-connect: true` on the workflow or the job. Gitea's Actions OIDC is not in a Gitea release yet
  ([workload identity](workload-identity.md#forgejo-actions)); the same action works once it is.
- **Pull requests from forks** get no token on any of the three. The step fails with
  `this job has no OIDC token: give it permissions: id-token: write ...`.
- **`export: output`** sets the step output `credentials` (a JSON object) instead of environment variables:
  `fromJSON(steps.credroster.outputs.credentials).NPM_TOKEN`. Outputs travel further (to other jobs, a reusable
  workflow's caller), so prefer the default, `env`.
- **Versions:** the action is at 0.x and calls Credroster's API v1 (`/api/v1/credentials`). `@v0` follows the newest 0.x
  release; a minor release may still change inputs, so read the
  [release notes](https://github.com/credroster/credroster-action/releases) before moving up. From 1.0 on, a new API
  version would come in a new major version of the action, so `@v1` would keep working. Pin a commit SHA in production.
- **Runners:** it is a `node24` action. Gitea needs a runner that allows `node24` actions (gitea/runner from August
  2025); check that a Forgejo runner does too.

## Buildkite

```yaml
steps:
  - command: ./deploy.sh                  # sees DEPLOY_KEY and NPM_TOKEN
    plugins:
      - credroster/credroster#v1.0.0:
          url: https://credroster.example.com
          identity: 0f3b6c1e-...
          credentials:
            - deploy-key
            - npm-token=NPM_TOKEN
```

- Needs **buildkite-agent 3.70.0 or later** for `redactor add`; without it the step fails rather than read a value it
  cannot hide.
- Write credentials as strings (`npm-token=NPM_TOKEN`). A map entry (`npm-token: NPM_TOKEN`) is refused: Buildkite turns
  map keys into variable names, which loses the spec key's spelling.
- Make the trust policy with the built-in **Buildkite** issuer, naming the organization and the pipeline (by UUID if
  you can, since slugs can be reused): see [workload identity](workload-identity.md#buildkite).
- With the Docker or Docker Compose plugin, list the variables in its `environment:` so they reach the container.
- The `cli-*` options fall back to `CREDROSTER_CLI_*` in the agent's environment, so an agent hook can set them for
  every pipeline.

## GitLab CI

```yaml
include:
  - remote: https://raw.githubusercontent.com/credroster/credroster-cli/<release>/integrations/gitlab/credroster.gitlab-ci.yml

deploy:
  extends: .credroster:read
  id_tokens:
    CREDROSTER_ID_TOKEN:
      aud: https://credroster.example.com/w/0f3b6c1e-...   # the trust policy's audience
  variables:
    CREDROSTER_URL: https://credroster.example.com
    CREDROSTER_CREDENTIALS: deploy-key npm-token=NPM_TOKEN
  script:
    - ./deploy.sh                                         # sees DEPLOY_KEY and NPM_TOKEN
```

- The `aud:` must be the policy's audience, `<url>/w/<identity>`. A mismatch is the most common failure (`403`, with
  the token's claims in the message).
- `.credroster:read` sets `before_script`. A job with its own `before_script` replaces it; start yours with
  `- !reference [.credroster:read, before_script]`.
- **GitLab does not mask these values.** Do not echo them, keep `CI_DEBUG_TRACE` off in these jobs, and never write them
  to a dotenv report or an artifact, which are stored and downloadable. Where a single command needs them,
  `credroster run --oidc gitlab deploy-key -- ./deploy.sh` keeps them out of the job's shell altogether.
- The job's image needs `sh`, `tar`, `curl` or `wget`, and `sha256sum` or `shasum` (busybox is enough), or a CLI at
  `CREDROSTER_CLI_PATH`.

## When something goes wrong

The messages are the CLI's ([all of them](cli.md#when-something-goes-wrong)); the ones seen most in CI:

| Message | Cause | What to do |
|---|---|---|
| `this job has no OIDC token` | Actions: no `id-token: write` (Forgejo: `enable-openid-connect: true`), or a fork pull request | Add the permission; forks cannot read |
| `$CREDROSTER_ID_TOKEN is empty` | GitLab: the job has no `id_tokens:` stanza | Add it with the policy's audience |
| `Credroster did not trust the OIDC token` | No enabled trust policy names the token's issuer (not configured, or its policies are switched off), or the token is expired (`401`) | Check **People and workloads → Issuers**, and that one of its policies is on |
| `no trust policy lets this token read ...` | No policy matches the token (`403`); the message lists its issuer, audience and claims | Compare them with the policy |
| `the identity holds no active credential for ...` | Nothing active for that spec (`404`) | Add or fix the identity's credential |
| `several trust policies match this token` | `409` | Set `policy` |
| `credroster install: ... is not a checksum list` | Buildkite, GitLab: the release needs a sign-in, or a proxy answered | Use a mirror (`cli-download-url`) or `cli-path` |
| `cannot mask the value in the build log: buildkite-agent is not on PATH` | Buildkite: the agent binary is missing in the step's environment | Run the plugin where `buildkite-agent` is available |
