-- One row per offboarding: who, when, by whom, and what happened to each credential and token (JSON), so the
-- outcome survives and can be shown to auditors.
create table offboarding
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    user_id         uuid        not null references organization_user (id),
    started_by      uuid references organization_user (id),
    started_at      timestamptz not null,
    report          text        not null
);
create index offboarding_org_idx on offboarding (organization_id, started_at desc);
