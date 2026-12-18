# Threat model

What Credroster holds, who can reach it, and what an attacker gets from each part of a deployment. It is for the
security team deciding whether to run Credroster, and for the operators who run it. It describes a deployment set up as
the [deployment guide](setup/deployment.md) says, as of December 2026. The gaps that are known and not fixed are listed
[at the end](#known-gaps), with what to do meanwhile.

The short version: Credroster's own roles keep values from admins, applications and other people, and every read is
recorded. But Credroster has to read the values it governs, so **whoever controls the server, its configuration, its
database or its secret stores can read them too.** Contain that with the deployment, not with Credroster.

## What Credroster holds

| Asset | Where | How it is protected |
|---|---|---|
| Credential values (people's and identities') | The organization's secret store, or the platform store when the organization has none | Never in Postgres or in logs. Shown only to the owner (a person) or to admins (an identity's). Read by applications only through an exchange token or a trust policy that names the spec. |
| Credroster's own secrets: the fingerprint key, the organization store's credentials | The platform store (OpenBao, Vault, AWS, Azure or Google) | Only Credroster's own store credentials reach them. Never in Postgres. |
| The platform store's credentials | Credroster's environment (`CREDROSTER_SECRET_STORE_*`) | Whatever protects the deployment's environment and secrets. |
| Tokens Credroster issues: exchange tokens (`cst_`), CLI sessions, admin API keys (`cat_`), the SCIM token, browser session ids | Postgres, as SHA-256 hashes only | The value exists once, when it is shown. A database copy cannot be used to sign in. |
| Value fingerprints, for leak lookup | Postgres | HMAC-SHA256 with the fingerprint key, which is in the platform store. A database copy alone cannot test guesses against them. |
| The map: people, identities, specs, sources, credentials (state, account, expiry), which application read what | Postgres | The database's own access control. This is what Credroster exists to keep; treat it as sensitive. |
| The audit log | Postgres, and any audit streams (SIEM, syslog) | Append-only through Credroster: no screen or API edits or deletes entries. Retention is forever by default, and never under 90 days. |
| Settings: sources and their addresses, specs, trust policies, issuers, admin groups | Postgres | Admin only, and every change is audited. |

## Who and what talks to Credroster

```
 people ──── browser (OIDC sign-in, SESSION cookie) ──┐
 people ──── CLI (CLI session token) ─────────────────┤
 applications ─ exchange token ───────────────────────┼─► Credroster ─┬─► Postgres
 CI jobs, pods ─ their platform's OIDC token ─────────┤             ├─► platform store ─► organization store
 automation ─── admin API key ────────────────────────┤             ├─► sources (GitHub, GitLab, API keys, ...)
 identity provider ─ SCIM token ──────────────────────┘             ├─► issuers' signing keys (jwks_uri)
                                                                    └─► SMTP, audit streams
 identity provider ◄── sign-in redirects ── browser
```

| Caller | Proves itself with | Reaches |
|---|---|---|
| A person in the browser | OIDC sign-in at the organization's identity provider; then a server-side session (8 hours, 1 hour idle) | Their own credentials. Admins also reach the admin pages. |
| A person with the CLI | A CLI session approved in the browser (PKCE and a one-time code), 12 hours by default | Their own credentials only. |
| An application | An exchange token: listed specs, an expiry, revocable | The listed specs of the person or identity that owns the token. |
| A workload (CI job, pod, agent) | Its platform's OIDC token, checked against an issuer's keys and a trust policy | The specs the policy allows, of the identity it acts as. |
| Automation (Terraform, a SIEM) | An admin API key, with an expiry; scope `admin` or `audit:read`; 300 requests a minute per key | The versioned admin API: specs, identities, issuers, trust policies, sources, notification and audit settings, and reading the audit log. Never credential values, people, admin groups, offboarding, API keys or the SCIM token. |
| The identity provider | The SCIM token | Creating, changing and deactivating people, and, once teams are on, who is in a team a global admin linked to one of its SCIM groups. Not values directly. |

The four surfaces are kept apart: the browser API takes only the session cookie, the machine API only exchange tokens
and workload tokens, the admin API only admin keys. A token for one cannot open another.

## What an attacker gets, part by part

Each row assumes the attacker fully controls that one part and nothing else.

| If an attacker has... | They get | They do not get | What limits it |
|---|---|---|---|
| **The Credroster server**: code execution, its environment, its memory, or its container image as deployed | Every value: they hold the platform store's credentials, and through it the organization store's. They can change anything and stop recording. | | Nothing inside Credroster. This is the point everything trusts. Run it as you would a CI system with production access: few operators, a verified image (below), no shell access by default, its store credentials scoped to its own path. |
| **The platform store's credentials** | The fingerprint key and the organization store's credentials, so every value; the platform store's own values. | Credroster's database and audit log. | The store's own policy: a path only Credroster uses ([an example](setup/secret-stores.md#hashicorp-vault-and-openbao)), AppRole or a cloud identity instead of a long-lived token, and the store's audit device. |
| **The organization's secret store** (its operators, or its credentials) | Every value in it, read directly. Credroster does not see these reads. | Anything Credroster records, or values in other stores. | The store's access rules and its audit log. See [restricting access to the store](setup/secret-stores.md#restricting-access-to-the-store). |
| **A copy of the database** (a backup, a read replica) | The map: who holds which credential for which source and account, which applications read them, the audit log, people's emails. | Values, tokens that work, or a way to test guesses against fingerprints. | Encrypt backups and limit who can restore them. |
| **Write access to the database** | Effectively the server: they can make themselves admin, add trust policies and tokens, and re-point a source together with its pin, so Credroster sends values to them on the next check. They can also delete audit entries. | Values directly. | Treat database credentials like the server's. Stream the audit log out (below), so rows deleted in Postgres are still seen elsewhere. |
| **The identity provider** (its admins, or a takeover of it) | Sign-in as anyone, so each person's own values; admin rights through the admin groups. | Admins still cannot read a person's value from the admin pages; they would sign in as that person instead, and every read is recorded under that person. | The identity provider's own security and logs. Require MFA there. Limit sign-in with the email domain, and use admin groups that few people can join. |
| **A person's account** (their sign-in, their browser session, or their CLI session) | That person's values, until the session ends or the person is deactivated. With an admin's account: the admin powers in the next row. | Anyone else's values. | Session limits (8 hours, 1 hour idle; CLI 12 hours), deactivation ends every session at once, and each read is in the audit log under that person. |
| **A Credroster admin** (account or `admin` API key) | Identities' values (admins manage identities and can give out access to them). Control of specs, sources, trust policies and issuers, so which workloads can read identities' values. Revoking and offboarding, so disruption. Lowering audit retention to 90 days, or switching an audit stream off. | People's values. A source pointed elsewhere does not receive them: each credential is pinned to the address it was added under, and Credroster stops sending it until its owner confirms. More admin API keys: a key cannot create keys. | Every admin action is audited. Keep admins few and separate from the operators of the server and the stores. Prefer `audit:read` keys where reading is enough, and short expiries. |
| **An exchange token** | The listed specs of its owner, until it expires or is revoked. | Other specs, other owners, or any admin page. | Expiry (the organization sets the maximum), revocation, the token's list of specs, and "Used by" on each credential. A leaked token is found by the leak lookup. |
| **A CI platform or a workload's identity** (a job that can mint OIDC tokens) | The specs a trust policy grants to tokens with those claims. | Specs no policy grants. On a shared issuer (GitHub Actions, gitlab.com, Buildkite), other organizations' jobs: a policy must pin the owner, and Credroster refuses one that does not. | Trust policies with specific claims (branch, environment, repository), policies switched off when unused, and the audit log, which names the policy and the token's claims for every read. |
| **The SCIM token** | Adding people (who then still sign in through the identity provider) and deactivating them, which is disruption. With [teams](tasks/teams.md) on, putting an existing person in a team that follows a SCIM group, so they read its shared credentials: as much as group admin rights at the identity provider. A team follows a SCIM group only after a global admin links it, so a group with a team's name (nested, or a duplicate) decides nothing by itself; limit SCIM to the groups meant to be teams all the same. | Admin rights or settings. Values other than teams' shared credentials. | Generating a new token replaces the old one. Keep it in the identity provider only. Every membership change is audited (`TEAM_MEMBERSHIP_CHANGED`, source `SCIM`). |
| **A source**, or someone who controls the address Credroster calls | The values Credroster sends to it to check or revoke them. That is by design for the real source. | Values of credentials for other sources, or for an address they were not added under. | The address pin per credential. Outbound calls never follow redirects, never go to link-local or cloud metadata addresses, and go to private addresses only when an operator lists them. |
| **An issuer's signing keys** (a compromised CI platform or identity provider for workloads) | Tokens that pass every trust policy on that issuer. | Policies on other issuers. | Only asymmetric signatures are accepted; keys come from the issuer's discovery document. Switch the issuer's policies off to cut it off at once. |
| **The network between callers and Credroster** | Nothing readable, if TLS is set up as documented. | | TLS at a proxy; `Secure` cookies and HSTS when the public URL is `https`. Without TLS, sessions and tokens are exposed: do not run it that way. |
| **Another site the person visits** (cross-site attacks in the browser) | Nothing. | Changes through the person's session, framing the app, or running script in its origin. | State-changing calls need a same-origin header the browser will not send cross-site; `SameSite=Lax` cookies; a Content-Security-Policy with no inline or third-party script; `X-Frame-Options: DENY`; a fresh session at every sign-in. |
| **The release pipeline** (a tampered image or CLI) | Whatever the tampered build does. | | Images and CLI binaries are signed with Sigstore by the release workflow and carry build provenance. Verify before running and pin the digest ([image](setup/deployment.md#the-image), [CLI](tasks/cli.md)). Base images are pinned by digest. |

## Where a value can be seen

| Place | Seen there? |
|---|---|
| The owner's browser | Only when they ask to see it, for 30 seconds. |
| The CLI | Only with `credroster get`, which warns when printing to a terminal. `run`, `env` and `inject` pass it on without printing it. |
| CI logs | Masked on GitHub, Gitea and Forgejo Actions and on Buildkite. GitLab cannot mask values set while a job runs: the GitLab template puts them in the job's environment only, so never echo them, and keep `CI_DEBUG_TRACE` off in those jobs. |
| Credroster's logs, the audit log, notifications and emails | Never. They name the spec, the owner and the reader, not the value. |
| Postgres | Never: only a reference to where it is stored, and a keyed fingerprint. |
| The sources | The source a credential belongs to receives it at each check and when it is revoked. |

## Known gaps

What is not done yet. The [roadmap](../roadmap.md) tracks them.

| Gap | Effect | Meanwhile |
|---|---|---|
| No rate limits on sign-in or the machine API (the admin API has one per key) | Tokens are long and random, so guessing is not practical, but a flood of requests can slow the server. | Rate-limit at the proxy in front of Credroster. |
| The audit log in Postgres is not tamper-evident | Someone with write access to the database can delete or change entries unseen. | Turn on an audit stream to a SIEM or syslog host that Credroster's operators cannot change. |
| Admin rights from groups are read at sign-in | Removing someone from an admin group takes effect when their session ends (up to 8 hours). | Deactivate the person, remove them from **Admins**, or [end their sessions](tasks/offboarding.md#ending-someones-sessions), to end it at once. |
| Teams from sign-in groups are read at sign-in | Without SCIM, removing someone from a team's group takes effect when their browser session ends (an hour without use) or their CLI session ends (12 hours by default). | Use SCIM for teams, or **End sessions** for the person after removing them from the group. See [teams](tasks/teams.md#removing-someone-without-scim). |
| The server can read every value it governs | No design inside Credroster can prevent that. | Keep the server and its store credentials with few operators, separate from Credroster's admins and audited. |
| No independent security assessment yet | The code has had an internal review, not an outside one. | Report what you find: [SECURITY.md](../../SECURITY.md). |

## Running it safely

1. Verify the image before you run it and pin its digest ([the image](setup/deployment.md#the-image)).
2. Give Credroster a platform store path of its own, with AppRole or a cloud identity, and turn on the store's audit
   log ([secret stores](setup/secret-stores.md#restricting-access-to-the-store)).
3. Serve it over TLS only, with `CREDROSTER_PUBLIC_URL` set to its `https://` address.
4. Keep the operators of the server, the database and the stores few, and different from Credroster's admins where you
   can.
5. Require MFA at the identity provider, set the email domain, and use an admin group few people can join.
6. Stream the audit log to a SIEM or syslog host, and alert on reads by unexpected applications.
7. Prefer workload identity to exchange tokens, and short expiries for the exchange tokens you do issue.
8. Rate-limit sign-in and `/api/v1/credentials` at the proxy until Credroster does it itself.

## Reporting a vulnerability

See [SECURITY.md](../../SECURITY.md): private reporting on GitHub, or <security@credroster.io>.
