package io.github.taiwoteni.ledgerescrow.escrow;

import java.util.Locale;

public enum EscrowAction {
    /** Buyer pays in: money moves buyer to holding. */
    FUND,
    SHIP,
    DELIVER,
    DISPUTE,
    /** Seller is paid: money moves holding to seller. */
    RELEASE,
    /** Buyer is repaid: money moves holding to buyer. */
    REFUND;

    static EscrowAction fromPath(String value) {
        try {
            return valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    String pathName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
