# Notifications

Credroster tells people when something needs them: a credential about to expire, a credential the source no longer
accepts, someone offboarded by the identity provider. It does so in three ways:

- **People are emailed about their own** credentials and exchange tokens.
- **Admins see notices in Credroster.** Organization-wide events show as a banner at the top of every page for every
  admin until one of them dismisses the notice, or Credroster sees it no longer needs attention. This works without any
  setup, and reaches admins who are admins through an identity provider group too.
- **Email channels** receive organization-wide events by email: a team mailbox or list such as `security-alerts@`,
  with the events it wants.

Everything is set up on **Site settings → Notifications**.

## What is sent to whom

| Event | When | The owner, by email | Admins: notice and channels |
|---|---|---|---|
| Credential expiring | 14 days before its expiry, and again 3 days before | yes | only for an identity's credential |
| Credential expired | a check finds it expired | yes | only for an identity's credential |
| Credential degraded | a check finds an active credential no longer matches its spec or account, or its value is missing | yes | yes |
| Credential rejected | a new value fails its first check | yes | only for an identity's credential |
| Credential revoked at the source | a check finds the source refuses a credential that used to work | yes | yes |
| Shared source account | a new credential passes, and another owner already holds a live credential for the same account at the same source (one person registered a token from someone else's account) | | yes, once per account while the notice is open |
| Source address changed | an admin changed where a source sends values, so people's credentials for it are held until they confirm | yes, each person with held credentials | yes, with the count |
| Exchange token expiring | 14 days and 3 days before its expiry | yes | only for an identity's token |
| Admin API key expiring | 14 days and 3 days before its expiry | | yes |
| Offboarding finished | someone was offboarded, by an admin or through SCIM | | yes, with what to revoke by hand and the applications that need a new owner |
| Leak reported | a value looked up on Audit and discovery → Leaks matched a credential or token | yes, each matching owner | yes |
| Access review started | an admin started an [access review](access-reviews.md) | yes, each person with credentials to review | yes; the notice stays until the review ends |
| Access review reminder | 7 days and 1 day before the deadline, while a person has unanswered credentials | yes | |
| Access review closed | the deadline passed, or an admin closed it | | yes, with what was revoked or flagged |
| Audit stream failing | an [audit stream](audit.md#streaming-to-a-siem) has not delivered for an hour | | yes; resolved by the next delivery |

Identities have no email, so everything about an identity goes to the admins. A degraded credential or one revoked at
the source goes to the admins whoever owns it, because it may mean a policy problem or an incident.

Each state change is announced once: a credential that stays degraded on later checks is not announced again, and each
expiry threshold is announced once per value. A new value starts fresh. An exchange token or API key that lives less
than the threshold (a one-day token) is not announced as expiring: it was made that way. A credential value that is
already close to expiry when added is announced at once, since the person adding it may not know.

Notifications never contain a credential value, its fingerprint or a token. They name the spec, the source and source
account, the owner, the expiry or the reason, and link to the page in Credroster when `CREDROSTER_PUBLIC_URL` is set
(without it, emails have no links rather than a guessed address).

## Setting up email

Credroster sends through an SMTP server you choose, per organization: Site settings → Notifications → **Email** → Edit.

- **SMTP server and port**: your organization's relay or a provider's SMTP endpoint (Amazon SES, Postmark, SendGrid,
  Mailgun, Microsoft 365, Google Workspace all offer one).
- **Security**: STARTTLS (usually port 587) or TLS from the start (usually 465). Unencrypted SMTP is allowed only to a
  relay whose host name is in `CREDROSTER_ALLOWED_PRIVATE_HOSTS`, or in development.
- **Username and password**, if the server needs them. The password is kept in Credroster's own secret store and is
  never shown again; leave the field empty to keep it.
- **From address and name**: the sender people see. Set up SPF and DKIM for that address's domain at your mail provider,
  or the messages will likely be filed as spam.
- **Email people about their own credentials and exchange tokens**: on by default. People without an email address in
  Credroster are skipped; the page says how many there are.

**Send me a test email** sends one to your own address and shows what the server answered.

Leave the server empty to turn email off. Notices still appear in Credroster.

The SMTP server must be reachable from Credroster and, unless its host is in `CREDROSTER_ALLOWED_PRIVATE_HOSTS`, must not
be on a private or local network address. This is the same rule Credroster applies to every outbound call (see
[which addresses Credroster calls](../sources/README.md#which-addresses-sources-may-call)).

## Email channels

**Add channel**: a name, one address, and the events it receives (all of them to start with). Use a dedicated mailbox
or list rather than a person's own inbox, where notifications tend to be filtered into a folder nobody reads. Add a
channel per team if teams want different events.

The channel list shows when each last received an email, or the error if the last one failed.

## Notices

The banner shows how many notices are open. **Show** lists them, each with a link to the page to act on and
**Dismiss**. Dismissing a notice dismisses it for every admin and is recorded in the audit log
(`ADMIN_NOTICE_DISMISSED`), so the banner is a shared to-do list.

Credroster resolves some notices by itself, once a day: an expiring credential that was replaced, revoked or renewed;
a degraded credential that is active again or was revoked; an expired, rejected or revoked credential whose owner added
a value that passed; an expiring token or API key that was revoked. Offboarding and leak notices are dismissed by hand.

## When email fails

Each email is retried five times over about eight minutes (30 seconds, then doubling). If it still fails, it is marked
failed under **Recent emails**, and an admin notice says email to that address is failing. The next email to that
address that gets through resolves the notice.

Recent emails are kept for 90 days.

## Several instances

Running several Credroster instances does not send duplicates. Emails are queued as jobs in Postgres, and each job is
handed to one instance. A credential's state change is recorded and announced in one transaction under a row lock, so
when two instances check the same credential only one announces it. The daily sweep records each threshold it announces
and only the run that records it sends it.

One case can send an email twice: an instance stops after the SMTP server accepted a message and before Credroster
recorded it as sent. Another instance retries it. SMTP has no way to make a send idempotent, so delivery is at least
once.

## Configuration

| Setting | Default | Meaning |
|---|---|---|
| `credroster.public-url` (`CREDROSTER_PUBLIC_URL`) | empty | Credroster's address, used for links in emails |
| `credroster.notifications.sweep-interval` | `P1D` | How often expiring items are announced and notices resolved |
| `credroster.sources.allowed-private-hosts` (`CREDROSTER_ALLOWED_PRIVATE_HOSTS`) | none | SMTP relays on private addresses, by host name or CIDR; unencrypted SMTP to the listed host names |

## Terraform

Notification settings and email channels can be managed with the
[Terraform provider](https://github.com/credroster/terraform-provider-credroster), through the versioned admin API
(`/api/v1/admin/notification-settings`, `/api/v1/admin/notification-channels/{name}`, `/api/v1/admin/notification-events`):

```hcl
resource "credroster_notification_settings" "this" {
  smtp_host                = "smtp.example.com"
  smtp_port                = 587
  smtp_security            = "STARTTLS"
  smtp_username            = "credroster"
  smtp_password_wo         = var.smtp_password # write-only: never stored in Terraform state
  smtp_password_wo_version = 1                 # bump to send a new password
  from_address             = "credroster@example.com"
}

data "credroster_notification_events" "all" {}

resource "credroster_notification_channel" "security" {
  name    = "Security team"
  address = "security-alerts@example.com"
  events  = data.credroster_notification_events.all.names
}
```

The SMTP password is a write-only attribute, which needs Terraform 1.11 or later. Destroying the settings turns email
off. Changes made through Terraform are audited under the admin API key's name.

## Audit

Changes are audited: `NOTIFICATION_SETTINGS_UPDATED` (never the password), `NOTIFICATION_CHANNEL_CREATED`,
`NOTIFICATION_CHANNEL_UPDATED`, `NOTIFICATION_CHANNEL_DELETED`, `ADMIN_NOTICE_DISMISSED`. Individual emails are listed
under Recent emails rather than in the audit log.
