package io.github.taiwoteni.ledgerescrow.escrow;

import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.DELIVER;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.DISPUTE;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.FUND;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.REFUND;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.RELEASE;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.SHIP;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The escrow lifecycle as an explicit transition table (see ADR 0005). Anything not listed here is illegal.
 *
 * <pre>
 * CREATED ──fund──▶ FUNDED ──ship──▶ IN_TRANSIT ──deliver──▶ DELIVERED ──release──▶ RELEASED
 *                     │                  │                      │
 *                   refund            dispute                dispute
 *                     ▼                  ▼                      ▼
 *                  REFUNDED ◀──refund── DISPUTED ──release──▶ RELEASED
 * </pre>
 */
public enum EscrowState {
    CREATED,
    FUNDED,
    IN_TRANSIT,
    DELIVERED,
    DISPUTED,
    RELEASED,
    REFUNDED;

    private static final Map<EscrowState, Map<EscrowAction, EscrowState>> TRANSITIONS =
            new EnumMap<>(EscrowState.class);

    static {
        allow(CREATED, FUND, FUNDED);
        allow(FUNDED, SHIP, IN_TRANSIT);
        allow(FUNDED, REFUND, REFUNDED);
        allow(IN_TRANSIT, DELIVER, DELIVERED);
        allow(IN_TRANSIT, DISPUTE, DISPUTED);
        allow(DELIVERED, RELEASE, RELEASED);
        allow(DELIVERED, DISPUTE, DISPUTED);
        allow(DISPUTED, RELEASE, RELEASED);
        allow(DISPUTED, REFUND, REFUNDED);
    }

    private static void allow(EscrowState from, EscrowAction action, EscrowState to) {
        TRANSITIONS
                .computeIfAbsent(from, s -> new EnumMap<>(EscrowAction.class))
                .put(action, to);
    }

    /** The state this action leads to, or empty if the action isn't allowed from this state. */
    public Optional<EscrowState> after(EscrowAction action) {
        return Optional.ofNullable(TRANSITIONS.getOrDefault(this, Map.of()).get(action));
    }

    public Set<EscrowAction> allowedActions() {
        Map<EscrowAction, EscrowState> next = TRANSITIONS.get(this);
        return next == null
                ? Collections.unmodifiableSet(EnumSet.noneOf(EscrowAction.class))
                : Collections.unmodifiableSet(EnumSet.copyOf(next.keySet()));
    }

    public boolean isTerminal() {
        return !TRANSITIONS.containsKey(this);
    }

    /** Whether the escrow's holding account should contain the escrow amount in this state. */
    public boolean holdsFunds() {
        return this == FUNDED || this == IN_TRANSIT || this == DELIVERED || this == DISPUTED;
    }
}
