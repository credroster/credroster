# Concepts

The words Credroster uses, and how they fit together. The design behind them, with the data model and the decisions, is
in [design](../develop/design.md).

```
spec ──(a person or identity adds a value)──► credential ──(stored in)──► secret store
                                                  │
                    exchange token or workload ◄──┘ reads it from GET /api/v1/credentials/{spec-key}
```

## The organization

Everything belongs to an **organization**. Credroster runs with one, the default organization. People whose email is
on its domain (**Site settings → General**) join by signing in. Without a domain, only people an admin added, people SCIM
provisioned, bootstrap admins and admin-group members get in, unless `CREDROSTER_OPEN_SIGNUP` lets in anyone the identity
provider does. The email must be verified by the identity provider.

**Admins** are members of an admin group (identity provider groups or roles), people made admin on **People and
workloads → Admins** or **Users**, and the bootstrap admins in the configuration (`CREDROSTER_ADMINS`). Admins define specs,
configure sources and settings, and manage identities. See [Keycloak](setup/keycloak.md) and the
[configuration reference](configuration.md).

## People and identities

- A **person** signs in. Their credentials are their own: Credroster shows a value only to its owner. An admin can
  revoke it but has no way in Credroster to read it. See [who can read values](#who-can-read-values) for what that does
  and does not cover.
- An **identity** is a service identity for a team, an application or an agent. It never signs in. Any admin can add,
  read and revoke its credentials and give out access to it. Workloads and applications act as identities. An identity
  can be deactivated, never deleted, so the audit trail always has it.
- A **team** comes from the identity provider: a group, or a claim of your own, in the sign-in token, or a SCIM group.
  It owns **shared credentials** for accounts several people use. Its members read them; its **team admins**, members
  that a global admin picked, add and rotate them. Who is in a team is only what the identity provider says. See
  [teams and shared credentials](tasks/teams.md).

## Who can read values

Credroster has to read the values it holds: it checks each one against its source and hands it to applications. So
whoever controls Credroster, or the store the values are in, can read them too. Credroster can only decide what its own
roles allow.

| Who | Can read a person's value? | Kept in check by |
|---|---|---|
| The person | Yes, their own, in the app or with the CLI. | Credroster's audit log records every read. |
| A team's members | Not a person's value: only the team's shared credentials, while the identity provider says they are in the team. | The identity provider's groups or SCIM; every read is audited with who read it. |
| A Credroster admin, or an admin API key | No: Credroster gives them no way to see it. Pointing a source somewhere else does not work either: each credential is pinned to the address it was added under, and after a change Credroster stops sending a person's value (no checks, no revocation) until that person confirms the new address. See [sources](sources/README.md#when-a-sources-address-changes). | Credroster's roles, the pin, and the audit log. |
| Applications and workloads | Only the specs their exchange token or trust policy names, and only the values of the person or identity it acts for. | Exchange tokens and trust policies; every read is audited. |
| Whoever operates the secret store | Yes, directly in the store. | The store's own access rules and audit log, not Credroster. See [restricting access to the store](setup/secret-stores.md#restricting-access-to-the-store). |
| Whoever runs Credroster (the deployment, its configuration, its store credentials and cloud identity) | Yes: they can use Credroster's own access. | Your platform's access control. |

Admins can read identities' and teams' values, as their owners: every read is audited.

So keep the people who run the store and the server few, separate from Credroster's admins where you can, and audited.
The [threat model](threat-model.md) goes through each part of a deployment and what it would give an attacker.

## Sources

A **source** is the service a credential belongs to: GitHub, GitLab, Gitea, Forgejo, or any HTTP API that takes a key
(an API key source, one per service). The source decides how Credroster checks a credential. See
[sources](sources/README.md).

## Specs

A **credential spec** is what an admin declares: "a GitHub token with `read:packages` only". It has a **key** (the name
applications use, for example `deploy-key`), a source, the **scopes** the credential must have where the source can
report them, instructions for the person creating it, and whether credentials the source cannot verify are accepted.

Changing a spec's scopes, or whether it accepts credentials the source cannot verify, checks all of its credentials
again at once, in the background (see [checks](#checks)). Renaming it or changing its description or instructions
does not. There is no spec version: a credential is always checked against the spec as it is now.

A spec nothing uses can be deleted. A spec with credentials can be **archived** once none of them is live: it takes no
new credentials, tokens or trust policies, but keeps its key and history.

## Credentials

A **credential** is a person's or identity's value for one spec. People create it at the source by following the
spec's guide (a link that opens the source's page with the scopes filled in, where the source supports it) and paste
it into Credroster.

- **One current value.** Adding a new value keeps the current one working until the new one passes its check; then the
  older values are revoked (also at the source, unless the spec turns that off) and deleted. A value that fails changes
  nothing. This is how a credential is rotated without a redeploy.
- **One account per source.** A person's credentials for one source must all belong to the same account there. Two
  people holding the same account (a colleague's or a shared token) is allowed, but admins get a *shared source
  account* [notice](tasks/notifications.md). Shared secrets, owned by a team rather than a person, are on the
  [roadmap](../roadmap.md).
- **Values are never in Credroster's database**: they are in the organization's [secret store](setup/secret-stores.md).

### States

| State | Meaning | Served to applications |
|---|---|---|
| Pending | Added, not checked yet | no |
| Active | Passed its check | yes |
| Rejected | Failed its first check; the value is deleted | no |
| Degraded | A later check found it no longer matches its spec, or its account changed | no |
| Expired | The source refuses it and its known expiry has passed | no |
| Revoked | Revoked in Credroster, replaced by a newer value, or found dead at the source | no |

### Checks

Credroster checks a credential with its source when it is added, and every 6 hours after
(`credroster.validation.interval`). It also checks it at once, within seconds:

- when an admin changes its spec's scopes or whether the spec accepts credentials the source cannot verify. Credentials
  that no longer match become Degraded and stop being served then, not hours later.
- when someone presses **Check again** on a value (or calls `POST /api/credentials/{id}/recheck`): after fixing a
  token's scopes at the source, a Degraded value becomes Active again without adding a new one. Its owner, any admin,
  and a team's admins (for the team's values) may ask, the same people who may revoke it. Team members may not.

A check asked for early replaces the scheduled one: the next scheduled check comes 6 hours after it. While a check is
waiting or running, the app shows *checking with the source*. Every check is audited (`CREDENTIAL_VALIDATED`); asking
for one is audited too (`CREDENTIAL_RECHECK_REQUESTED`, and `SPEC_RECHECK_STARTED` with the number of credentials when
a spec change starts them). A value held back because its source's address changed is checked again once its owner
confirms the new address, not before. A source that cannot be reached never changes a state; the check is retried.

### Verified and attested

- **Verified**: the source reported the credential's scopes and they are exactly the spec's (GitHub classic tokens,
  GitLab tokens, tokens from a recent Forgejo).
- **Attested**: the source confirmed the credential works but cannot say what it may do (API keys, Gitea, GitHub
  fine-grained tokens). The person adding it vouches for it, and the spec must allow it.

## Reading credentials

Applications read a credential's current value with `GET /api/v1/credentials/{spec-key}`, authenticated one of three
ways:

- An **exchange token** (`cst_...`): created by a person (or by an admin for an identity) for one application, for a
  listed set of specs, with an expiry. It reads that owner's credentials. Its value is shown once.
- A **workload's own OIDC token**: a CI job, a Kubernetes pod or an agent sends the token its platform gives it. A
  **trust policy** on an identity says which tokens are accepted (issuer, audience, claims) and which specs they may
  read, so nothing is stored with the workload. See [workload identity](tasks/workload-identity.md).
- A **CLI session** (`css_...`): a person signs the [`credroster` CLI](tasks/cli.md#sign-in-with-your-browser) in with
  their browser. It reads every credential that person holds, for a few hours.

Every read is audited. Credroster uses the reads to show **who depends on what**: which applications read each
credential, and when they last did.

## When something goes wrong

- **Offboarding** a person revokes everything they hold, at the source where possible, and lists the applications that
  need a new owner. [SCIM](setup/scim.md) can start it from the identity provider. See [offboarding](tasks/offboarding.md).
- **Leak response** finds a pasted value's credential or exchange token by fingerprint, without storing it, and leads to
  revoke and replace. See [responding to a leak](tasks/leaks.md).

## Governance

- [Notifications](tasks/notifications.md): owners are emailed about their own credentials and tokens; admins see notices
  and email channels get organization-wide events.
- [Access reviews](tasks/access-reviews.md): owners confirm or revoke each credential they hold, with the result kept
  as evidence.
- [The audit log](tasks/audit.md): every action and every read, with export, SIEM streaming and retention.
