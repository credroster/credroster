# Sources

A source is the service a credential belongs to: GitHub, GitLab, Gitea, Forgejo, Cloudflare, Buildkite, OpenBao or
HashiCorp Vault, Pocket ID, Atlassian, or any HTTP API that takes a key. A static secret, which no service can check,
has a source too.
Each credential spec names one source, and the source decides how Credroster checks a credential for that spec.

| Source | Id | What Credroster can check | Guide |
|---|---|---|---|
| [GitHub](github.md) | `github` | The token works, its exact scopes, its expiry, and which GitHub account it belongs to. Revokes at GitHub | [github.md](github.md) |
| [GitLab](gitlab.md) | `gitlab` | The token works, its exact scopes, its expiry, and which GitLab user it belongs to. Revokes at GitLab | [gitlab.md](gitlab.md) |
| [Gitea](gitea.md) | `gitea` | The token works and which Gitea account it belongs to (attested: Gitea cannot report scopes or expiry). Cannot revoke at Gitea | [gitea.md](gitea.md) |
| [Forgejo](forgejo.md) | `forgejo` | The token works, which Forgejo account it belongs to, and, on a recent Forgejo, its exact scopes (otherwise attested). Forgejo reports no expiry. Cannot revoke at Forgejo | [forgejo.md](forgejo.md) |
| [Cloudflare](cloudflare.md) | `cloudflare` | The token works and its expiry; its exact permission groups when the token has API Tokens Read (otherwise attested). Cannot revoke at Cloudflare | [cloudflare.md](cloudflare.md) |
| [Buildkite](buildkite.md) | `buildkite` | The token works, its exact scopes, its expiry, and which Buildkite user it belongs to. Revokes at Buildkite | [buildkite.md](buildkite.md) |
| [OpenBao and HashiCorp Vault](openbao-vault.md) | `openbao`, `vault` | The token works, its exact policies (its own and its identity's), its expiry, and its entity. Revokes at the server | [openbao-vault.md](openbao-vault.md) |
| [Pocket ID](pocket-id.md) | `pocket-id` | The API key works and which user it belongs to; its exact permissions and expiry when it has `account:api-keys` and is its account's only key (otherwise attested). Pocket ID 3.0 or later. Cannot revoke at Pocket ID | [pocket-id.md](pocket-id.md) |
| [Atlassian](atlassian.md) | `atlassian` | The API token (classic or scoped) works and which Atlassian account it belongs to (attested: Atlassian cannot report scopes or expiry). Cannot revoke at Atlassian | [atlassian.md](atlassian.md) |
| [Static secrets](static.md) | `static` | Nothing: the value is stored and served without any check (attested). Cannot revoke at a source | [static.md](static.md) |
| [API key sources](api-key.md) | `apikey:<key>`, and the original `apikey` | The key works (a probe request succeeds). One source per service, from 25 presets (OpenAI, Datadog, Cloudflare, ...) or your own settings | [api-key.md](api-key.md) |

Admins configure sources on **Secrets → Sources** and define specs on **Secrets → Specs**.

## How validation works

1. Someone adds a credential for a spec. It is stored in the secret store and starts as **Pending**.
2. In the background, Credroster asks the source about the value and gets one of three answers:
   - **live**: the source accepted it, possibly reporting its scopes, expiry and account;
   - **dead**: the source rejected it (for example a 401);
   - **unknown**: the source could not be reached or gave an unexpected answer.
3. Credroster compares the answer with the spec:

| Source answer | Result |
|---|---|
| live, scopes reported and **exactly equal** to the spec's scopes | **Active**, verified |
| live, scopes reported but different (missing **or** extra) | **Rejected** on first check; **Degraded** later |
| live, scopes not reported | **Active**, attested, only if the spec allows unverified credentials; otherwise **Rejected** / **Degraded** |
| dead | **Rejected** on first check; later **Revoked** (or **Expired** when its known expiry has passed) |
| unknown | No change. Retried after 30 seconds, 1 minute and 2 minutes. After that, a credential that was never checked is tried every 15 minutes (`credroster.validation.pending-retry`) and shows why (`not checked yet: ...`); a checked one waits for its next scheduled check |

A rejected credential's value is deleted from the secret store straight away.

Further rules:

- **One current value per credential.** A new value for a spec is checked while the current one keeps working. Once it
  passes, the older values for that spec are revoked as *replaced by a newer value* and deleted. If it fails, nothing
  changes.
- **One account per source.** All of a person's credentials for one source must belong to the same source
  account. A token for another spec from a different GitHub user is rejected. A new value for the same spec may come
  from another account: it replaces the old one.
- **Two people, one account, is flagged.** The rule above is per person, so a person can still register a token from
  a colleague's account. When a new credential's account is already held by another owner, admins get a *shared
  source account* [notice](../tasks/notifications.md). The credential is accepted.
- **The account must not change.** If a later check reports a different account for the same credential, it becomes
  Degraded.

## Revoking at the source

Revoking a credential in Credroster always stops it being served and deletes its value. Where the source allows it,
Credroster also revokes it there: GitHub (requested through GitHub's revocation API; the next check confirms it), GitLab,
Buildkite, OpenBao and Vault (confirmed), and API key sources with a `revokeUrl`. A value replaced by a newer one is
revoked at the source too, unless its spec's **Revoke replaced values** switch is off. Each revoked value says what
happened at the source; when it could not be revoked there, revoke it yourself at the source.

Active and degraded credentials are checked again every 6 hours (`credroster.validation.interval`, an ISO-8601
duration such as `PT6H`).

## When a source's address changes

Each credential is pinned to the address its value was added under: the source's base URL, its `...Url` settings and
the headers that carry the value (`authHeader`, `authScheme`, `header.*`). Changing the name or `deadStatuses` is not an
address change.

When an admin, or an admin API key, changes the address:

- **A person's credentials** are held back. Credroster does not send their value to the new address: no checks and no
  revocation calls. Applications still read them. The owner is emailed, the credential shows *address changed*, and the
  owner confirms the new address on their Credentials page; Credroster then checks it there. Admins cannot confirm for
  a person. A revocation while a value is held is recorded as *revoking it at the source failed*: revoke it there by
  hand.
- **An identity's credentials** follow the source, since admins can reveal an identity's values anyway.
- **Values added after the change** are pinned to the new address: the person adding one agrees to it.
- Admins get a notice with the number of held credentials, and the audit log records `PROVIDER_CONFIG_SAVED` with
  `destinationChanged` and each owner's `CREDENTIAL_DESTINATION_CONFIRMED`.

To put address changes through your own change management, manage sources with the
[Terraform provider](https://github.com/credroster/terraform-provider-credroster) and review them like any other
infrastructure change. The pin is the backstop for a change that skips that review.

## Verified and attested

- **Verified**: the source reported the credential's scopes and they match the spec. GitHub classic tokens, GitLab
  tokens, tokens from a recent Forgejo, Cloudflare tokens with API Tokens Read, Buildkite tokens, OpenBao and Vault
  tokens, and Pocket ID keys that can list their account's keys can be verified, so only those sources' specs have
  scopes; the spec form hides them for other sources.
- **Attested**: the source confirmed the credential works but cannot say what it may do. The person adding it vouches
  that it matches the spec. For GitHub, a spec accepts attested credentials (fine-grained tokens) only when **Accept
  credentials the source cannot verify** is switched on; the same switch decides for a Forgejo that cannot report a
  token's scopes, for a Cloudflare token without API Tokens Read and for a Pocket ID key that cannot report its
  permissions. Gitea, Atlassian, static secret and API key specs always accept them, since nothing else is possible.

## Which addresses sources may call

Source addresses (a GitHub Enterprise base URL, an API key probe URL, any setting ending in `Url`) are set by admins,
as are issuers, secret stores, SMTP servers and audit streams, so Credroster only calls public `https` addresses:

| Addresses | Allowed |
|---|---|
| Public | Yes |
| Loopback, private (RFC 1918, `fc00::/7`), carrier-grade NAT (`100.64.0.0/10`), benchmarking (`198.18.0.0/15`) | Only for host names or networks in `CREDROSTER_ALLOWED_PRIVATE_HOSTS` |
| Link-local (`169.254.0.0/16`, `fe80::/10`), cloud metadata services (`169.254.169.254`, `100.100.100.200`, `168.63.129.16`, `fd00:ec2::254`), `0.0.0.0/8`, multicast | Never |

IPv4 addresses inside IPv6 (`::ffff:10.0.0.1`, NAT64 `64:ff9b::a9fe:a9fe`) count as the IPv4 address they carry.
The rule is checked when an address is saved and each time it is used, and again when the client actually resolves the
name to connect: a name that resolved to a public address when it was checked and to an internal one a moment later
(DNS rebinding) is refused then. Plain `http` is allowed only to host names on the list. For local development and
tests, `credroster.sources.allow-private-hosts: true` allows every private address and `http`; link-local and metadata
addresses stay refused.

## Adding a source

Sources are Java classes implementing `dev.credroster.source.CredentialSource` (see
[architecture](../../develop/architecture.md)). An adapter only reports facts (`Inspection`); the rules above live in
`VerdictEvaluator` and `CredentialValidator`, so every source is judged the same way.
