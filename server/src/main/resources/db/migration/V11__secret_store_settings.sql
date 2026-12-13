-- Non-secret settings of an organization's secret store backend (region, vault URL, project, prefix...), as JSON.
-- Secret parts (keys, client secrets, tokens) are in Credroster's own secret store at organization.secret_store_config_ref.
create table secret_store_settings
(
    organization_id uuid primary key references organization (id),
    settings        text not null
);
