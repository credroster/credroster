# SCIM provisioning

With SCIM, your identity provider tells Credroster when people join, change name, and leave. **Deactivating or
deleting someone in the identity provider offboards them in Credroster**: their access ends, their exchange tokens and
credentials are revoked (at the source too where possible), and a report is kept (see
[Offboarding](../tasks/offboarding.md)).

Credroster implements SCIM 2.0 users and groups ([RFC 7643](https://datatracker.ietf.org/doc/html/rfc7643),
[RFC 7644](https://datatracker.ietf.org/doc/html/rfc7644)).

## 1. Get the address and token

**People and workloads → Provisioning (SCIM) → Generate token.**

- **SCIM base URL**: `https://<credroster>/scim/v2`
- **Token**: shown once; the identity provider sends it as `Authorization: Bearer <token>`.

Generating a new token replaces the old one at once. **Revoke** stops provisioning.

## 2. Set up the identity provider

### Microsoft Entra ID

Enterprise application for Credroster → **Provisioning** → mode **Automatic**:

- **Tenant URL**: the SCIM base URL
- **Secret Token**: the token

Test the connection, map `userName` to the user's email (`userPrincipalName` or `mail`), assign users or groups, and
start provisioning. Entra deactivates people by setting `active` to `False`, which Credroster treats as offboarding.

### Okta

In the Okta app for Credroster, enable SCIM provisioning with the SCIM base URL, `userName` as the unique identifier,
and HTTP header (bearer token) authentication with the token. Turn on **Create users**, **Update user attributes** and
**Deactivate users**. Okta deactivates people by setting `active` to `false`.

### Pocket ID

In Pocket ID, open the OIDC client for Credroster → **SCIM provisioning**:

- **Endpoint**: the SCIM base URL
- **Token**: the token

Pocket ID provisions the users who may use that client (its allowed user groups), and those groups. On each sync it
lists users and groups, creates or updates them with `POST` and `PUT`, and deletes every user and group it listed but no
longer has. Credroster lists only the people provisioned over SCIM (see below), so the first sync links people who were
already in Credroster by email and offboards no one Pocket ID never provisioned.

Pocket ID sends its username as `userName`, so each person needs an email in Pocket ID. One without an email is refused
with `400` and is not provisioned.

### Keycloak

Keycloak does not send SCIM to applications itself; it needs a community extension. See
[Keycloak: send SCIM to Credroster](keycloak-scim.md). Without one, offboard people in Credroster with
**People and workloads → Users → Offboard**.

## What Credroster does with each request

| Identity provider does | Credroster does |
|---|---|
| Looks a person up (`GET /Users?filter=userName eq "..."`) | Finds them by email, whether or not SCIM provisioned them |
| Lists people (`GET /Users` without a filter) | Lists the people provisioned over SCIM only, not everyone in Credroster |
| Creates a person (`POST /Users`) | Adds them as a member (`userName`, or the primary email, must be an email address), and keeps the identity provider's `externalId` |
| Creates a person who is already in Credroster | Links them to the identity provider and answers `200`, if SCIM had not provisioned them yet (they signed in, or an admin added them). Audited as `SCIM_USER_LINKED`. If SCIM already provisions them, `409` |
| Changes the name (`PUT`, or `PATCH displayName` / `name`) | Renames them |
| Deactivates (`active: false` by `PUT` or `PATCH`) | **Offboards them**, as **People and workloads → Users → Offboard** does |
| Deletes (`DELETE /Users/{id}`) | Offboards them too. They stay as a deactivated user so their audit trail and report remain, but leave the SCIM listing and its groups |
| Reactivates (`active: true`) | Lets them sign in again. Credentials revoked when they were offboarded stay revoked |
| Creates, replaces, patches or deletes a group (`/Groups`) | Keeps the group, its `externalId` and its members. A group whose name the [team rule](../tasks/teams.md#what-makes-a-team) matches creates its team if there is none. Once a global admin links the team to the group on the team's page, the team follows the group by id, and its members are the team's members, changed at once. Other groups grant nothing: admins still come from the admin groups in the sign-in token (**Site settings → Admins**). Deleting a team's group sends the team back to the sign-in claims |

Notes:

- Only people are provisioned; identities (service identities for workloads and applications) are managed in Credroster.
- Changes of `userName` or email are accepted and ignored: Credroster identifies people by the email they were created
  with.
- Offboarding through SCIM is audited under the **Identity provider (SCIM)** account, and its report says it was
  started by it.
- Supported filters: on users, `userName eq "..."`, `emails.value eq "..."` and `externalId eq "..."`; on groups,
  `displayName eq "..."` and `externalId eq "..."`. Others get `400 invalidFilter`. `excludedAttributes=members` leaves
  group members out.
- Group members must be people in Credroster; an unknown member gets `400 invalidValue`.
- Group changes are audited as `SCIM_GROUP_CREATED`, `SCIM_GROUP_UPDATED` and `SCIM_GROUP_DELETED`. A `PUT` that changes
  nothing is not recorded.
- Not supported: bulk operations, sorting, ETags, password changes.
