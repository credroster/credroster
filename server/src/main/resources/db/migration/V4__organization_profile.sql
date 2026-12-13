-- Who people should contact about this Credroster (shown in the app, e.g. when someone has no access).
alter table organization
    add column contact_name  text,
    add column contact_email text;

-- admin_role_name now holds the admin groups: identity provider groups or roles, comma separated. Anyone carrying one
-- of them is an admin.
comment on column organization.admin_role_name is 'Admin groups (identity provider groups or roles), comma separated';
