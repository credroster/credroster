-- Whether a value replaced by a newer one is also revoked at the provider (when the provider supports it).
alter table credential_spec add column revoke_replaced boolean not null default true;
