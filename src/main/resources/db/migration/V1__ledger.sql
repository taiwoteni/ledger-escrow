-- Accounts, the double-entry journal, and the database-level rules that keep it honest.
-- Amounts are integers in minor units (for example kobo or cents). One currency only.

create table accounts (
    id             uuid primary key default gen_random_uuid(),
    name           text        not null check (length(name) between 1 and 200),
    kind           text        not null check (kind in ('USER', 'ESCROW', 'EXTERNAL')),
    -- Cached balance: credits minus debits. Updated in the same transaction as the entries,
    -- and checked against the entries by the reconciliation job.
    balance        bigint      not null default 0,
    allow_negative boolean     not null default false,
    created_at     timestamptz not null default now(),
    constraint balance_not_negative check (allow_negative or balance >= 0)
);

-- Money entering the system (deposits) is drawn from this account, which may go negative.
-- Its balance is minus the total ever deposited, so all balances always sum to zero.
insert into accounts (id, name, kind, allow_negative)
values ('00000000-0000-0000-0000-000000000001', 'External funding source', 'EXTERNAL', true);

create table journal_transactions (
    id         uuid primary key default gen_random_uuid(),
    kind       text        not null check (kind in ('DEPOSIT', 'TRANSFER', 'ESCROW_FUND', 'ESCROW_RELEASE', 'ESCROW_REFUND')),
    reference  text,
    created_at timestamptz not null default now()
);

create table journal_entries (
    id             bigint generated always as identity primary key,
    transaction_id uuid        not null references journal_transactions (id),
    account_id     uuid        not null references accounts (id),
    direction      text        not null check (direction in ('DEBIT', 'CREDIT')),
    amount         bigint      not null check (amount > 0),
    created_at     timestamptz not null default now()
);

create index journal_entries_account_idx on journal_entries (account_id, id);
create index journal_entries_transaction_idx on journal_entries (transaction_id);

-- Rule 1: the journal is append-only. Corrections are new, reversing transactions.
create function forbid_change() returns trigger
    language plpgsql as
$$
begin
    raise exception '% is append-only: % is not allowed', tg_table_name, tg_op
        using errcode = 'P0001';
end;
$$;

create trigger journal_transactions_append_only
    before update or delete on journal_transactions
    for each row execute function forbid_change();
create trigger journal_transactions_no_truncate
    before truncate on journal_transactions
    for each statement execute function forbid_change();
create trigger journal_entries_append_only
    before update or delete on journal_entries
    for each row execute function forbid_change();
create trigger journal_entries_no_truncate
    before truncate on journal_entries
    for each statement execute function forbid_change();

-- Rule 2: every journal transaction balances (debits = credits) and has at least two entries.
-- Checked at commit, so a transaction's entries can be inserted one at a time.
create function check_transaction_balanced() returns trigger
    language plpgsql as
$$
declare
    imbalance   bigint;
    entry_count int;
begin
    select coalesce(sum(case direction when 'DEBIT' then amount else -amount end), 0), count(*)
    into imbalance, entry_count
    from journal_entries
    where transaction_id = new.transaction_id;

    if imbalance <> 0 or entry_count < 2 then
        raise exception 'journal transaction % is unbalanced: debits minus credits = %, entries = %',
            new.transaction_id, imbalance, entry_count
            using errcode = '23514';
    end if;
    return null;
end;
$$;

create constraint trigger journal_entries_balanced
    after insert on journal_entries
    deferrable initially deferred
    for each row execute function check_transaction_balanced();
