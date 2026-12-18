-- Teams (roadmap F1). A team comes from the identity provider: a global admin sets the rule for what makes one (a claim
-- and an optional name prefix, team_settings), and a team is created the first time a matching value appears, at
-- sign-in or in a SCIM group. Who is in a team is only what the identity provider says; Credroster stores no members,
-- only who it last saw in each team (team_member_seen), which grants nothing.
--
-- A team is an organization_user of type TEAM so that it owns credentials (shared credentials) the way a person or an
-- identity does; this table holds what only a team has.

create table team_settings
(
    organization_id uuid primary key references organization (id),
    enabled         boolean     not null,
    -- The one claim to read teams from; null reads the group claims (groups, roles, realm_access.roles).
    claim           text,
    -- Only values starting with this become teams; null or empty means every value.
    prefix          text,
    updated_at      timestamptz not null
);

create table team
(
    user_id         uuid primary key references organization_user (id),
    organization_id uuid        not null references organization (id),
    -- Used by ?team= on the machine API and --team in the CLI.
    key             text        not null,
    -- The identity provider's value the rule matched (a top-level group path without its slash).
    claim_value     text        not null,
    -- Once a SCIM group with this value is seen, the team follows that group by id, whatever it is renamed to, and
    -- SCIM alone decides its members. Deleting the group sends the team back to the sign-in claims.
    scim_group_id   uuid references scim_group (id) on delete set null,
    created_at      timestamptz not null,
    unique (organization_id, key),
    unique (organization_id, claim_value)
);

create unique index team_scim_group on team (scim_group_id) where scim_group_id is not null;

-- Team admins: members a global admin picked. The role counts only while the person is in the team, and is removed when
-- Credroster sees them leave.
create table team_admin
(
    id          uuid primary key,
    team_id     uuid        not null references team (user_id),
    user_id     uuid        not null references organization_user (id),
    assigned_by uuid        not null references organization_user (id),
    assigned_at timestamptz not null,
    unique (team_id, user_id)
);

-- Who Credroster last saw in each team, and from where (SIGN_IN or SCIM). For the Members tab, notifications and the
-- offboarding report; it never lets anyone read anything.
create table team_member_seen
(
    id      uuid primary key,
    team_id uuid        not null references team (user_id),
    user_id uuid        not null references organization_user (id),
    source  text        not null,
    seen_at timestamptz not null,
    unique (team_id, user_id)
);

create index team_member_seen_user on team_member_seen (user_id);

-- A CLI session keeps the team values of the browser session that approved it: it has no claims of its own.
alter table cli_login add column team_claims jsonb not null default '[]';
alter table cli_session add column team_claims jsonb not null default '[]';
