-- Admin API keys: hashed bearer tokens (cat_...) that let automation (Terraform, CI, scripts) authenticate to the
-- versioned admin API (/api/v1/admin). Several per organization, so one can be rotated without downtime. Only a
-- SHA-256 hash is stored, so the value is shown once. The organization comes from the key, never from a header.
create table admin_api_key
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    name            text        not null,
    token_hash      text        not null unique,
    scope           text        not null,
    created_by      uuid references organization_user (id),
    created_at      timestamptz not null,
    expires_at      timestamptz not null,
    last_used_at    timestamptz,
    revoked         boolean     not null default false
);

create index admin_api_key_organization_id_idx on admin_api_key (organization_id);
