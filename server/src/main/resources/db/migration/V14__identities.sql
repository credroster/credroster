-- "Synthetic users" are now identities: a service identity that owns credentials, with ways to authenticate as it (trust
-- policies for workloads, exchange tokens for applications).
--
-- The accounts Credroster creates for its own automated actors (the identity provider through SCIM) were also stored as
-- synthetic users. They are not identities an admin manages, so they get a type of their own and stay out of the
-- Identities list.
update organization_user
set type = 'SYSTEM'
where type = 'SYNTHETIC'
  and status = 'DEACTIVATED'
  and email is null
  and name in ('Identity provider (SCIM)', 'Workload identity');

update organization_user
set type = 'IDENTITY'
where type = 'SYNTHETIC';
