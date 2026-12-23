# Teams and shared credentials

A **team** owns credentials the way a person does. Its **members** read them, in the web app and from the CLI. Its
**team admins** add, rotate and revoke them. Use a team for an account several people use, such as a team's deploy
token or a vendor console's API key, instead of each person adding their own copy.

Who is in a team is only what your identity provider says: a group (or a claim of your own) in the sign-in token, or a
group it sends over SCIM. Credroster never adds or removes members.

| | Global admin | Team admin | Member | Not in the team |
|---|---|---|---|---|
| Set what makes a team, choose team admins | yes | — | — | — |
| Add, rotate and revoke the team's shared credentials | yes | yes | — | — |
| Check a shared credential with its source again ([**Check again**](../concepts.md#checks)) | yes | yes | — | — |
| Read the team's shared credentials | yes, audited | yes | yes | — |
| See the team and who was last seen in it | yes | yes | yes | — |

Specs, sources, issuers, settings, access reviews and the audit log stay with global admins. A shared credential uses
an ordinary spec.

## What makes a team

A global admin sets the rule on **People and workloads → Team rule**. Until it is on, there are no teams.

| Setting | What | Default |
|---|---|---|
| Teams are on | Off: nobody is in any team, and shared credentials are not served from the CLI. | off |
| Claim | Empty: the group claims (`groups`, `roles` and `realm_access.roles`), as for admin groups. Or the name of one claim of your own (`teams`, `https://example.com/teams`) holding a string or a list of strings. | group claims |
| Prefix | Only values starting with it make teams, for example `team-`. Empty: every value, which also makes teams of roles such as `offline_access`. | none |

- **A team is created the first time a matching value appears**, when someone signs in with it or the identity provider
  sends a SCIM group with that name (SCIM decides its members only once a global admin links the group, see
  [who is in a team](#who-is-in-a-team)). It is named after the value; its **key** is the value without the prefix, as a
  slug (`team-payments` becomes `payments`). The key is used by `--team` in the CLI and `?team=` on the API. A global
  admin can rename the team; the key stays.
- **Group paths** compare as for admin groups: `/team-payments` counts as `team-payments`, but a nested
  `/eng/team-payments` keeps its full path and does not match the prefix `team-`. Whoever can create a subgroup
  somewhere cannot make or join a team by naming it like one, as long as the identity provider sends paths (in
  Keycloak, **Full group path** on).
- **Changing the rule removes no team.** A team whose value no longer matches has no members.
- **A team is never deleted.** A global admin deactivates it on its page: its shared credentials stop being served and
  nobody is in it until it is reactivated. The values are kept.

### Sending groups from the identity provider

| Identity provider | What to set |
|---|---|
| Keycloak | The **Group Membership** mapper from [Keycloak setup](../setup/keycloak.md), claim `groups`, in the ID token, with **Full group path** on. Make teams top-level groups (`/team-payments` counts as `team-payments`, so the prefix `team-` works), or put them under one parent and use that as the prefix (`/teams/`). Keep the path on: with it off, Keycloak sends a nested group by its bare name, and whoever can create a subgroup anywhere could join a team or make admins. Realm roles arrive in `realm_access.roles` already. |
| Microsoft Entra ID | **Token configuration → Add groups claim** on the app registration. Entra sends group ids, not names, unless you choose "Group names" for cloud-only groups, or use a claim of your own. |
| Okta | A **groups claim** on the authorization server (filter, for example "Starts with `team-`"), included in the ID token. |
| Anything else | Any claim holding a string or a list of strings: set its name as the claim. |

The claim must be in what Credroster receives at sign-in. A claim the identity provider only returns from its userinfo
endpoint has not been checked to work.

## Who is in a team

| Source | When it applies | When a change takes effect |
|---|---|---|
| **Sign-in claims** | For a team that does not follow a SCIM group | At the person's next sign-in. A browser session keeps the claims it signed in with (it ends after an hour without use); a CLI session keeps the teams of the browser session that approved it (`credroster.cli.session-lifetime`, 12 hours by default). |
| **A SCIM group** | Once a global admin links the team to a SCIM group with its name, the team follows that group by its id: renaming the group keeps the team. SCIM alone then decides its members; the sign-in claims are ignored for it. | At once: someone removed from the group stops reading on their next request, whatever session they hold. |

**A global admin links a team to its SCIM group.** When the identity provider sends a SCIM group whose name is a
team's value, the team's page offers it under **SCIM groups with this team's name**, with its member count and the
identity provider's id for it, and the **Teams** list says "SCIM group to confirm". **Follow** links them. Credroster
never links a team by itself: a SCIM group's name has no path, so a nested group, or a duplicate name the identity
provider allows, would otherwise decide who is in an existing team. **Stop following** sends the team back to the
sign-in claims, as deleting the SCIM group does.

Deactivating a person in Credroster (or offboarding them, or SCIM deactivating them) stops everything at once,
whatever the identity provider says.

A team's page shows where its members come from (**sign-in** or **SCIM group**) and who Credroster **last saw** in
it, and when. That list is a record, not the membership: it never lets anyone read anything.

**Some identity providers push only part of a group.** Microsoft Entra ID, for example, sends over SCIM only the members
assigned to the application. Once such a group leads a team, members left out of the push are not in the team, even if
their sign-in token lists the group. Assign the group to the application as a whole.

### Removing someone without SCIM

Without SCIM, someone removed from the group keeps the team until their sessions end (see the table above). To make it
take effect now:

1. Remove them from the group at the identity provider.
2. On **People and workloads → Users**, open the **⋮** menu on their row and choose
   [End sessions](offboarding.md#ending-someones-sessions). Their browser and CLI sessions end; nothing else changes.
   The next time they sign in, Credroster reads their groups again.

To cut someone off entirely, offboard or deactivate them instead.

## Team admins

- A global admin makes a member a team admin on the team's **Members** tab, choosing among the people Credroster has
  seen in the team. Someone not seen yet signs in first (or arrives through SCIM).
- No group grants the role.
- The role counts only while the person is in the team. When Credroster sees them leave (a sign-in without the group,
  a SCIM removal, or their deactivation), it removes the role. If they come back, a global admin assigns it again.
- A team with no team admin shows a warning on its page. Until one is assigned, only global admins can change its
  shared credentials. Members keep reading them.

## Shared credentials

On the team's page, the **Shared credentials** tab is the credentials page for the team. A team admin adds a credential
from any spec, and adds a new value to rotate it: the newest value that passes its check replaces the older ones, as
for a person's. Members see the same tab read-only, with **Reveal**. Every reveal and every read is in the audit log
with the person who read it and the team.

A team cannot have exchange tokens. Give an application or a workload an identity, as before.

## Reading from the CLI

After `credroster login`, the CLI reads your own credentials and your teams' shared ones:

| You ask for a spec | You get |
|---|---|
| You hold a value | your own value |
| You hold none, one of your teams does | that team's value |
| You hold none, several of your teams do | an error naming them: choose one with `--team KEY` |
| `--team KEY` | that team's value (an error if you are not in it, or it holds none) |

`credroster ls` adds an **OWNER** column; `--team KEY` (or `$CREDROSTER_TEAM`) works on `ls`, `get`, `env`, `run` and
`inject`. Exchange tokens and workload tokens read as their own identity and refuse `--team`. See
[the CLI](cli.md#teams).

## In the audit log

`TEAM_SETTINGS_CHANGED`, `TEAM_CREATED`, `TEAM_SCIM_LINKED`, `TEAM_MEMBERSHIP_CHANGED` (joined or left, and from where),
`TEAM_ADMIN_ASSIGNED`, `TEAM_ADMIN_REMOVED` (with the reason) and `SESSIONS_ENDED`. Reads of a shared credential are
`CREDENTIAL_READ` with the reader as actor, the team as subject and the team's key in `team`. See
[the audit log](audit.md).

## Not built yet

- Offboarding does not yet list the shared credentials the person could read, or ask the team admins to rotate them.
  The team's credentials are kept either way.
- Access reviews leave shared credentials out.
- Notifications about a team's credentials go to the admin channels, not to its team admins.
- Moving a person's own credential to a team (for an account the `SHARED_SOURCE_ACCOUNT` notice found).
- Identities owned by a team, and managed by its team admins.

See the [roadmap](../../roadmap.md).
