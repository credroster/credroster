# The audit log

Credroster records every action in an organization's audit log: who did what, to what, when, and the facts of it. This
page describes what an entry holds, how to export it, how to forward it to a SIEM, and how long it is kept.

## What an entry holds

Exports, streams and the versioned API all carry an entry in the same shape (`schema` 1). Parsers can rely on it:
fields are only ever added, and a change to existing ones would raise `schema`.

```json
{
  "id": "6f0c…",
  "time": "2026-11-25T10:14:03.512Z",
  "organization": "default",
  "action": "CREDENTIAL_REVOKED",
  "severity": "warning",
  "actor": {"type": "person", "id": "3a1e…", "name": "Dana Kim"},
  "subject": {"id": "91bd…", "name": "Lee Park"},
  "target": {"type": "credential", "id": "c7aa…"},
  "data": {"sourceRevocation": "REVOKED"},
  "detail": "source: REVOKED",
  "schema": 1
}
```

- **`actor.type`** is who acted: `person`; `token` (an application with an exchange token, named after the
  application); `workload` (a workload let in by a trust policy, named `workload: <policy>`); `api-key` (automation with
  an admin API key, named `API key: <name>`); `system` (Credroster acting for SCIM or an access review); or `credroster`
  (Credroster by itself, for example a credential check).
- **`subject`** is the person or identity acted on, if any.
- **`data`** holds the action's facts as fields (below), for SIEM rules to match on. Entries written before structured
  data existed have none.
- **`detail`** is the sentence the Audit page shows.
- Names are looked up when the entry is read, so a renamed person shows their current name; the `id` always identifies
  them.
- No entry ever holds a credential value, a fingerprint, a token or a password.

### Severity

Each action has a severity, using syslog's names: **`info`** for routine activity (reads, submissions, checks that
pass), **`notice`** for changes to configuration and access and for sensitive reads, **`warning`** for access removed or
something needing attention. A few depend on what happened: a check that degraded a credential is a warning, one that
passed is info; a leak lookup that matched is a warning. Streams send it as the syslog severity, and JSON carries it as
`severity`.

### Actions

The catalogue below is checked against the code by a test, so it is complete.

`CREDENTIAL_READ_REFUSED` covers callers Credroster can name. A refusal it cannot pin on anyone (a token value that matches
no token, a JWT from an issuer nobody configured) is not audited, so a stranger cannot fill the log; it is an INFO line
in the server log.

| Action | What happened | Severity | Fields in `data` |
|---|---|---|---|
| `CREDENTIAL_SUBMITTED` | A value was added for a credential | info | `spec`, `specName` |
| `CREDENTIAL_VALIDATED` | A credential was checked with its source | depends | `from`, `to`, `verdict`, `reason` |
| `CREDENTIAL_REPLACED` | An older value was revoked because a newer one passed its check | info | `by`, `reason` |
| `CREDENTIAL_REVEALED` | A person was shown a credential's value | notice | — |
| `CREDENTIAL_DESTINATION_CONFIRMED` | A credential's owner agreed to send it to its source's new address | notice | `source`, `hosts` |
| `CREDENTIAL_READ` | An application, workload or CLI session read a credential's value | info | `application`, `via`, `team` |
| `CREDENTIAL_READ_REFUSED` | A known caller was refused a credential: a token outside its specs, a revoked or expired token or CLI session, a workload token no trust policy accepts, or a reveal of someone else's value | warning | `application`, `via`, `spec`, `reason` |
| `CREDENTIAL_REVOKED` | A credential was revoked in Credroster | warning | `sourceRevocation` |
| `CREDENTIAL_RECHECK_REQUESTED` | Someone asked for a credential to be checked with its source again now | info | `spec` |
| `EXCHANGE_TOKEN_CREATED` | An exchange token was created | info | `application`, `expiry` |
| `EXCHANGE_TOKEN_REVOKED` | An exchange token was revoked | warning | `application` |
| `CLI_SESSION_CREATED` | A person signed the CLI in with the browser | info | `client`, `expiry` |
| `CLI_SESSION_REVOKED` | A CLI session was ended | info | `client` |
| `API_KEY_CREATED` | An admin API key was created | notice | `name`, `scope`, `expiry` |
| `API_KEY_REVOKED` | An admin API key was revoked | warning | `name` |
| `ORGANIZATION_CREATED` | An organization was created | notice | `code` |
| `PERSON_ADDED` | An admin added a person | notice | `email`, `admin` |
| `USER_PROVISIONED` | A person was added on first sign-in or through SCIM | notice | `email` |
| `USER_ADMIN_CHANGED` | A person was made an admin, or stopped being one | notice | `admin` |
| `USER_RENAMED` | A person, identity or team was renamed | notice | `name` |
| `USER_STATUS_CHANGED` | A person, identity or team was deactivated or reactivated | notice | `status` |
| `IDENTITY_CREATED` | An identity was created | notice | `name` |
| `USER_OFFBOARDED` | A person was offboarded | warning | `credentials`, `tokens`, `applications`, `manualRevocations` |
| `SCIM_TOKEN_GENERATED` | The SCIM token was generated | notice | — |
| `SCIM_TOKEN_REVOKED` | The SCIM token was revoked | warning | — |
| `SCIM_USER_LINKED` | A person who was already in Credroster was linked to the identity provider over SCIM | notice | `email`, `externalId` |
| `SCIM_GROUP_CREATED` | The identity provider created a group over SCIM | info | `name`, `members` |
| `SCIM_GROUP_UPDATED` | The identity provider changed a group over SCIM | info | `name`, `members` |
| `SCIM_GROUP_DELETED` | The identity provider deleted a group over SCIM | info | `name` |
| `SESSIONS_ENDED` | An admin ended a person's browser and CLI sessions | warning | `browserSessions`, `cliSessions` |
| `TEAM_SETTINGS_CHANGED` | The rule for what makes a team was changed | notice | `enabled`, `claim`, `prefix` |
| `TEAM_CREATED` | A team was created from a value the identity provider sent | notice | `team`, `value`, `source` |
| `TEAM_SCIM_LINKED` | A global admin linked a team to a SCIM group, or it stopped following one (unlinked, or the group was deleted) | notice | `team`, `group`, `linked` |
| `TEAM_MEMBERSHIP_CHANGED` | A person joined or left a team, as the identity provider says | info | `team`, `change`, `source` |
| `TEAM_ADMIN_ASSIGNED` | A person was made a team admin | notice | `team` |
| `TEAM_ADMIN_REMOVED` | A person stopped being a team admin | notice | `team`, `reason` |
| `LEAK_CHECKED` | A value was looked up as leaked | depends | `credentialsMatched`, `tokenMatched` |
| `SPEC_CREATED` | A spec was created | notice | `spec`, `name` |
| `SPEC_UPDATED` | A spec was changed | notice | `name`, `scopes`, `allowUnverified`, `revokeReplaced` |
| `SPEC_RECHECK_STARTED` | A spec's scopes or verification rule changed, so its credentials are checked again now | notice | `name`, `credentials` |
| `SPEC_DELETED` | A spec was deleted | notice | `name` |
| `SPEC_ARCHIVED` | A spec was archived | notice | `name` |
| `SPEC_UNARCHIVED` | A spec was brought back | notice | `name` |
| `PROVIDER_CONFIG_SAVED` | A source's settings were saved | notice | `baseUrl`, `destinationChanged` |
| `API_KEY_PROVIDER_CREATED` | An API key source was created | notice | `name`, `preset` |
| `API_KEY_PROVIDER_DELETED` | An API key source was deleted | notice | — |
| `WORKLOAD_ISSUER_CREATED` | An OIDC issuer was configured | notice | `name`, `family`, `url` |
| `WORKLOAD_ISSUER_DELETED` | An OIDC issuer was removed | notice | `name` |
| `TRUST_POLICY_CREATED` | A workload trust policy was created | notice | `name`, `issuer`, `audience`, `claims`, `maxTokenAgeMinutes`, `enabled` |
| `TRUST_POLICY_UPDATED` | A workload trust policy was changed | notice | `name`, `issuer`, `audience`, `claims`, `maxTokenAgeMinutes`, `enabled` |
| `TRUST_POLICY_DELETED` | A workload trust policy was deleted | notice | `name` |
| `PROFILE_SETTINGS_UPDATED` | The organization's profile was changed | notice | `name`, `domain`, `contactName`, `contactEmail` |
| `ADMIN_GROUPS_UPDATED` | The admin groups were changed | notice | `groups` |
| `SECRET_STORE_SETTINGS_UPDATED` | The secret store was changed | notice | `mode`, `uri`, `mount`, `settings`, `secretsChanged` |
| `SECRET_STORE_TESTED` | The secret store was tested | info | `mode`, `ok` |
| `TOKEN_SETTINGS_UPDATED` | Exchange token lifetimes were changed | notice | `maxHours`, `defaultHours` |
| `NOTIFICATION_SETTINGS_UPDATED` | Email settings were changed | notice | `emailConfigured`, `host`, `port`, `security`, `ownerEmails`, `passwordChanged` |
| `NOTIFICATION_CHANNEL_CREATED` | An email channel was added | notice | `name`, `address`, `events`, `enabled` |
| `NOTIFICATION_CHANNEL_UPDATED` | An email channel was changed | notice | `name`, `address`, `events`, `enabled` |
| `NOTIFICATION_CHANNEL_DELETED` | An email channel was removed | notice | `name`, `address` |
| `ADMIN_NOTICE_DISMISSED` | An admin dismissed a notice | info | `event`, `title` |
| `ACCESS_REVIEW_STARTED` | An access review started | notice | `name`, `scope`, `source`, `deadline`, `deadlineAction`, `items` |
| `ACCESS_REVIEW_DECIDED` | A credential in an access review was confirmed or revoked | depends | `review`, `spec`, `decision`, `onBehalf`, `note` |
| `ACCESS_REVIEW_CLOSED` | An access review closed | notice | `name`, `counts` |
| `ACCESS_REVIEW_CANCELLED` | An access review was cancelled | notice | `name` |
| `AUDIT_EXPORTED` | The audit log was exported | notice | `format`, `from`, `to`, `filters`, `rows` |
| `AUDIT_EXPORT_FAILED` | An audit log export broke off | warning | `format`, `from`, `to`, `rows`, `error` |
| `AUDIT_RETENTION_UPDATED` | How long the audit log is kept was changed | depends | `from`, `to` |
| `AUDIT_PURGED` | Audit entries older than the retention were deleted | warning | `cutoff`, `deleted` |
| `AUDIT_STREAM_CREATED` | An audit stream to a SIEM was added | notice | `name`, `kind`, `target`, `enabled` |
| `AUDIT_STREAM_UPDATED` | An audit stream was changed | notice | `name`, `kind`, `target`, `enabled`, `secretChanged` |
| `AUDIT_STREAM_DELETED` | An audit stream was removed | warning | `name`, `kind`, `target` |
| `AUDIT_STREAM_TEST` | A test record was sent to an audit stream | info | `name`, `ok` |

## The Audit page

**Audit and discovery → Audit log** shows the log newest first, 100 at a time (**Load more** for older), with filters: a
date range, actions, and a minimum severity. **fields** on a row shows its `data`.

## Exporting

**Export** on the Audit page downloads what the filters select, oldest first:

- **CSV**, for spreadsheets. Columns: `id, time, organization, action, severity, actor_type, actor_id, actor_name,
  subject_id, subject_name, target_type, target_id, detail, data` (`data` as JSON). A cell that a spreadsheet would run
  as a formula (starting with `=`, `+`, `-` or `@`) is prefixed with `'`.
- **JSON lines**, one entry per line, for SIEMs and `jq`.

An export covers at most 400 days; without a start date, the last 400 days. It is streamed, so large exports do not
strain the server, and it is itself audited (`AUDIT_EXPORTED`, with the filters and the number of entries).

The same is available as `GET /api/admin/audit/export?format=csv|json&from=…&to=…&action=…&minSeverity=…`.

## Pulling with an API key

A SIEM or compliance tool can pull the log through the versioned API with an admin API key. Create a **read-only** key
for it: Site settings → API keys → Create key → *Read the audit log only* (`audit:read`). Such a key can read the audit log
and nothing else; every other versioned endpoint refuses it.

```
curl -H "Authorization: Bearer cat_…" "https://credroster.example.com/api/v1/admin/audit?from=2026-11-01&limit=1000"
```

The answer is JSON lines, oldest first. If there is more, the `X-Next-Cursor` response header holds where to continue:
pass it back as `after=` on the next call. Keep the last cursor to pull only new entries next time. The filters are the
export's.

## Streaming to a SIEM

Audit and discovery → Retention and streams → **Streams** forwards entries as they are written.

- **HTTP**: entries are POSTed as JSON lines (`application/x-ndjson`), with a header of your choice (for example
  `Authorization: Splunk <token>` for Splunk's HTTP Event Collector raw endpoint, `/services/collector/raw`), optionally
  gzipped. Any `2xx` answer is success. Vector, Fluent Bit and Logstash HTTP inputs read this too.
- **Syslog**: RFC 5424 messages over TLS (RFC 5425, usually port 6514), or over plain TCP or UDP to a host in
  `CREDROSTER_ALLOWED_PRIVATE_HOSTS` (or in development). Frames are octet-counted over TCP and TLS. The facility is
  `auth` (4), the severity the entry's, the APP-NAME `credroster`, the MSGID the action, and the message the entry's JSON.
- A stream can be limited to some actions, or to a minimum severity.
- A **CA certificate** can be given for a receiver with a private or self-signed certificate.
- The header's value (an ingest token) is kept in Credroster's own secret store and never shown again.
- **Test** sends one `AUDIT_STREAM_TEST` entry at once and says what the receiver answered.

How it behaves:

- **About 30 seconds behind.** An entry's time is when it was written, not when its transaction committed. Credroster
  sends only entries more than 30 seconds old, so a slow transaction commits before the stream passes its time.
- **At least once.** A batch is marked sent after the receiver accepts it. If Credroster stops in between, the batch is
  sent again; every entry carries its `id`, so the SIEM can drop duplicates.
- **Several instances.** Each stream is forwarded by one instance at a time, and its position moves only if no other
  run moved it first.
- **When the receiver is down,** the entries wait (the stream shows how many and the error) and are retried, backing off
  to every five minutes. After an hour, admins get a notice and the email channels subscribed to *An audit stream to a
  SIEM has been failing for an hour* get an email; the next delivery clears it.
- **A new stream** starts now, or from a date up to 400 days back to send older entries too.

| Setting | Default | Meaning |
|---|---|---|
| `credroster.audit.forward-settle` | `PT30S` | How old an entry must be before it is sent |
| `credroster.audit.forward-interval` | `PT10S` | How often each stream checks for new entries |
| `credroster.audit.forward-batch` | `500` | Entries per request |
| `credroster.audit.forward-budget` | `PT30S` | How long one run keeps sending while there is a backlog |

## Retention

Audit and discovery → Retention and streams → **Retention**: keep entries forever (the default), or for a number of
days, at least 90 (Credroster itself reads the last 30 days, and auditors usually ask for 90 or more).

- Older entries are deleted once a day, in batches, and the deletion is recorded (`AUDIT_PURGED`, with the cutoff and
  the count).
- Nothing is deleted until a day after a change, so a mistake can be undone first. Shortening retention asks for
  confirmation.
- Entries an enabled stream has not sent yet are never deleted; the page says when a stream is holding deletion back.
- Retention covers the audit log only. Offboarding reports and access reviews are kept.

`credroster.audit.purge-interval` (default `P1D`) sets how often deletion runs.

## Terraform

Retention and streams can be managed with the
[Terraform provider](https://github.com/credroster/terraform-provider-credroster):

```hcl
resource "credroster_audit_settings" "this" {
  retention_days = 365
}

resource "credroster_audit_stream" "splunk" {
  name                    = "Splunk"
  kind                    = "HTTP"
  url                     = "https://splunk.example.com:8088/services/collector/raw"
  header_name             = "Authorization"
  header_value_wo         = "Splunk ${var.hec_token}" # write-only: never stored in Terraform state
  header_value_wo_version = 1                         # bump to send a new token
}
```

## Trying it against a SIEM yourself

Everything below runs locally in Docker. Credroster must be allowed to call private hosts
(`credroster.sources.allow-private-hosts=true`, which the development profile sets).

1. **See the raw bytes: `nc`.** `nc -lk 5514` prints what arrives. Add a syslog stream over TCP to `localhost:5514` and
   choose **Test**.
2. **A collector that parses both: Vector.** With this configuration (check field names against Vector's documentation),
   `docker run -v $PWD/vector.toml:/etc/vector/vector.toml -p 8687:8687 -p 5514:5514 timberio/vector` prints each entry
   it receives, parsed:

   ```toml
   [sources.credroster_http]
   type = "http_server"
   address = "0.0.0.0:8687"
   decoding.codec = "json"
   framing.method = "newline_delimited"

   [sources.credroster_syslog]
   type = "syslog"
   address = "0.0.0.0:5514"
   mode = "tcp"

   [sinks.print]
   type = "console"
   inputs = ["credroster_http", "credroster_syslog"]
   encoding.codec = "json"
   ```

3. **A real SIEM: Splunk.** Splunk's trial image (`splunk/splunk`) has the HTTP Event Collector built in; start it with
   the license and password variables its documentation lists and an `SPLUNK_HEC_TOKEN`. Add a stream with the Splunk
   preset, URL `https://localhost:8088/services/collector/raw`, and header value `Splunk <token>`; paste the CA of its
   self-signed certificate. Then search for `action=CREDENTIAL_REVOKED | stats count by actor.name`.
4. **Pulling:** `curl` the versioned endpoint with an `audit:read` key, as above.

Check that each entry arrives once (the `id` is unique), the actor is never blank, severity and `data` are searchable,
nothing secret appears, and a receiver stopped for a few minutes gets the backlog when it comes back.
