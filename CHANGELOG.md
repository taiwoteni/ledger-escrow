# Changelog

All notable changes to this project are recorded here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Changed

- The README's quick start walks through `make seed`'s data with real responses: a transfer, its retry, a reused key, a refund and a reconciliation. It also says which requests need an `Idempotency-Key`: reconciliation doesn't.

## [0.1.0] - 2026-12-15

### Added

- Double-entry ledger: accounts with cached balances, an append-only journal, deposits and transfers.
- Database-enforced rules: balanced transactions at commit, no edits to the journal, no negative user balances.
- Escrow state machine (created, funded, in transit, delivered, disputed, released, refunded) with a holding account per escrow.
- Idempotency keys on every write, claimed in the same transaction as the write.
- Row locking in account-id order on every balance-changing path.
- Transactional outbox with a relay, and a nightly reconciliation job with an on-demand endpoint.
- API key authentication, OpenAPI docs, problem-detail errors.
- 28 tests against a real Postgres, including concurrency invariants and races; a benchmark of 10,000 transfers from 50 threads.
