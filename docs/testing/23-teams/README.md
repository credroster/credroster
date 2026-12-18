# 23. Teams and shared credentials

Teams from Keycloak groups: the team rule, a team created on first sign-in, a team admin who adds a shared credential,
a member who only reads it, leaving a team, and ending a person's sessions. SCIM-led teams are covered by the automated
tests (`TeamsApiTest`); try them by hand with [13-scim](../13-scim/README.md) if your identity provider sends groups.
The guide is [teams and shared credentials](../../guide/tasks/teams.md).

## Setup

- [00-environment](../00-environment/README.md) is running; `admin@example.com` is signed in.
- [09-provider-api-key](../09-provider-api-key/README.md) setup: the `local-api` spec and its stand-in service, which
  accepts `good-team-1`, `good-team-2` and `good-alice-1`.
- In Keycloak, create the groups `team-payments` and `team-ops`. Add alice to both, and bob to `team-payments`. Check
  that the `credroster-service` client has a **Group Membership** mapper (claim `groups`, ID token on, full path on,
  as `mise run keycloak-setup` sets it).
- Allow bob in: clear **Email domain** under **Site settings → General** if it is set.

## Steps

1. **No rule, no teams.** As alice, sign in. **Expect:** **Teams** says she is in no team.
2. **Set the rule.** As admin, **People and workloads → Team rule → Edit**: on, claim empty, prefix `team-`.
   **Expect:** the summary says "starting with team-". The audit log has `TEAM_SETTINGS_CHANGED`.
3. **A team on first sign-in.** Alice signs out and in. **Expect:** **Teams** lists `team-payments` (key `payments`)
   and `team-ops` (key `ops`), both "sign-in". As admin, **Teams** shows both with one member seen; `offline_access`
   and `default-roles-…` are not teams.
4. **No team admin yet.** As alice open **team-payments**. **Expect:** the "No team admin" warning; the Shared
   credentials tab has no **Add credential** button.
5. **Only members can be team admins.** As admin, on **team-payments → Members**, **Make team admin** on alice.
   **Expect:** she is marked team admin; the warning is gone. Bob is not listed yet (he has not signed in).
6. **A team admin adds a shared credential.** As alice (reload), **team-payments → Shared credentials → Add credential**,
   spec **Local API**, value `good-team-1`. **Expect:** Active after the check. The audit log has
   `CREDENTIAL_SUBMITTED` with the team as subject.
7. **A member reads, and only reads.** Bob signs in, opens **Teams → team-payments**. **Expect:** the credential is
   listed with **Reveal**, and no **Add credential**, **Add new value** or **Revoke**. **Reveal** shows `good-team-1`;
   the audit log has `CREDENTIAL_REVEALED` with bob as actor and the team as subject.
8. **Leaving a team ends the team admin role.** In Keycloak remove alice from `team-payments`. Alice signs out and in.
   **Expect:** **Teams** no longer lists team-payments for her; as admin, its Members tab no longer lists her, it has
   no team admin, and the audit log has `TEAM_MEMBERSHIP_CHANGED` (left) and `TEAM_ADMIN_REMOVED` ("left the team").
9. **End sessions.** As bob, open **Teams → team-payments**. Remove bob from `team-payments` in Keycloak, without bob
   signing in again. **Expect:** bob still sees the team (his session keeps the old groups). As admin, **People and
   workloads → Users**, bob's **⋮** menu → **End sessions**. **Expect:** "Ended 1 browser and 0 CLI sessions" (counts
   may differ); bob's next page load goes to sign-in; after he signs in, he is in no team. The audit log has
   `SESSIONS_ENDED`.
10. **Deactivate a team.** As admin, **team-payments → Deactivate**. **Expect:** the team page shows it deactivated;
    its members no longer see it under **Teams**. **Reactivate** brings it back.
11. **Teams are not people.** **People and workloads → Users** lists no team, and **Identities** none either.

## Cleanup

Remove alice and bob from the Keycloak groups, delete the groups, turn the team rule off, and revoke the credentials
added here. Teams stay (they are never deleted); deactivate them if you like.
