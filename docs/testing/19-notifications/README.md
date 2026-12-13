# 19. Notifications

Checks that people are emailed about their own credentials, that admins see notices in Credroster and in an email
channel, and that failures are visible. Email goes to Mailpit, a local SMTP server with a web inbox.

## Setup

- [00-environment](../00-environment/README.md), [09-provider-api-key](../09-provider-api-key/README.md) (spec
  `Local API`), WireMock loaded. The development profile allows private hosts, which a local SMTP server needs.
- Start Mailpit: `docker run -d --name credroster-mailpit -p 1025:1025 -p 8025:8025 axllent/mailpit`. Its inbox is at
  <http://localhost:8025>.
- Set `CREDROSTER_PUBLIC_URL=http://localhost:8080` before starting Credroster, so emails carry links.
- As admin, **Site settings → Notifications → Email → Edit**: server `localhost`, port `1025`, security **None**, no
  username, from `credroster@example.com`. Save.
- **Add channel**: name `Security`, address `security-alerts@example.com`, all events.

## Steps

1. **Test email.** Choose **Send me a test email**.
   **Expect:** "Sent to …" and the message in Mailpit from `credroster@example.com`.
2. **Rejected value.** As alice, add `bad-value` for Local API.
   **Expect:** within a few seconds an email to alice "Local API was not accepted", with the reason and a link to her
   credentials. Nothing to the channel, no banner for the admin.
3. **Degraded credential.** As alice, add `good-notify-1`. Then delete its value from the secret store (OpenBao UI or
   `bao kv metadata delete`), and run its check again (wait for the six-hourly check, or restart with
   `credroster.validation.interval=PT1M`).
   **Expect:** an email to alice and to `security-alerts@` "Local API is degraded", and the admin sees the banner
   "1 thing needs an admin's attention". **Show** lists it with an **Open** link.
4. **The notice resolves itself.** As alice, revoke that credential. Wait for the daily sweep (or restart with
   `credroster.notifications.sweep-interval=PT1M`).
   **Expect:** the notice is gone from the banner without anyone dismissing it.
5. **Offboarding.** Offboard a person who holds a credential read by an exchange token.
   **Expect:** a notice and an email to `security-alerts@` "<name> was offboarded", listing the application that needs a
   new owner. **Dismiss** removes it for every admin; the audit log has `ADMIN_NOTICE_DISMISSED`.
6. **Expiring exchange token.** With `credroster.notifications.sweep-interval=PT1M`, create an exchange token that
   expires in 10 days.
   **Expect:** within a minute, an email to its owner that it expires within 14 days. Only one, however long you wait.
7. **Leak.** As admin, look up `good-notify-1`'s replacement value on Audit and discovery → Leaks.
   **Expect:** emails to the owner and the channel, and a notice. None of them contains the value.
8. **Failing email.** Stop Mailpit (`docker stop credroster-mailpit`) and offboard someone else.
   **Expect:** after about eight minutes, **Recent emails** shows the email as failed with the error, and a notice says
   email to `security-alerts@example.com` is failing. Start Mailpit again and trigger another event: the notice resolves
   when that email gets through.
9. **Email off.** Edit Email and clear the server. Offboard someone.
   **Expect:** the notice still appears; nothing is emailed.

## Clean up

`docker rm -f credroster-mailpit`.
