-- Named OIDC issuers an admin configures once and reuses in trust policies, so a self-hosted instance's address is
-- typed once rather than on every policy. The real issuer URL is derived from family + base_url in the application.
create table workload_issuer
(
    id              uuid primary key,
    organization_id uuid not null references organization (id),
    name            text not null,
    family          text not null,
    base_url        text,
    unique (organization_id, name)
);
