# Reading credentials from a terminal or a pipeline

The `credroster` command line reads credentials from Credroster and hands them to the programs that need them. It needs
no admin rights, and never manages anything: setting up specs, identities and trust policies stays in the web app or
Terraform.

It proves who is calling in one of three ways:

- **Signing in with your browser** (`credroster login`): for your own laptop. You approve the CLI in the web app and it
  gets a short-lived session that reads **every credential you hold**. Nothing to create or copy. See
  [sign in with your browser](#sign-in-with-your-browser).
- **An exchange token** (`cst_...`) that you create in the web app: for a script, a cron job, an agent you run, or a
  machine with no browser. It reads **your own** credentials for the specs you list. See
  [steps 1 to 5](#1-create-an-exchange-token).
- **The workload's own OIDC token**: for a CI job or a pod, matched against an identity's trust policy, with nothing
  stored. See [in CI and pods](#in-ci-and-pods-with-the-workloads-own-token).

Every way reads through the [credentials API](../api.md#reading-credentials), so every read is audited. Status is in
the [roadmap](../../roadmap.md) (B2).

## Install

Download the archive for your system from the [releases](https://github.com/credroster/credroster-cli/releases): `credroster_<os>_<arch>`
for Linux, macOS and Windows on amd64 and arm64 (v0.1.0 had the version in the name). Check it against `SHA256SUMS`
from the same release. For the newest release on Linux amd64:

```bash
base=https://github.com/credroster/credroster-cli/releases/latest/download
curl -fsSLO "$base/credroster_linux_amd64.tar.gz" -O "$base/SHA256SUMS"
sha256sum --ignore-missing -c SHA256SUMS
tar -xzf credroster_linux_amd64.tar.gz
install credroster_linux_amd64/credroster ~/.local/bin/
```

Or build it with Go 1.26 or later:

```bash
go install credroster.dev/cli/cmd/credroster@latest
```

Each release is signed and has a build provenance attestation, both made by the release workflow in
[credroster/credroster-cli](https://github.com/credroster/credroster-cli) with its GitHub identity (Sigstore; there
is no key to download). Check either before you trust the checksums:

```bash
gh attestation verify credroster_linux_amd64.tar.gz -R credroster/credroster-cli
```

```bash
cosign verify-blob --bundle SHA256SUMS.bundle \
  --certificate-identity-regexp '^https://github\.com/credroster/credroster-cli/\.github/workflows/release\.yaml@' \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com SHA256SUMS
```

The first needs the GitHub CLI, the second [cosign](https://docs.sigstore.dev/cosign/system_config/installation/).
`go install` builds from source and is checked by Go's checksum database instead.

## Sign in with your browser

On a terminal, `credroster login` opens Credroster in your browser. Sign in there if you are not already, check the
machine name, and choose **Approve**. The CLI saves the session the same way it saves a token (`--store`, below).

```console
$ credroster login --url https://credroster.example.com
Opening Credroster in your browser to sign in. If it does not open, visit:

  https://credroster.example.com/cli-login?challenge=...&client=credroster+CLI+on+laptop&port=53111&state=...

Waiting for you to approve the login…
Logged in to https://credroster.example.com as alice@example.com until 2026-12-01 02:30 CET. You hold 3 credentials; saved in the Secret Service keyring.
```

- **What it reads.** Only credentials you hold yourself: `credroster ls` lists them, and a spec you hold nothing for
  answers "you hold no active credential". It does not need a spec list, and it cannot act as an identity.
- **How long.** 12 hours by default (`CREDROSTER_CLI_SESSION_LIFETIME`), never longer than the organization's exchange
  token maximum. Then run `credroster login` again. It also stops at once when you are deactivated.
- **Ending it.** `credroster logout` ends the session on Credroster too. **Tokens → CLI sessions** lists your sessions
  and ends any of them.
- **No browser here** (an SSH session, a server without a display). The CLI notices and prints the link instead; open
  it on any machine, approve, and paste the code it shows. `--no-browser` does this on purpose. The code works once,
  for five minutes, and only together with a secret the waiting CLI holds (PKCE), so a code seen by anyone else is no
  use to them.
- **How the code gets back.** The approval page sends it to `http://127.0.0.1:<port>/callback` on the machine running
  the browser, where the CLI listens for that one login. The page only ever sends it to `127.0.0.1`.

Approve only a login you just started yourself: anyone who holds the session can read your credentials until it ends.

Use an exchange token instead when there is no person to approve a login (scripts, cron jobs, agents), when the program
should read only some of your credentials, or to save a token on a terminal: `credroster login --with-token`. When stdin
is not a terminal, or `CREDROSTER_TOKEN` or `--token-file` is given, `login` saves the exchange token as before.

## 1. Create an exchange token

In Credroster open **Tokens → Create a token**:

- **Application:** what will use it, for example `laptop-cli`. Reads are audited under this name.
- **May read:** the specs it may read. Pick only what the program needs.
- **Valid for:** hours, up to the organization's maximum.

Copy the token: it is shown once. It reads **your** credentials for those specs and nothing else, and stops working
when it expires, when you revoke it on the Tokens page, or when your account is deactivated.

## 2. Log in

`credroster login --with-token` checks the token with Credroster and saves it. Paste it at the prompt; it is not
echoed. (Without `--with-token`, `login` on a terminal [signs in with the browser](#sign-in-with-your-browser).)

```console
$ credroster login --with-token --url https://credroster.example.com
Exchange token (cst_..., from the Tokens page):
Logged in to https://credroster.example.com. The token may read 2 specs; saved in the Secret Service keyring.
```

Or pipe it in, for example from a password manager:

```bash
op read op://Private/credroster/token | credroster login --url https://credroster.example.com
```

Where the token is kept (`--store`):

| `--store` | Where |
|---|---|
| `auto` (default) | The OS keychain when there is one, otherwise a file |
| `keychain` | macOS keychain, Windows Credential Manager, or on Linux the Secret Service keyring (GNOME Keyring, KWallet) through `secret-tool`, which needs a desktop session |
| `file` | `login.json` in your configuration directory (`~/.config/credroster/` on Linux), mode `0600` |

The address is always kept in `login.json`. A token Credroster refuses is not saved, and a saved token is only ever sent
to the address it was saved for. `credroster logout` deletes both; an exchange token itself keeps working until it
expires, so revoke it on the Tokens page if it may have leaked (a browser session is ended on Credroster by `logout`).

Scripts and services usually set the address and token in the environment instead:

| Setting | Flag | Environment |
|---|---|---|
| Credroster's address | `--url` | `CREDROSTER_URL` |
| The exchange token | `--token-file FILE` (`-` for stdin) | `CREDROSTER_TOKEN` |
| Where `login` keeps its file | | `CREDROSTER_CONFIG` |

A flag wins over the environment, and the environment over the saved login. There is also `--token cst_...`, but a
token on the command line can be read from the process list and your shell history, so the CLI warns when you use it.
The CLI sends a token only over HTTPS, or plain HTTP to `localhost`, and never follows a redirect.

## 3. See what you can read

```console
$ credroster ls
KEY            NAME           SOURCE  AVAILABLE
deploy-key     Deploy key     apikey  yes
registry-read  Registry read  apikey  no
```

`AVAILABLE` is `no` when there is no active credential for the spec: add one, or fix the one you have, on the
**Credentials** page. `credroster ls --json` prints the API's answer.

### Teams

Signed in with the browser, you also read the shared credentials of your [teams](teams.md). `ls` then says whose value
each one is:

```console
$ credroster ls
KEY         NAME        SOURCE  AVAILABLE  OWNER
deploy-key  Deploy key  apikey  yes        teams ops, payments: choose with --team
npm-token   npm token   apikey  yes        you (also payments)
```

Your own value comes first; with none, the one team's that holds one. When several of your teams hold one, name the
team: `credroster run --team payments deploy-key -- ./deploy.sh`. `--team KEY` (or `$CREDROSTER_TEAM`) works on `ls`,
`get`, `env`, `run` and `inject`. An exchange token or a workload token reads as its own identity and refuses
`--team`. Your teams are those of the browser sign-in that approved `credroster login`; if you were added to a team
since, log in again.

## 4. Run a program with its credentials

`credroster run` reads the credentials, sets them as environment variables, and **replaces itself** with the command
after `--`, so signals and the exit code go straight to the program (it can be PID 1 in a container).

```bash
credroster run deploy-key -- ./deploy.sh --env staging
```

`./deploy.sh` sees `DEPLOY_KEY`. The variable name comes from the spec key: uppercase, with `-` and `.` as `_`. Name it
yourself with `spec-key=NAME`, as an argument or with `-c` (repeatable):

```bash
credroster run deploy-key=GITHUB_TOKEN -c registry-read=NPM_TOKEN -- npm publish
```

- **All or nothing.** If any read fails, the command does not start.
- **No silent shadowing.** If a variable is already set in your environment, `run` stops; `--override` replaces it.
- **The token is not passed on.** `CREDROSTER_TOKEN` is removed from the program's environment, so the program gets its
  credentials and not the means to read more.
- **Nothing is printed.** `run` never writes a value to the terminal or a file.
- `credroster exec` is the same command, for people used to `aws-vault exec` and `chamber exec`.

### A dotenv file for the whole set

Keep the mapping in a dotenv file next to the program. Values of the form `credroster://spec-key` are read from
Credroster; other values are passed as they are, so the same file serves local settings too.

```bash
# app.env (safe to commit: it holds no secrets)
DEPLOY_KEY=credroster://deploy-key
NPM_TOKEN=credroster://registry-read
LOG_LEVEL=info
PORT=8080
```

```bash
credroster run --config app.env -- ./serve
```

A plain value such as `LOG_LEVEL` does not replace one already in your environment (as other dotenv tools behave). A
mapping on the command line replaces the file's entry of the same name. The file takes comments, `export NAME=...`,
and single- or double-quoted values on one line; values read from Credroster can be multi-line.

### Everything the token may read

```bash
credroster run --all -- ./serve
```

`--all` sets every spec the token may read that has an active credential, named by the default rule, and says on
stderr which it skipped. It is opt-in so a program never gets variables it did not ask for.

## 5. Values in a file or on stdout, when you must

**`credroster get`** prints one value exactly as stored, with no trailing newline unless the output is a terminal (where
it also warns). `--json` adds the spec, whether it is `VERIFIED` or `ATTESTED`, and its expiry.

```bash
curl -H "Authorization: Bearer $(credroster get deploy-key)" https://api.example.com/deploy
```

**`credroster env`** prints several values, for `eval`, or writes them to a file created readable only by you (`--out`).
It takes the same mapping arguments as `run` (`spec-key`, `spec-key=NAME`, `-c`, `--config`, `--all`):

```bash
eval "$(credroster env deploy-key registry-read=NPM_TOKEN)"         # export lines, quoted for sh/bash/zsh
credroster env --config app.env --format dotenv --out .env.local    # NAME="..." lines, mode 0600
credroster env deploy-key --format json                             # {"DEPLOY_KEY": "..."}
```

**`credroster inject`** fills a template for a tool that reads its configuration from a file. Each
`{{ credroster://spec-key }}` is replaced with the value; everything else is copied as it is. The output file is created
`0600`; without `-o` it goes to stdout, and without `-i` the template is read from stdin.

```yaml
# config.yaml.tmpl
registry:
  url: https://registry.example.com
  token: {{ credroster://registry-read }}
```

```bash
credroster inject -i config.yaml.tmpl -o config.yaml
```

Prefer `run`: a value in your shell's environment is visible to everything you start from it, and a file stays on disk
until you delete it.

## In CI and pods, with the workload's own token

A CI job or a pod reads with the OIDC token its platform gives it, matched against a
[trust policy](workload-identity.md#2-trust-policies) on an identity. Nothing is stored with the workload. Pass
`--oidc` to any command (or set `CREDROSTER_OIDC`):

| `--oidc` | Where the token comes from | Needs the audience |
|---|---|---|
| `github` | The Actions runner (`ACTIONS_ID_TOKEN_REQUEST_URL`): GitHub, Gitea and Forgejo Actions | yes |
| `buildkite` | `buildkite-agent oidc request-token` | yes |
| `gitlab` | `$CREDROSTER_ID_TOKEN`, minted by the job's `id_tokens:` | no (set in the YAML) |
| `env:VAR` | Any variable holding a token | no |
| `file:PATH` | A file, read on each call, for example a Kubernetes projected token | no |
| `auto` | Whichever of the above the environment shows, including `/var/run/secrets/credroster/token` | as for the one found |

Where the CLI asks the platform for the token, it needs the **audience**: pass the identity's id with `--identity`
(the audience is then `<url>/w/<id>`, which the new-identity flow sets up), or the policy's audience with
`--audience`. A `gitlab`, `env:` or `file:` token is already issued with its own audience, so these two do not apply
to it; the CLI warns if `--audience`, `CREDROSTER_AUDIENCE` or `--identity` is given. The other options:

| Flag | Environment | When |
|---|---|---|
| `--identity ID` | `CREDROSTER_IDENTITY` | the audience is `<url>/w/<ID>` |
| `--audience AUD` | `CREDROSTER_AUDIENCE` | the policy's audience is something else |
| `--policy NAME` | `CREDROSTER_POLICY` | several trust policies match the token (`409`) |
| `--mask MODE` | `CREDROSTER_MASK` | `auto` (default), `github`, `buildkite` or `none` |

**Masking.** Before a value is used, the CLI registers it with the platform's log masking, so a value a step prints later
shows as `***`: an `::add-mask::` command per line on GitHub, Gitea and Forgejo Actions, and `buildkite-agent redactor
add` on Buildkite. Each line of a multi-line value (a private key) is masked on its own as well. GitLab has no masking
at runtime (it masks only variables defined in its settings), so keep values out of the job log there: use `run`.

```yaml
# GitHub Actions (Gitea and Forgejo Actions the same; Forgejo also needs `enable-openid-connect: true`)
permissions:
  id-token: write
steps:
  - env:
      CREDROSTER_URL: https://credroster.example.com
      CREDROSTER_IDENTITY: 0f3b6c1e-...
    run: credroster env --oidc github deploy-key npm-token=NPM_TOKEN --format github-env
  - run: ./deploy.sh        # sees DEPLOY_KEY and NPM_TOKEN
```

`--format github-env` appends to `$GITHUB_ENV` with the multi-line syntax, so the values reach the later steps of the
job; `--format github-output` appends to `$GITHUB_OUTPUT` instead, for step outputs. The
[GitHub Action, Buildkite plugin and GitLab template](ci.md) install the CLI and run these commands for you. Pull
requests from forks get no OIDC token; the CLI says so rather than failing obscurely.

```yaml
# GitLab CI
deploy:
  id_tokens:
    CREDROSTER_ID_TOKEN:
      aud: https://credroster.example.com/w/0f3b6c1e-...
  script:
    - credroster run --url https://credroster.example.com --oidc gitlab deploy-key -- ./deploy.sh
```

```bash
# Buildkite step
credroster run --url https://credroster.example.com --oidc buildkite --identity 0f3b6c1e-... deploy-key -- ./deploy.sh

# Kubernetes: a projected service account token at /var/run/secrets/credroster/token
credroster run --url https://credroster.example.com --oidc auto deploy-key -- ./serve
```

When no trust policy matches (`403`), the message lists the token's issuer, audience and claims (they are not secret,
and the token itself is never printed), to compare with the policy. The integrations that wrap these commands are in
[reading credentials in CI](ci.md). Buildkite and Kubernetes have only been tried against stand-ins, not real agents or
clusters.

## When something goes wrong

The CLI exits `0` on success, `1` when Credroster refuses or cannot be reached, and `2` for a mistake on the command
line. `run` exits with the program's own code. Messages never contain a value or a token.

| Message | Cause | What to do |
|---|---|---|
| `Credroster did not accept the token` | The exchange token is unknown, expired or revoked, or your account is deactivated (`401`) | Create a new token and log in again |
| `this token may not read "x"` | The spec is not one of the token's specs, or no spec has that key (`403`) | Check the key with `credroster ls`; create a token that includes it |
| `no active credential for "x"` | There is no active credential for the spec (`404`) | Add or fix it on the **Credentials** page |
| `Credroster did not trust the OIDC token` | No enabled trust policy names the token's issuer (the issuer is not configured, or its policies are switched off), or the token is expired or badly signed (`401`) | Check the issuer under **People and workloads → Issuers**, and that one of its policies is on |
| `warning: --audience is not used with --oidc ...` | A `gitlab`, `env:` or `file:` token is already issued with its own audience | Set the audience where the token is issued (GitLab: `id_tokens:`), and the same one in the policy |
| `no trust policy lets this token read "x"` | No policy matches the token's audience and claims, or it does not cover the spec (`403`) | Compare the claims shown with the policy |
| `several trust policies match` | (`409`) | Pass `--policy NAME` |
| `several of your teams hold "x"` | You hold no value for the spec and more than one of your teams does (`409`) | Pass `--team KEY` |
| `you are not in the team "x"` | `--team` names a team you are not in, as your sign-in said (`403`) | Check the key on the **Teams** page; log in again if you were added since |
| `this job has no OIDC token` | The job may not request one, or it is a pull request from a fork | Add `permissions: id-token: write` |
| `X is already set in the environment` | `run` would replace a variable you already have | Unset it, map to another name, or `--override` |
| `refusing to send a token over plain HTTP` | The address is `http://` and not this machine | Use `https://` |

## Reading an identity's credentials without OIDC

An identity (a team's or an application's service identity) can also be read with an exchange token, which an admin
creates on the identity's **Exchange tokens** tab; give the program that token through `CREDROSTER_TOKEN`. Prefer a trust
policy where the workload has a platform identity: see [workload identity](workload-identity.md).
