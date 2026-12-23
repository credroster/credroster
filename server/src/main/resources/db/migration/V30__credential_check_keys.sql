-- Each credential's checks now carry a key, so at most one check per credential is pending and asking for a check now
-- (after a spec changes, or by hand) brings it forward instead of starting a second recurring chain.
-- Older pending checks had no key; keep the soonest one per credential and key it.
delete from job later
using job sooner
where later.type = 'credential.validate' and sooner.type = 'credential.validate'
  and later.status = 'PENDING' and sooner.status = 'PENDING'
  and later.singleton_key is null and sooner.singleton_key is null
  and later.payload = sooner.payload
  and (later.run_at > sooner.run_at or (later.run_at = sooner.run_at and later.id > sooner.id));

update job set singleton_key = 'credential.validate:' || payload
where type = 'credential.validate' and status = 'PENDING' and singleton_key is null;
