-- Access reviews (roadmap C2): an admin asks the owners of credentials whether they still need them; unanswered ones are
-- revoked or flagged at the deadline. Rows are never deleted: a review, and what each owner was shown and answered, is
-- evidence for auditors.

create table access_review
(
    id              uuid primary key,
    organization_id uuid        not null references organization (id),
    name            text        not null,
    -- ALL, or SOURCE with scope_source naming the source (a spec's source: github, gitlab, apikey:<key>, ...).
    scope           text        not null,
    scope_source    text,
    deadline        timestamptz not null,
    -- What happens to unanswered items at the deadline: REVOKE or FLAG.
    deadline_action text        not null,
    -- OPEN, CLOSED or CANCELLED.
    status          text        not null,
    started_by      uuid        not null references organization_user (id),
    started_at      timestamptz not null,
    -- Who closed or cancelled it; null when the deadline closed it.
    closed_by       uuid references organization_user (id),
    closed_at       timestamptz,
    -- JSON written at close: counts per outcome, who did not answer, what was revoked while still being read.
    summary         text
);
create index access_review_org_idx on access_review (organization_id, started_at desc);

-- One item per owner and spec: "do you still need this access?". credential_id is the value current when the review
-- started; decided_credential_id the one current when it was decided (the owner may have replaced it meanwhile).
create table access_review_item
(
    id                    uuid primary key,
    review_id             uuid        not null references access_review (id),
    organization_id       uuid        not null references organization (id),
    owner_id              uuid        not null references organization_user (id),
    spec_id               uuid        not null references credential_spec (id),
    credential_id         uuid        not null references credential (id),
    decided_credential_id uuid references credential (id),
    -- JSON: what the reviewer was shown when the review started (spec, scopes, account, verification, readers).
    snapshot              text        not null,
    -- PENDING, CONFIRMED, REVOKED, AUTO_REVOKED, FLAGGED, GONE, ERROR or CANCELLED.
    status                text        not null,
    decided_by            uuid references organization_user (id),
    decided_at            timestamptz,
    note                  text,
    -- The source's answer to a revocation, why an item is GONE, or the error that stopped it.
    outcome               text,
    unique (review_id, owner_id, spec_id)
);
create index access_review_item_review_idx on access_review_item (review_id);
create index access_review_item_owner_idx on access_review_item (owner_id, status);
