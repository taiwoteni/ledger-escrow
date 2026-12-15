# Failure modes and limits

| Failure | Trigger | Effect | How it shows up | Mitigation |
| --- | --- | --- | --- | --- |
| Hot account | Many concurrent writes to one account | Writers queue on its row lock; latency rises, throughput falls (462/s with all traffic on two accounts) | p95/p99 latency, Hikari pool wait time | Shard into sub-accounts; batch small credits |
| External funding source contention | Many concurrent deposits | Every deposit locks the same account | Deposit latency | Split the funding source per provider or per shard |
| Connection pool exhausted | More concurrent requests than pool connections (20) | Requests wait for a connection, then time out | Hikari timeout errors | Size the pool to the database, not to the request rate |
| Client retries without a key | Client bug | Retry posts twice | Duplicate transfers in the statement | Every write endpoint requires `Idempotency-Key` (400 without it) |
| Key reused for a different request | Client bug | Rejected | 422 "Idempotency key reused" | Clients generate a new key per logical request |
| Idempotency table growth | Keys never expire | Table and index grow forever | Table size | Retention window (e.g. 24 to 72 hours) with a cleanup job |
| Process dies after publishing, before marking | Crash in the relay | Batch is published again | Duplicate events downstream | Consumers deduplicate by event id (delivery is at-least-once) |
| Cached balance drifts | Code or a person bypasses `LedgerService` | Balance disagrees with the journal | Reconciliation drift row and a warning log | Investigate, then post a correcting transaction |
| Database unavailable | Container stopped, network partition | All writes and reads fail with 5xx; nothing is half-written | Health check goes red | Retries with the same idempotency key once it's back |
| Superuser disables triggers | Full database access | The journal can be edited | Not detected by the app | Out of scope; would need external anchoring (signed or hash-chained journal) |

## Known limits

- Measured at 1,592 transfers per second across 100 accounts and 462 per second across 2, on one laptop (see the README). Not tested across machines or under network latency.
- Reconciliation sums the whole journal in one snapshot. That's fine at this size; a large ledger needs balance snapshots so each run only sums recent entries.
- One currency. Amounts are integers in minor units, so there is no rounding, and no FX.

## Not handled

- Who is allowed to fund, ship, release or refund an escrow. Any holder of the API key can do anything; real authorisation belongs with real authentication.
- Payment providers. Deposits are simulated by debiting an external funding account.
