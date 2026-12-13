-- Signing the CLI in with the browser. A person approves a login on the web app, which stores a one-time code bound to
-- the CLI's PKCE challenge (cli_login); the CLI swaps the code and its verifier for a short-lived session token
-- (cli_session) that reads that person's own credentials. Only hashes of the code and the token are stored.
create table cli_login
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    user_id         uuid        not null references organization_user (id),
    code_hash       text        not null unique,
    challenge       text        not null,
    client          text        not null,
    expiry          timestamptz not null,
    created_at      timestamptz not null,
    used_at         timestamptz
);

create table cli_session
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    user_id         uuid        not null references organization_user (id),
    client          text        not null,
    token_hash      text        not null unique,
    expiry          timestamptz not null,
    status          text        not null,
    created_at      timestamptz not null,
    last_used_at    timestamptz
);
create index cli_session_user_idx on cli_session (organization_id, user_id);
