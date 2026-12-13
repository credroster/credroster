# Responding to a leak

Found a token or key where it should not be, in a public repository, a log, a ticket or a chat? **Audit and discovery → Leaks**
tells you whose it is, what it can do and what uses it, and lets you revoke it.

## Look it up

Paste the value and choose **Look up**. Credroster compares it by fingerprint: the value is sent once for the lookup and
is not kept, in the browser or on the server. The audit log records that a check was made and how many matches it
found (`LEAK_CHECKED`), never the value.

Credroster recognises:

- **Credentials**, in any state. Credentials that were revoked, replaced or rejected keep their fingerprint, so an old
  value that leaks is still identified, along with the fact that it is already revoked in Credroster.
- **Exchange tokens** (`cst_...`).

A value Credroster does not know is not one it holds; revoke it at the service it belongs to.

## What you see

For a credential: the spec and its key, the owner (a person or an identity, and whether they are still active),
the source account, its state, and the applications reading it (see
[who depends on what](../../develop/design.md#who-depends-on-what)).

For an exchange token: the application it was created for and the person who created it.

## Revoke and replace

1. **Revoke**: the credential is deleted from Credroster and, where the source allows it, revoked there (GitHub,
   GitLab, API key sources with a `revokeUrl`; see [Sources](../sources/README.md#revoking-at-the-source)).
   For an exchange token, **Revoke token**.
2. **Replace**:
   - a person's credential: ask them to add a new value for the spec on their **Credentials** page;
   - an identity's credential: open it on **Identities** and add the new value on its **Credentials** tab;
   - an exchange token: its creator creates a new one for the application.

   Applications reading the spec get the new value as soon as it passes its check.
3. If the credential was already revoked in Credroster but still works at the source, revoke it at the source.

## How fingerprints work

Each credential value gets an HMAC-SHA256 fingerprint when it is added. The key is random and kept in Credroster's own
secret store, not in the database, so the database alone cannot be used to test guesses. Credentials added before
fingerprints existed get one on their next check (within 6 hours).

## Coming next

GitHub's secret scanning partner program can report tokens it finds in public code to the issuing service. Reporting
leaked Credroster exchange tokens to Credroster that way is on the roadmap.
