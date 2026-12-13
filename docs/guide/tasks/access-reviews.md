# Access reviews

An access review asks the owner of each credential whether they still need it. Owners confirm or revoke; whatever
nobody answers for by the deadline is revoked or flagged, as the admin chose when starting the review. The review, what
each owner was shown and what they answered, is kept as evidence for auditors (SOC 2 CC6.2 and CC6.3, ISO 27001 A.5.18
ask for exactly this).

## Starting a review

**Audit and discovery → Access reviews → Start a review**:

- **Name**, for example "Q4 2026 access review".
- **Covers**: all credentials, or one source's (for example every GitHub token).
- **Deadline**: owners answer by the end of that day. At least a day and at most 90 days away.
- **At the deadline**, credentials nobody answered for are either:
  - **Flagged**: nothing is revoked. They are listed on the review, and the credential shows "flagged in <review>" until
    a later review settles it or the value is replaced. An admin decides what to do.
  - **Revoked**: revoked in Credroster and, where the source allows it, at the source. Applications reading them stop
    working. The form says how many credentials could be revoked.

The form shows how many credentials and owners the review covers. Only one review can be open over the same
credentials at a time: a review of all credentials, or of the same source, has to close or be cancelled first.

A review covers each active owner's **current** credential for each spec (the one applications get). Values still being
checked are left out, and so are people who are deactivated: offboarding already handled them. Credentials of archived
specs are included: they are still access.

When the review starts, Credroster records what each owner will be shown: the spec and its scopes, the source account,
whether the scopes were checked with the source, and the applications reading it. That record never changes, even if the
spec or the readers do later: it is what the owner answered about.

## Answering

**Owners** see a banner on their credentials page: "2 credentials to review by 9 December". **Review** lists each
credential with what it can do and what reads it:

- **Still needed** confirms it.
- **Revoke** revokes it now, after a confirmation that names the applications that stop working.

An owner who confirmed can still revoke before the deadline; a revocation cannot be taken back.

The question is about the access, not one value: if the owner adds a new value during the review, their answer applies to
whichever value is current when they give it.

**Credentials owned by an identity** are answered by any admin on the review's page (**Answer**).

**An admin can answer for a person**, for example someone on leave, with a note saying why. The review shows the item as
answered by that admin for the owner, with the note.

## Reminders

Owners are emailed when the review starts, and reminded 7 days and 1 day before the deadline if they still have
unanswered credentials (each reminder once; a review that starts inside a reminder's window skips it). Admins get a
notice in Credroster while the review is open, and the email channels subscribed to access reviews get an email. Email
needs [notifications](notifications.md) set up; without it, the banner on the credentials page still asks.

## At the deadline

Credroster closes the review at its deadline (or when an admin chooses **Close now**):

- An unanswered credential whose access has already ended (revoked, expired, its owner offboarded) is recorded as
  **already gone**.
- Otherwise it is **revoked** (by the "Access review" system account, as the audit log shows) or **flagged**.
- If a source cannot be reached, Credroster tries again for a few minutes; what still cannot be revoked is recorded as
  **could not be revoked**, for an admin to revoke by hand.

The **Outcome** on the review's page then shows the count of each answer, who answered none of theirs, and, first,
credentials revoked at the deadline that applications had read in the day before: the ones to replace first. Admins get
a notice and the email channels an email with the same.

A closed review cannot be changed.

## Cancelling

**Cancel review** leaves unanswered credentials as they are. Answers already given stand (revocations already happened).
The review is kept, marked cancelled, with who cancelled it.

## Evidence

Each review keeps: who started it, when, what it covered, its deadline and deadline action; for each credential, what the
owner was shown, the answer, who gave it (and whether an admin answered for the owner, with the note), when, and what
the source said when it was revoked. The audit log records `ACCESS_REVIEW_STARTED`, `ACCESS_REVIEW_DECIDED` (each
answer, with the owner as subject, so it appears in their own trail), `CREDENTIAL_REVOKED`, `ACCESS_REVIEW_CLOSED` and
`ACCESS_REVIEW_CANCELLED`.

## Configuration

| Setting | Default | Meaning |
|---|---|---|
| `credroster.access-reviews.remind-interval` | `PT6H` | How often Credroster checks for reminders to send |
