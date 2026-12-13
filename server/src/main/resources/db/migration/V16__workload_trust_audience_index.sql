-- Workload authentication narrows candidate policies by (organization, issuer, audience): when each identity has its
-- own audience, a token is matched against just that identity's policies rather than every policy on the shared issuer.
create index workload_trust_issuer_aud_idx on workload_trust (organization_id, issuer, audience);
