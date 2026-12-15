-- Results of each reconciliation run and every mismatch it found (see ADR 0006).
create table reconciliation_runs (
    id               uuid primary key default gen_random_uuid(),
    started_at       timestamptz not null,
    finished_at      timestamptz not null,
    accounts_checked int         not null,
    escrows_checked  int         not null,
    total_debits     bigint      not null,
    total_credits    bigint      not null,
    balance_sum      bigint      not null,
    drift_count      int         not null
);

create table reconciliation_drifts (
    id             bigint generated always as identity primary key,
    run_id         uuid   not null references reconciliation_runs (id),
    kind           text   not null check (kind in ('ACCOUNT_BALANCE', 'ESCROW_HOLDING')),
    account_id     uuid   not null references accounts (id),
    escrow_id      uuid references escrows (id),
    expected       bigint not null,
    actual         bigint not null
);

create index reconciliation_drifts_run_idx on reconciliation_drifts (run_id);
