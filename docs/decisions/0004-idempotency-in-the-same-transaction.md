# 0004. Idempotency keys claimed in the same transaction as the write

- Status: accepted
- Date: 2026-12-15

## Context

Clients retry after timeouts, and a timeout doesn't say whether the first attempt committed. Without protection, a retried transfer pays twice.

## Options considered

1. Store keys in Redis or another cache: fast, but the key and the write live in different systems, so a crash between them leaves the two disagreeing.
2. Store keys in Postgres, in a separate transaction before or after the write: same database, same gap.
3. Claim the key with `INSERT ... ON CONFLICT DO NOTHING` inside the same transaction as the write, and store the response there too.

## Decision

Option 3. The key, a hash of the request, and the response commit or roll back with the posting itself. A concurrent duplicate blocks on the unique key until the first transaction ends, then replays its response; if the first rolled back, the duplicate runs instead. Reusing a key for a different request is rejected with 422. Failed requests roll back their key, so a request refused for insufficient funds can be retried with the same key after a deposit.

## Consequences

Exactly-once posting with no extra infrastructure: 20 concurrent copies of one request post once, and 1,000 retries in the benchmark replay without a second posting. Keys are global, not scoped per client, and never expire; a production version needs per-client scoping and a retention window.
