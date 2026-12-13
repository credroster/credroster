-- Where a credential's value may be sent: a fingerprint of its source's destination settings (base URL, address
-- settings, the headers that carry the value) when the value was added. If an admin points the source somewhere else,
-- Credroster stops sending a person's value until its owner confirms the new address (review 2026-12-03, finding 02).
-- Existing credentials are pinned to their source's current settings at the next start (DestinationPins).
alter table credential add column destination varchar(64);
