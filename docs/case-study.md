# Case study

**Problem.** In an escrow marketplace the ledger is the product. A client that retries a timed-out request can pay twice; two requests that read the same balance can both spend it; a "quick fix" to a balance erases the evidence of what went wrong. These bugs don't show up in a demo. They show up under load, months later, as money that can't be explained.

**Approach.** Everything happens in one PostgreSQL transaction per request: claim the idempotency key, lock the escrow, lock the accounts in id order, check balances, append balanced entries, record the transition and its outbox event. The database enforces the rules the application might forget: the journal is append-only, every transaction must balance at commit, and user balances can't go negative.

**Hardest trade-off.** Pessimistic row locks over serializable isolation ([ADR 0002](decisions/0002-locking-strategy.md)). Locks make hot accounts queue, and the benchmark shows it: throughput drops from 1,592 to 462 transfers per second when all traffic hits two accounts. In exchange there are no retries and no deadlocks, and correctness doesn't depend on load.

**Result.** 10,000 concurrent HTTP transfers from 50 threads, 1,000 of them retried with the same key: zero double-postings, money conserved to the unit, zero drift on reconciliation.

**What I'd change.** Scope idempotency keys per client and give them an expiry before anything else.
