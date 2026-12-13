-- A spec that credentials still refer to cannot be deleted, so it can be archived instead: hidden from the lists people
-- choose from and refused for new credentials, tokens and trust policies, with its history and its key kept.
alter table credential_spec
    add column archived_at timestamptz;
