-- The people the identity provider provisions over SCIM, with the identity provider's own id for them (externalId).
-- An unfiltered GET /scim/v2/Users lists only these, so an identity provider that removes everyone it does not know
-- (Pocket ID does) cannot offboard people who were never provisioned through SCIM.
create table scim_user
(
    user_id         uuid primary key references organization_user (id),
    organization_id uuid        not null references organization (id),
    external_id     text,
    created_at      timestamptz not null
);

create unique index scim_user_external_id on scim_user (organization_id, external_id) where external_id is not null;

-- Groups the identity provider sends over SCIM, and their members. Credroster keeps them so the identity provider sees
-- what it wrote; they do not grant anything in Credroster.
create table scim_group
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    external_id     text,
    display_name    text        not null,
    created_at      timestamptz not null,
    updated_at      timestamptz not null
);

create unique index scim_group_external_id on scim_group (organization_id, external_id) where external_id is not null;

create table scim_group_member
(
    id       uuid primary key,
    group_id uuid not null references scim_group (id) on delete cascade,
    user_id  uuid not null references organization_user (id),
    unique (group_id, user_id)
);
