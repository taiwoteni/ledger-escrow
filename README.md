# ledger-escrow

[![CI](https://github.com/taiwoteni/ledger-escrow/actions/workflows/ci.yml/badge.svg)](https://github.com/taiwoteni/ledger-escrow/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

A double-entry ledger and escrow state machine in Spring Boot and PostgreSQL: balanced, append-only postings, idempotent writes, row-level locking, and nightly reconciliation.

## The problem

<!-- Two sentences: what goes wrong without this, and for whom. -->

## Architecture

```mermaid
flowchart LR
    client[Client] -->|HTTP JSON| api[Spring Boot service]
    api -->|JdbcClient| db[(PostgreSQL)]
```

More detail, including the main request flow, in [docs/architecture.md](docs/architecture.md).

## Quick start

Needs Docker. Running the tests also needs JDK 25.

```sh
git clone https://github.com/taiwoteni/ledger-escrow.git
cd ledger-escrow
make up      # builds the app, starts it with Postgres, waits until healthy
make seed    # loads demo data
make test    # integration tests against a real Postgres (Testcontainers)
```

The API is at http://localhost:8080, with interactive docs at http://localhost:8080/docs.

## The number

<!-- One hard number: a benchmark, a tested invariant, or a measured latency. -->

| Metric | Result | How it was measured |
| --- | --- | --- |
| | | Machine, load, and the exact command |

## Failure modes and limits

<!-- The two or three that matter most. The full list is in docs/failure-modes.md. -->

See [docs/failure-modes.md](docs/failure-modes.md).

## Decisions

Recorded in [docs/decisions/](docs/decisions/), one file per decision.

## Future work

<!-- Anything from the "won't build" list goes here, not into the code. -->

## Licence

[MIT](LICENSE)
