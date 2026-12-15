# Architecture

## Context

```mermaid
flowchart LR
    client([API client]) -->|HTTPS + X-Api-Key| svc[ledger-escrow service]
    svc --> db[(PostgreSQL 18)]
    svc -.->|events, at least once| consumer[Downstream consumer<br/>log today, broker later]
```

One Spring Boot service and one PostgreSQL database. No cache, no queue: every guarantee comes from database transactions, so there is one place where truth lives.

## Code layout

Package by feature. Each package owns its controller, service and SQL.

| Package | Responsibility |
| --- | --- |
| `ledger` | Accounts, the journal, deposits and transfers. `LedgerService.post` is the only code that writes entries or changes a balance. |
| `escrow` | The state machine (`EscrowState`), escrow actions, holding accounts. Moves money only through `LedgerService`. |
| `idempotency` | Claims keys and replays stored responses. |
| `outbox` | Writes events in the caller's transaction; a relay publishes them. |
| `reconciliation` | Recomputes balances from the journal and records drift. |
| `api` | API key filter and problem-detail errors. |

## Main flow: funding an escrow

```mermaid
sequenceDiagram
    participant C as Client
    participant I as Idempotency
    participant E as EscrowService
    participant L as LedgerService
    participant D as PostgreSQL
    C->>I: POST /api/escrows/{id}/fund (Idempotency-Key)
    I->>D: BEGIN; INSERT key ON CONFLICT DO NOTHING
    alt key already claimed
        I->>D: SELECT stored response
        I-->>C: stored response, Idempotent-Replayed: true
    else new key
        I->>E: apply(id, FUND)
        E->>D: SELECT escrow FOR UPDATE
        E->>E: CREATED --fund--> FUNDED? (transition table)
        E->>L: post(buyer -amount, holding +amount)
        L->>D: SELECT accounts FOR UPDATE ORDER BY id
        L->>L: buyer balance >= amount?
        L->>D: INSERT journal transaction + 2 entries; UPDATE balances
        E->>D: UPDATE escrow state; INSERT transition; INSERT outbox event
        I->>D: UPDATE key with response
        I->>D: COMMIT (deferred trigger checks debits = credits)
        I-->>C: 200 escrow, Idempotent-Replayed: false
    end
```

If any step fails, the whole transaction rolls back, including the idempotency key, so the client can retry.

## Data model

| Table | Invariant |
| --- | --- |
| `accounts` | `balance` = credits minus debits of its entries; never negative unless `allow_negative` (only the external funding source) |
| `journal_transactions` | Append-only; at least two entries; debits = credits |
| `journal_entries` | Append-only; amount > 0 |
| `escrows` | `state` is one of seven; holding account holds `amount` exactly while the state holds funds |
| `escrow_transitions` | Append-only; one row per state change, linked to its journal transaction |
| `idempotency_keys` | One row per key; request hash plus stored response |
| `outbox_events` | Written with the change it describes; `published_at` set once relayed |
| `reconciliation_runs`, `_drifts` | One row per run, one per mismatch found |

Every account is credit-normal: credits increase a balance, debits decrease it. A deposit debits the external funding source, which goes negative by the total ever deposited, so the balances of all accounts always sum to zero. Reconciliation checks that too.

## Where state lives

Everything is in PostgreSQL. The service is stateless and can run as several instances: row locks coordinate writers, and the outbox relay uses `FOR UPDATE SKIP LOCKED` so instances share the work without double-sending. Losing the service loses nothing; losing the database loses everything, so backups and replication are the database's job.
