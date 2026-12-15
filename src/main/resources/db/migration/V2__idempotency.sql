-- Idempotency keys are claimed in the same transaction as the write they protect (see ADR 0004).
create table idempotency_keys (
    key             text primary key check (length(key) between 1 and 200),
    request_hash    text        not null,
    response_status int,
    response_body   text,
    created_at      timestamptz not null default now()
);
