-- Escrows, their append-only transition history, and the event outbox.

create table escrows (
    id                 uuid primary key default gen_random_uuid(),
    buyer_account_id   uuid        not null references accounts (id),
    seller_account_id  uuid        not null references accounts (id),
    -- Each escrow holds its money in its own ledger account (see ADR 0006).
    holding_account_id uuid        not null unique references accounts (id),
    amount             bigint      not null check (amount > 0),
    state              text        not null check (state in
        ('CREATED', 'FUNDED', 'IN_TRANSIT', 'DELIVERED', 'DISPUTED', 'RELEASED', 'REFUNDED')),
    created_at         timestamptz not null default now(),
    updated_at         timestamptz not null default now(),
    constraint buyer_is_not_seller check (buyer_account_id <> seller_account_id)
);

create table escrow_transitions (
    id                     bigint generated always as identity primary key,
    escrow_id              uuid        not null references escrows (id),
    action                 text        not null,
    from_state             text,
    to_state               text        not null,
    journal_transaction_id uuid references journal_transactions (id),
    created_at             timestamptz not null default now()
);

create index escrow_transitions_escrow_idx on escrow_transitions (escrow_id, id);

create trigger escrow_transitions_append_only
    before update or delete on escrow_transitions
    for each row execute function forbid_change();

-- Transactional outbox: events are written in the same transaction as the change they describe,
-- then relayed by a poller, so a committed change can never lose its event.
create table outbox_events (
    id             bigint generated always as identity primary key,
    aggregate_type text        not null,
    aggregate_id   uuid        not null,
    event_type     text        not null,
    payload        jsonb       not null,
    created_at     timestamptz not null default now(),
    published_at   timestamptz
);

create index outbox_events_unpublished_idx on outbox_events (id) where published_at is null;
