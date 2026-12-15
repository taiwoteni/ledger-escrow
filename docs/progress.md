# Progress

## Week of 2026-12-14

- [x] Ledger: accounts, balanced append-only journal, deposits and transfers, enforced in the database as well as the app
- [x] Escrow state machine with per-escrow holding accounts, idempotent writes, row locking, outbox, reconciliation
- [x] Docs, decision records, benchmark: 10,000 transfers / 50 threads, zero drift

Notes: built from the template-spring-postgres template. All 28 tests pass; line coverage 95.8%.
