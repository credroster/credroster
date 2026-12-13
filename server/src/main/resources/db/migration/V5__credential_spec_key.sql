-- A URL-safe key for each spec, used by applications in /api/v1/credentials/{key}. The name stays free text for
-- display. Existing specs get a key made from their name; duplicates within an organization get -2, -3, ...
alter table credential_spec add column key text;

with base as (
    select id,
           organization_id,
           created_at,
           coalesce(nullif(left(trim(both '-' from regexp_replace(lower(name), '[^a-z0-9]+', '-', 'g')), 60), ''),
                    'spec') as k
    from credential_spec),
     numbered as (
         select id, k, row_number() over (partition by organization_id, k order by created_at, id) as n
         from base)
update credential_spec s
set key = case when numbered.n = 1 then numbered.k else numbered.k || '-' || numbered.n end
from numbered
where s.id = numbered.id;

alter table credential_spec
    alter column key set not null,
    add constraint credential_spec_key_unique unique (organization_id, key);
