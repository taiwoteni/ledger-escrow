# ledger-escrow

[![CI](https://github.com/taiwoteni/ledger-escrow/actions/workflows/ci.yml/badge.svg)](https://github.com/taiwoteni/ledger-escrow/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

A double-entry ledger and escrow state machine in Spring Boot and PostgreSQL: balanced, append-only postings, idempotent writes, row-level locking, and nightly reconciliation.

## The problem

A marketplace that holds a buyer's money until the goods arrive is only as trustworthy as its ledger: a retried request that pays twice, or two concurrent requests that both spend the same balance, is real money lost. This project shows one way to make those failures impossible rather than unlikely, and to prove it under load.

I've built escrow payments in production under NDA. This is a public, from-scratch version of the ideas, using no code from any employer or client.

## Architecture

```mermaid
flowchart LR
    client([API client]) -->|X-Api-Key, Idempotency-Key| filter[API key filter]
    filter --> idem[Idempotency<br/>claim key in same txn]
    idem --> escrow[Escrow service<br/>state machine]
    idem --> ledger[Ledger service<br/>the only writer of money]
    escrow --> ledger
    subgraph pg [PostgreSQL]
        accounts[(accounts<br/>cached balances)]
        journal[(journal<br/>append-only)]
        escrows[(escrows +<br/>transitions)]
        keys[(idempotency_keys)]
        outbox[(outbox_events)]
    end
    ledger -->|SELECT ... FOR UPDATE<br/>in id order| accounts
    ledger --> journal
    escrow --> escrows
    escrow --> outbox
    idem --> keys
    relay[Outbox relay] -->|SKIP LOCKED| outbox
    recon[Nightly reconciliation<br/>REPEATABLE READ snapshot] --> journal
    recon --> accounts
```

Every write runs in one database transaction: claim the idempotency key, lock the escrow (if any), lock the accounts in id order, check balances, append the journal entries, update the cached balances, record the escrow transition and its outbox event. Either all of it commits or none of it does. More in [docs/architecture.md](docs/architecture.md).

### What enforces what

| Rule | Enforced by |
| --- | --- |
| Every transaction balances (debits = credits) | The app before writing, and a deferred constraint trigger at commit |
| The journal can't be edited or deleted | Database triggers on `UPDATE`, `DELETE` and `TRUNCATE` |
| User balances never go negative | The app under row lock, and a `CHECK` constraint |
| A retried request posts once | Idempotency key claimed in the same transaction as the write |
| Two actions on one escrow can't both win | Escrow row lock, then the transition table |
| Cached balances match the journal | Nightly reconciliation that flags any drift |

## Quick start

Needs Docker. Running the tests also needs JDK 25.

```sh
git clone https://github.com/taiwoteni/ledger-escrow.git
cd ledger-escrow
make up      # builds the app, starts it with Postgres, waits until healthy
make seed    # three accounts, deposits, a transfer, one released and one disputed escrow; prints their ids
make test    # 28 tests against a real Postgres (Testcontainers)
make bench   # the benchmark below
```

The API is at http://localhost:8080 with interactive docs at http://localhost:8080/docs.
- Every `/api` request needs an `X-Api-Key` header: `local-dev-key` by default.
- Every write to accounts, money or escrows also needs an `Idempotency-Key`. Reconciliation doesn't.
- Amounts are in minor units (kobo).

### Try it

`make seed` prints the ids of its accounts (Ada the buyer, Kemi the seller) and escrows. Use them below.

```sh
export LEDGER_API_KEY=local-dev-key   # the default in .env.example; change it outside local development
key=$(uuidgen)
curl -i localhost:8080/api/transfers \
  -H "X-Api-Key: $LEDGER_API_KEY" -H "Idempotency-Key: $key" -H 'Content-Type: application/json' \
  -d '{"fromAccountId": "<Ada>", "toAccountId": "<Kemi>", "amount": 2500}'
```

```
HTTP/1.1 201
Idempotent-Replayed: false
{"transactionId":"a6f37319-…","kind":"TRANSFER","reference":null,
 "legs":[{"accountId":"4eae63cd-…","direction":"DEBIT","amount":2500},
         {"accountId":"cb9c442d-…","direction":"CREDIT","amount":2500}]}
```

Then try the cases idempotency exists for:
- **A retry.** Send the same request again with the same key, as a client would after a timeout. The response is identical, with `Idempotent-Replayed: true`, and nothing is posted twice.
- **A reused key.** The same key with a different amount is refused with `422 Idempotency key reused`.

Next, settle the disputed escrow, and reconcile:

```sh
curl -X POST localhost:8080/api/escrows/<disputed>/refund \
  -H "X-Api-Key: $LEDGER_API_KEY" -H "Idempotency-Key: $(uuidgen)"
curl -X POST localhost:8080/api/reconciliations -H "X-Api-Key: $LEDGER_API_KEY"
```

- **The refund** returns the escrow in state `REFUNDED`. Its `history` lists every transition. The ones that moved money (`FUND`, `REFUND`) are linked to their journal transaction.
- **Reconciliation** recomputes every balance from the journal. Here it is with the id and timestamps left out:

```json
{"accountsChecked":6,"escrowsChecked":2,"totalDebits":6652500,"totalCredits":6652500,"balanceSum":0,"drifts":[]}
```

| Endpoint | What it does |
| --- | --- |
| `POST /api/accounts` | Open a user account |
| `GET /api/accounts/{id}`, `/entries` | Balance and statement |
| `POST /api/deposits`, `/api/transfers` | Move money (amounts in minor units) |
| `POST /api/escrows` | Open an escrow between buyer and seller |
| `POST /api/escrows/{id}/{action}` | `fund`, `ship`, `deliver`, `dispute`, `release`, `refund` |
| `POST /api/reconciliations`, `GET .../latest` | Reconcile now, or read the last report |

## The number

**10,000 concurrent transfers, 1,000 retried with the same idempotency key: zero double-postings, money conserved to the unit, and zero drift on reconciliation.**

| Measure | 100 accounts | 2 accounts (worst-case contention) |
| --- | --- | --- |
| Transfers / client threads | 10,000 / 50 | 10,000 / 50 |
| Retries replayed without a second posting | 1,000 of 1,000 | 1,000 of 1,000 |
| Throughput | 1,592 transfers/s | 462 transfers/s |
| Latency p50 / p95 / p99 | 27.7 / 43.7 / 57.9 ms | 108.4 / 132.7 / 152.0 ms |
| Money conserved | 100,000,000 of 100,000,000 | 2,000,000 of 2,000,000 |
| Reconciliation | clean, zero drift | clean, zero drift |

How it was measured: `make bench` ([LedgerBenchmarkTest](src/test/java/io/github/taiwoteni/ledgerescrow/bench/LedgerBenchmarkTest.java)) on an Apple M3 Pro (12 cores, 18 GB), PostgreSQL 18.7 in Docker, the app and the HTTP client in one JVM, connection pool of 20. Every request goes over real HTTP through the API key filter and idempotency layer. Run `-Dbench.accounts=2` for the contention column. Throughput depends on the machine; the invariants don't.

The second column is the cost of [row locking](docs/decisions/0002-locking-strategy.md): when every transfer touches the same two accounts they queue on the same locks, and throughput drops by about 3.4x. Correctness doesn't change.

## Failure modes and limits

- **Hot accounts serialise.** All writes to one account queue on its row lock; see the 2-account column above. Every deposit also locks the single external funding account.
- **Idempotency keys never expire.** The table grows without limit; a production version needs a retention window.
- **Outbox delivery is at-least-once.** A crash between publishing and marking re-sends the batch; consumers must deduplicate by event id.
- **One currency, one API key.** No multi-currency, no per-user authorisation.

The full list, with triggers and mitigations: [docs/failure-modes.md](docs/failure-modes.md).

## Decisions

| | Decision |
| --- | --- |
| [0002](docs/decisions/0002-locking-strategy.md) | Pessimistic row locks, always taken in account-id order |
| [0003](docs/decisions/0003-append-only-journal.md) | An append-only journal; corrections are reversing entries |
| [0004](docs/decisions/0004-idempotency-in-the-same-transaction.md) | Idempotency keys claimed in the same transaction as the write |
| [0005](docs/decisions/0005-escrow-state-machine.md) | The escrow lifecycle as an explicit transition table |
| [0006](docs/decisions/0006-holding-account-per-escrow.md) | One holding account per escrow, and cached balances checked by reconciliation |

## Future work

Out of scope on purpose (the project's "won't build" list):

- Real payment-provider integration (card, bank transfer, payouts).
- A user interface.
- Authentication beyond a single API key, and per-user authorisation of escrow actions.
- Multiple currencies and FX.

Natural next steps: an expiry window for idempotency keys, a real broker behind the outbox relay, balance snapshots so reconciliation stays fast as the journal grows, and sharding hot accounts into sub-accounts.

## Licence

[MIT](LICENSE)
