# 0006. One holding account per escrow; cached balances checked by reconciliation

- Status: accepted
- Date: 2026-12-15

## Context

Between funding and settlement, escrowed money has to sit somewhere the ledger can see. Separately, balances have to be fast to read and check without summing an ever-growing journal on every request.

## Options considered

1. One shared escrow account for all escrows: simple, but every fund and release locks the same row, which serialises all escrow traffic.
2. A hold on the buyer's balance with no money moving until release: close to card authorisations, with more complex balance rules (available versus ledger balance).
3. A dedicated holding account per escrow, plus a cached balance per account that reconciliation checks against the journal.

## Decision

Option 3. Funding moves money buyer to holding; release moves it holding to seller; refund moves it back to the buyer. Each account stores a cached balance updated in the same transaction as its entries. The nightly reconciliation, running in one `REPEATABLE READ` snapshot, recomputes every balance from the journal, checks each escrow's holding account against its state (the full amount while funded, in transit, delivered or disputed, zero otherwise), and checks that debits equal credits and all balances sum to zero.

## Consequences

No escrow-wide hot row, and an escrow's money is visible as an account balance. Reads are a single row. The cost is one extra account per escrow and a mutable balance column that could drift if something bypassed the ledger service, which is exactly what reconciliation exists to catch (a test tampers with a balance and checks it is flagged).
