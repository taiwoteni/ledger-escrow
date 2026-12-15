package io.github.taiwoteni.ledgerescrow.ledger;

/**
 * Every account here is credit-normal: a credit increases its balance, a debit decreases it. So a transfer
 * debits the payer and credits the payee, and the balances of all accounts always sum to zero.
 */
public enum Direction {
    DEBIT,
    CREDIT;

    long signed(long amount) {
        return this == CREDIT ? amount : -amount;
    }
}
