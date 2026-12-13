-- A person who signed in through the public login, independent of any organization.
create table account
(
    id         uuid primary key,
    email      text        not null unique,
    name       text        not null,
    created_at timestamptz not null
);

-- Admins granted inside Credroster, in addition to admins derived from the identity provider's admin role.
alter table organization_user
    add column admin boolean not null default false;

-- Self-service organizations have no identity provider role to derive admins from.
alter table organization
    alter column admin_role_name drop not null;
