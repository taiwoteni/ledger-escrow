package io.github.taiwoteni.ledgerescrow.ledger;

import java.util.UUID;

/** One side of a posting: an amount debited from or credited to one account. */
public record Leg(UUID accountId, Direction direction, long amount) {

    public static Leg debit(UUID accountId, long amount) {
        return new Leg(accountId, Direction.DEBIT, amount);
    }

    public static Leg credit(UUID accountId, long amount) {
        return new Leg(accountId, Direction.CREDIT, amount);
    }
}
