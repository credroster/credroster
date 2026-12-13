-- The bearer token an identity provider uses for SCIM provisioning, one per organization. Only a hash is stored.
create table scim_token
(
    organization_id uuid primary key references organization (id),
    token_hash      text        not null unique,
    created_at      timestamptz not null,
    created_by      uuid references organization_user (id)
);
