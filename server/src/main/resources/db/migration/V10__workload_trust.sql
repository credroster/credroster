-- Trust policies for workload identity: a workload presenting an OIDC token from this issuer, for this audience,
-- with these claims, gets a short-lived exchange token acting as the synthetic user for these specs.
create table workload_trust
(
    id                uuid primary key,
    organization_id   uuid        not null references organization (id),
    name              text        not null,
    issuer            text        not null,
    audience          text        not null,
    claims            text        not null, -- JSON object: claim name -> required value (* wildcards allowed)
    user_id           uuid        not null references organization_user (id),
    spec_ids          text        not null, -- comma-separated credential spec ids
    token_ttl_seconds bigint      not null,
    enabled           boolean     not null,
    created_at        timestamptz not null,
    unique (organization_id, name)
);
create index workload_trust_issuer_idx on workload_trust (organization_id, issuer);
