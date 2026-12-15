# 0005. The escrow lifecycle as an explicit transition table

- Status: accepted
- Date: 2026-12-15

## Context

An escrow moves money twice and can be disputed. The dangerous bugs are transitions that should be impossible: releasing before funding, or refunding after release. The rules need to be easy to read and impossible to bypass.

## Options considered

1. Status checks scattered through service methods (`if (state == FUNDED) ...`): quick, and the rules end up spread across the code.
2. A state-machine library such as Spring Statemachine: powerful, heavy for seven states, and its configuration hides the rules.
3. A transition table on the state enum, plus a row lock on the escrow.

## Decision

Option 3. `EscrowState` holds a map of `(state, action) -> next state`; anything not in the table is illegal and returns 409 with the actions that are allowed. The service locks the escrow row before reading its state, so two concurrent actions can't both pass the check. Each transition, its journal transaction and its outbox event are written in one database transaction, and transitions are append-only.

## Consequences

The whole lifecycle fits on one screen and a unit test checks all 42 state-action pairs. A race between release and refund on one disputed escrow settles exactly once (tested with 20 concurrent attempts). There are no guards on who may perform an action; that belongs with authentication, which is out of scope.
