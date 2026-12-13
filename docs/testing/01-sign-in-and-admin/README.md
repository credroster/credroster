# 01. Sign in and admin access

Checks that people sign in through Keycloak, that only admins reach the admin area, and that the rules for who may
join work.

## Setup

[00-environment](../00-environment/README.md) is running, with `admin@example.com` (in `credroster-admins`) created by
`mise run keycloak-setup`. Create two more users in Keycloak (`http://localhost:8180/admin`, realm `credroster` → Users
→ Add user; set a password under Credentials with **Temporary** off; set **Email verified** on):

| User | Email | Groups |
|---|---|---|
| alice | `alice@example.com` | none |
| bob | `bob@other.test` | none |

Use a separate private window per person, so sessions do not mix.

## Steps

1. **Admin signs in.** Open `http://localhost:9091` and sign in as `admin@example.com`.
   **Expect:** you reach the web app and the navigation shows the admin pages (Specs, Providers, Users, Settings,
   Audit, Leaks, Workloads) as well as Credentials and Tokens.
2. **A person signs in.** In another window, sign in as `alice@example.com`. **Expect:** you reach the web app with
   Credentials and Tokens only. **People and workloads → Users** (admin) shows alice, created on first sign-in.
3. **A person cannot reach admin pages.** As alice, open `http://localhost:9091/admin/settings`.
   **Expect:** you are sent away or told you may not (not the settings page).
4. **The admin API refuses a person.** Signed in as alice, in the browser console run
   `fetch('/api/admin/users').then(r => r.status)`.
   **Expect:** `403`.
5. **Not signed in.** In a window with no session run `curl -i http://localhost:9091/api/credentials/usage`.
   **Expect:** `401`, or a redirect to sign in; no data.
6. **Make alice an admin by group.** In Keycloak, add alice to `credroster-admins`. Alice signs out and in again.
   **Expect:** the admin pages appear (groups are read from the token at sign-in).
7. **Make an admin by email.** In **People and workloads → Admins**, **Make an admin** → `bob@other.test`. Bob signs in.
   **Expect:** bob is an admin. Remove bob from the list; after bob signs in again **Expect:** no admin pages.
8. **Email domain.** In **Site settings → General** set **Email domain** to `example.com`. Sign out bob and try to sign in.
   **Expect:** bob is refused (`bob@other.test` is outside the domain); alice and admin still get in. Clear the domain
   afterwards.
9. **Admin groups.** In **People and workloads → Admins → Admin groups** change the group name to `credroster-staff`, sign
   alice out and in. **Expect:** alice is no longer an admin (she is in `credroster-admins` in Keycloak but not
   `credroster-staff`). Set it back.
10. **You cannot remove yourself.** As `admin@example.com`, try to remove your own admin access in **People and workloads
    → Admins** (an admin added by email) or on your row in **People and workloads → Users**.
    **Expect:** it is refused: "You cannot remove yourself as an admin. Ask another admin to do it."
11. **Sign out.** Use the sign-out control, then open `http://localhost:9091/admin/users`.
    **Expect:** you are asked to sign in again.
12. **Audit.** As admin open **Audit and discovery → Audit log**.
    **Expect:** entries for the admin changes you made in steps 7 to 9, each with who did it.

## Cleanup

Remove alice and bob from any groups, clear **Email domain** and restore the admin group name.
