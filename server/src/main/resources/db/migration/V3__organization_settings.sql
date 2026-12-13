-- Single sign-on settings. The client secret is not stored here: it lives in Credroster's own OpenBao and this column
-- holds the path (the reference) to it.
alter table organization
    add column sso_enabled           boolean not null default false,
    add column sso_issuer            text,
    add column sso_client_id         text,
    add column sso_client_secret_ref text,
    add column sso_scopes            text    not null default 'openid email profile',
    add column sso_email_claim       text    not null default 'email',
    add column sso_name_claim        text    not null default 'name',
    add column sso_roles_claim       text    not null default 'roles';

-- Exchange token settings (the maximum already exists as exchange_token_max_expiry_seconds).
alter table organization
    add column exchange_token_default_expiry_seconds bigint not null default 86400;

-- Secret store settings: secret_store_type and secret_store_config_ref already exist. For an external OpenBao the
-- reference points at a secret in Credroster's own OpenBao holding the connection (uri, token, mount).
alter table organization
    add column secret_store_uri   text,
    add column secret_store_mount text;
