# Static secrets

Source id: `static`.

For a secret no service can check: a database password, a signing key, a webhook secret, a key for an API with no
endpoint to call. Credroster stores and serves the value like any other credential but **never sends it anywhere**.
Every value counts as working and is **attested** by the person who adds it.

Use a source that checks the value whenever one exists, including an [API key source](api-key.md) when the service has
a URL a key can call. A static secret gives up what those checks catch:

| Checked for other sources | For a static secret |
|---|---|
| The value works | Not checked: a wrong or revoked value stays **Active** |
| Its scopes | None: specs for this source have no scopes |
| Its expiry | Not known, so no expiry warnings |
| Which account it belongs to | Not known, so the [one account per source](README.md#how-validation-works) rule does not apply |
| Revoking at the source | Not possible: revoke or rotate it where it is used |

What still works: storing the value in the secret store, reading it with exchange tokens and workload identity, the
audit log, replacing a value with a newer one, revoking it in Credroster (it stops being served and its value is
deleted), access reviews and offboarding.

## Configure the source

Nothing to configure: the source is always available.

## Define a spec

**Secrets → Specs → Add spec**, source **Static secret (not checked)**. Specs have no scopes and always accept attested
credentials. Use the spec's instructions to say where the secret comes from and how to create or rotate it; the guide
shows them, followed by a reminder that Credroster cannot check the value.

## How validation works

A new value becomes **Active**, attested, as soon as it is checked, without any outbound call. Later checks change
nothing.
