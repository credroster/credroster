-- A workload reads credentials with its own OIDC token on every call; nothing is exchanged any more.
--
-- 1. A trust policy no longer has a token lifetime (there is no token to give a lifetime to). In its place an optional
--    maximum age: the policy then refuses OIDC tokens issued (iat) longer ago than that.
-- 2. Reads made by a workload are recorded against its trust policy, so the dependency map can show them. Reads made with
--    an exchange token keep recording the token.
alter table workload_trust
    drop column token_ttl_seconds,
    add column max_token_age_seconds bigint;

alter table audit_log
    add column workload_trust_id uuid;

create index audit_workload_read_idx on audit_log (organization_id, workload_trust_id, created_at desc)
    include (target_id)
    where action = 'CREDENTIAL_READ' and workload_trust_id is not null;
