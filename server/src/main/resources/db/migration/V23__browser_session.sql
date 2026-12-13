-- Browser sessions, kept on the server (micronaut.security.authentication: session). The browser holds only a random
-- id in the SESSION cookie; this table holds who signed in. Only a SHA-256 hash of the id is stored, so a copy of the
-- table cannot be used to sign in. Deleting a row ends that session at once (logout, deactivation).
create table browser_session
(
    id_hash      text primary key,
    email        text,
    attributes   jsonb       not null,
    created_at   timestamptz not null,
    last_seen_at timestamptz not null,
    expires_at   timestamptz not null
);
create index browser_session_email_idx on browser_session (email);
create index browser_session_expires_idx on browser_session (expires_at);
create index browser_session_last_seen_idx on browser_session (last_seen_at);
