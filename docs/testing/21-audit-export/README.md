# 21. Audit export, streaming and retention

Checks the Audit page's filters and exports, a read-only API key pulling the log, streaming to a local SIEM stand-in over
HTTP and syslog, and retention. See [the audit log](../../guide/tasks/audit.md).

## Setup

- [00-environment](../00-environment/README.md). Do a few things first so the log has entries: add a credential,
  revoke it, create an exchange token.
- An HTTP and syslog receiver: Vector with the configuration in
  [the audit log page](../../guide/tasks/audit.md#trying-it-against-a-siem-yourself), started with
  `docker run --rm -v $PWD/vector.toml:/etc/vector/vector.toml -p 8687:8687 -p 5514:5514 timberio/vector`.

## Steps

1. **Filters.** Audit and discovery → Audit log. Choose *Last day*, the action `CREDENTIAL_REVOKED`, then *Warnings only*.
   **Expect:** only matching entries; each shows its severity and who acted (an application's reads show
   "application"). **fields** shows the entry's data. **Load more** appears when there are more than 100.
2. **CSV export.** Export → CSV.
   **Expect:** a file `credroster-audit-<org>-<from>-<to>.csv` that opens in a spreadsheet with one row per entry. An
   application named `=1+1` (create an exchange token with that name first) shows as text, not 2.
3. **JSON export.** Export → JSON lines, then `jq -s length` on the file.
   **Expect:** one JSON object per line, oldest first. The Audit page now has an `AUDIT_EXPORTED` entry with the count.
4. **Read-only key.** Site settings → API keys → Create key, *Read the audit log only*. Then
   `curl -H "Authorization: Bearer cat_…" "http://localhost:8080/api/v1/admin/audit?limit=5"`, and again with
   `after=` set to the `X-Next-Cursor` header from the first answer (`curl -i`).
   **Expect:** five lines, then the next ones. The same key gets `403` from
   `curl -X PUT -H "Authorization: Bearer cat_…" http://localhost:8080/api/v1/admin/identities/x`.
5. **HTTP stream.** Audit and discovery → Retention and streams → Add stream: *Any HTTP receiver*, URL
   `http://localhost:8687/`, no header. **Test**. **Expect:** Vector prints the `AUDIT_STREAM_TEST` entry. Within a
   minute of new activity (revoke something), Vector prints it too, about 30 seconds after it happened. The stream shows
   when it last sent and 0 waiting.
6. **Receiver down.** Stop Vector, revoke something, wait a minute.
   **Expect:** the stream shows the error and the entries waiting. Start Vector again: the backlog arrives, each entry
   once, and the error clears.
7. **Syslog.** Add a stream: syslog, host `localhost`, port `5514`, transport TCP, minimum severity *Warnings only*.
   Revoke something.
   **Expect:** Vector prints a syslog message whose severity is warning and whose message is the entry's JSON;
   non-warnings are not sent.
8. **Retention.** Audit and discovery → Retention and streams → Retention → Edit: 90 days.
   **Expect:** a confirmation that older entries will be deleted from tomorrow; after saving, "Not before" tomorrow.
   With a stream disabled and another enabled but stopped, the page says which stream holds deletion back.
9. **Back to forever.** Edit retention: keep forever.
   **Expect:** nothing is scheduled for deletion.

## Clean up

Delete the streams and the read-only key; stop Vector.
