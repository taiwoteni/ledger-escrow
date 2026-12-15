package io.github.taiwoteni.ledgerescrow.ledger;

public enum AccountKind {
    /** A customer wallet. Can never go negative. */
    USER,
    /** Holds one escrow's money between funding and release or refund. */
    ESCROW,
    /** Where deposited money comes from. May go negative: its balance is minus everything deposited. */
    EXTERNAL
}
