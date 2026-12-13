-- Audit export, SIEM streaming and retention (roadmap C3).

-- The structured fields of an entry, as declared per action (AuditAction). Entries written before this have only detail.
alter table audit_log
    add column data jsonb;

-- Paging and export walk the log by (created_at, id); the id makes the order total, so no entry is skipped or repeated.
drop index audit_org_idx;
create index audit_org_keyset_idx on audit_log (organization_id, created_at desc, id desc);

-- How long an organization's audit entries are kept. Null retention_days means forever (the default).
create table audit_settings
(
    organization_id uuid primary key references organization (id),
    retention_days  int check (retention_days is null or retention_days >= 90),
    -- No purge before this: a change of retention takes effect a day later, so a mistake can be undone first.
    purge_after     timestamptz,
    updated_at      timestamptz not null
);

-- Where an organization's audit entries are forwarded: an HTTP endpoint (JSON lines) or a syslog collector. Secret parts
-- (an HTTP header's value, a URL carrying a key) are in Credroster's own secret store at secret_ref.
create table audit_stream
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    name            text        not null,
    kind            text        not null,
    settings        text        not null,
    secret_ref      text,
    enabled         boolean     not null,
    -- The last entry delivered: entries after it, in (created_at, id) order, are next.
    cursor_at       timestamptz not null,
    cursor_id       uuid,
    last_success_at timestamptz,
    failing_since   timestamptz,
    last_error      text,
    created_by      uuid references organization_user (id),
    created_at      timestamptz not null,
    unique (organization_id, name)
);
