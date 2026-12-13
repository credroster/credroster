-- A keyed fingerprint (HMAC-SHA256) of each credential value, so a leaked value can be traced to its credential without
-- storing the value. The key is in Credroster's own secret store. Kept after the value is deleted, so old values are
-- still recognised. Existing credentials get one on their next check.
alter table credential add column value_fingerprint text;
create index credential_fingerprint_idx on credential (organization_id, value_fingerprint);
