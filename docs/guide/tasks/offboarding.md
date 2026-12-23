# Offboarding

When someone leaves, **People and workloads → Users → Offboard** ends their access to everything they hold in Credroster
in one action, revokes what can be revoked at the sources, and tells you what is left to do.

## Before: see what depends on them

**Impact** on their row (and the top of the Offboard window) shows:

- every credential they hold, and the source account behind it (for example `github:alice-gh`);
- the applications reading each one through their exchange tokens, with the last read and the reads in the last 30
  days;
- which applications would stop working.

Use it to warn the owners of those applications, or to give the specs to an identity first.

## What Offboard does

In this order:

1. **Records the impact**, before anything changes, for the report.
2. **Deactivates them.** They can no longer sign in, and their exchange tokens stop working at once.
3. **Revokes their exchange tokens.**
4. **Revokes their credentials** (active, degraded and still-pending ones): the value is deleted from Credroster, and
   where the source allows it the credential is revoked there too:
   - GitHub: revocation is requested through GitHub's revocation API;
   - GitLab: revoked and confirmed;
   - API key sources: revoked if the source has a `revokeUrl`, otherwise left for you.
5. **Saves a report** and an audit entry (`USER_OFFBOARDED`).

A failure on one credential or token is recorded in the report and does not stop the rest. You cannot offboard
yourself.

## After: the report

The report opens straight away, and later from **Report** on the person's row. It shows:

- **Revoke these at the source**: credentials Credroster could not revoke at the source. Revoke them there by hand
  (the account is listed). Until then they still work outside Credroster.
- **Applications that need a new owner**: each application and the spec key it read. They have stopped getting values.
  To restore one, give the spec to an identity: **Identities → New identity**, then add a value on its **Credentials**
  tab and create an exchange token on its **Exchange tokens** tab (or a trust policy for a workload on **Trust
  policies**).
- Every credential with what happened at its source, and every token.

## Ending someone's sessions

To sign someone out without offboarding them, open the **⋮** menu on their row on **People and workloads → Users** and
choose **End sessions**. Their browser sessions and CLI sessions end, and nothing else changes: their credentials,
tokens and admin rights stay. The next time they sign in, Credroster reads their groups from the identity provider
again. Use it after removing someone from a group (an admin group, for example) when changes would otherwise wait for
their session to end. You cannot end your own sessions this way: log out instead. It is audited as `SESSIONS_ENDED`.

## Identities

Identities (the service identities that workloads and applications act as) are not offboarded and cannot be deleted; they
are switched off with **Deactivate** on their page, which refuses every read by a workload or exchange token acting as them.
Their credentials stay, so an admin can switch them on again.

## Automatically, from the identity provider

With [SCIM provisioning](../setup/scim.md), deactivating or deleting a person in your identity provider starts the same
offboarding automatically. The report says it was started by **Identity provider (SCIM)**.
