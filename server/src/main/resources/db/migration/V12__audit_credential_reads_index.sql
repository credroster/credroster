-- Reads of credentials through exchange tokens are counted from the audit log (dependency map, impact, offboarding).
-- Without this index each count scans every audit row of the organization.
create index audit_credential_read_idx on audit_log (organization_id, exchange_token_id, created_at desc)
    include (target_id)
    where action = 'CREDENTIAL_READ';
