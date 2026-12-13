create table organization
(
    id                                uuid primary key,
    name                              text        not null,
    code                              text        not null unique,
    domain                            text,
    admin_role_name                   text        not null,
    secret_store_type                 text        not null,
    secret_store_config_ref           text,
    exchange_token_max_expiry_seconds bigint      not null,
    created_at                        timestamptz not null
);

create table organization_user
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    name            text        not null,
    email           text,
    type            text        not null,
    status          text        not null,
    created_at      timestamptz not null,
    unique (organization_id, email)
);

create table source_config
(
    id              uuid primary key,
    organization_id uuid not null references organization (id),
    source          text not null,
    base_url        text,
    settings        text not null,
    unique (organization_id, source)
);

create table credential_spec
(
    id               uuid primary key,
    organization_id  uuid        not null references organization (id),
    name             text        not null,
    source           text        not null,
    description      text,
    instructions     text,
    scopes           text        not null,
    allow_unverified boolean     not null,
    rotation_policy  text,
    created_at       timestamptz not null,
    unique (organization_id, name)
);

create table credential
(
    id                  uuid primary key,
    organization_id     uuid        not null references organization (id),
    user_id             uuid        not null references organization_user (id),
    spec_id             uuid        not null references credential_spec (id),
    value_reference     text,
    state               text        not null,
    state_reason        text,
    verification        text,
    source_subject      text,
    expiry              timestamptz,
    last_validated_at   timestamptz,
    source_revocation   text,
    created_at          timestamptz not null,
    updated_at          timestamptz not null
);
create index credential_user_idx on credential (user_id);
create index credential_spec_idx on credential (spec_id);

create table exchange_token
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    user_id         uuid        not null references organization_user (id),
    created_by      uuid        not null references organization_user (id),
    application     text        not null,
    token_hash      text        not null unique,
    expiry          timestamptz not null,
    status          text        not null,
    created_at      timestamptz not null,
    last_used_at    timestamptz
);

create table exchange_token_spec
(
    id                uuid primary key,
    exchange_token_id uuid not null references exchange_token (id),
    spec_id           uuid not null references credential_spec (id),
    unique (exchange_token_id, spec_id)
);

create table audit_log
(
    id                uuid primary key,
    organization_id   uuid        not null references organization (id),
    actor_id          uuid,
    subject_id        uuid,
    exchange_token_id uuid,
    action            text        not null,
    target_type       text,
    target_id         text,
    detail            text,
    created_at        timestamptz not null
);
create index audit_org_idx on audit_log (organization_id, created_at desc);
create index audit_subject_idx on audit_log (subject_id, created_at desc);

create table job
(
    id         uuid primary key,
    type       text        not null,
    payload    text        not null,
    status     text        not null,
    run_at     timestamptz not null,
    attempts   int         not null,
    locked_at  timestamptz,
    last_error text,
    created_at timestamptz not null
);
create index job_claim_idx on job (status, run_at);
