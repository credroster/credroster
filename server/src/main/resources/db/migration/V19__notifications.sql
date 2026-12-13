-- Notifications (roadmap C1): people are emailed about their own credentials and tokens; organization-wide events are
-- shown to admins as notices in the app and emailed to the organization's notification channels.

-- Jobs that must exist once across instances (recurring jobs) carry a key; at most one PENDING job has a given key.
alter table job
    add column singleton_key text;
create unique index job_singleton_pending_idx on job (singleton_key) where status = 'PENDING';

-- An organization's email settings. The SMTP password is in Credroster's own secret store; only its path is here.
create table notification_settings
(
    organization_id   uuid primary key references organization (id),
    owner_emails      boolean     not null,
    smtp_host         text,
    smtp_port         int,
    smtp_security     text,
    smtp_username     text,
    smtp_password_ref text,
    from_address      text,
    from_name         text,
    updated_at        timestamptz not null
);

-- Where organization-wide notifications are emailed (a team mailbox or list) and which events each receives. Kind is
-- EMAIL for now; it is kept so another kind (a webhook) can be added later without a new table.
create table notification_channel
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    name            text        not null,
    kind            text        not null,
    address         text        not null,
    events          text        not null,
    enabled         boolean     not null,
    created_by      uuid references organization_user (id),
    created_at      timestamptz not null,
    unique (organization_id, name)
);

-- Organization-wide events, shown to every admin as a banner until an admin dismisses them or Credroster resolves them.
create table admin_notice
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    event           text        not null,
    target_type     text,
    target_id       text,
    title           text        not null,
    summary         text        not null,
    link            text,
    created_at      timestamptz not null,
    resolved_at     timestamptz,
    resolved_by     uuid references organization_user (id)
);
create index admin_notice_open_idx on admin_notice (organization_id, created_at desc) where resolved_at is null;

-- Expiry thresholds already announced, so the daily sweep sends each once. Target: a credential, an exchange token or an
-- admin API key.
create table notification_sent
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    target_type     text        not null,
    target_id       uuid        not null,
    event           text        not null,
    threshold       text        not null,
    sent_at         timestamptz not null,
    unique (target_type, target_id, event, threshold)
);

-- One row per email: to whom, about what, and whether it was sent. Kept 90 days.
create table notification_delivery
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    channel_id      uuid references notification_channel (id) on delete set null,
    recipient       text        not null,
    event           text        not null,
    subject         text        not null,
    body            text        not null,
    status          text        not null,
    attempts        int         not null,
    last_error      text,
    created_at      timestamptz not null,
    sent_at         timestamptz
);
create index notification_delivery_org_idx on notification_delivery (organization_id, created_at desc);

create index credential_expiry_idx on credential (expiry) where state in ('ACTIVE', 'DEGRADED');
create index exchange_token_expiry_idx on exchange_token (expiry) where status = 'ACTIVE';
create index admin_api_key_expiry_idx on admin_api_key (expires_at) where not revoked;
