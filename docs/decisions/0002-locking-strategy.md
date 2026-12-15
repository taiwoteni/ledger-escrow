# 0002. Pessimistic row locks, taken in account-id order

- Status: accepted
- Date: 2026-12-15

## Context

Two transfers that read the same balance and both decide there is enough money will overspend it. Every balance-changing write needs a way to see the latest balance and stop anyone else changing it until it commits.

## Options considered

1. `SELECT ... FOR UPDATE` on every account a posting touches, always in id order: predictable, no retry loop; contended accounts queue.
2. `SERIALIZABLE` isolation with automatic retries: less locking code, but every caller needs a retry loop and throughput collapses under contention as transactions abort.
3. Optimistic version column per account: no waiting, but retries spike exactly when one account is busy.

## Decision

Option 1. `LedgerService.post` locks all involved accounts with one `ORDER BY id FOR UPDATE` query before checking balances. Because every writer locks in the same order, two postings over overlapping accounts wait for each other instead of deadlocking. Escrow actions lock the escrow row first, then the accounts, and nothing locks in the reverse order.

## Consequences

A hot account serialises its writers: with all 10,000 benchmark transfers on two accounts, throughput falls from 1,592 to 462 per second. In exchange there are no retries, no deadlocks (the concurrency test runs 2,000 overlapping transfers on 16 threads with none), and the code reads top to bottom.
