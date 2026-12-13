-- Credroster's own (platform) secret store was called "openbao" from when OpenBao was the only store, whatever backend
-- the operator configured. It is now "platform": the organizations that keep their values there, and the references
-- to those values.
update organization
set secret_store_type = 'platform'
where secret_store_type = 'openbao';

update credential
set value_reference = 'platform:' || substring(value_reference from length('openbao:') + 1)
where value_reference like 'openbao:%';

-- The older "my own OpenBao" option (address, mount and token) is gone; an organization's own OpenBao or Vault is a
-- secret store backend (type bao or vault) with its settings in secret_store_settings.
alter table organization
    drop column secret_store_uri,
    drop column secret_store_mount;
