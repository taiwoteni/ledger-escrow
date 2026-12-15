# 0003. An append-only journal; corrections are reversing entries

- Status: accepted
- Date: 2026-12-15

## Context

A ledger is evidence. If an entry can be edited, a balance can be "fixed" with no record of what was wrong or who changed it, and an audit can't be trusted.

## Options considered

1. Mutable entries, fixed in place when wrong: simple, and destroys the history.
2. Append-only by convention in the application: honest code, but any script or admin with database access can still edit.
3. Append-only enforced by the database, with corrections posted as new reversing transactions.

## Decision

Option 3. Triggers reject `UPDATE`, `DELETE` and `TRUNCATE` on `journal_transactions`, `journal_entries` and `escrow_transitions`. A deferred constraint trigger rejects, at commit, any journal transaction whose debits and credits don't match or that has fewer than two entries. A mistake is corrected by posting the opposite transaction, so both the error and the fix stay visible.

## Consequences

Tests can't clean the database between runs, so each test creates its own accounts and asserts only on those. A superuser can still disable triggers; this protects against bugs and casual edits, not against someone with full control of the database (that would need the journal anchored externally, for example signed or hash-chained).
