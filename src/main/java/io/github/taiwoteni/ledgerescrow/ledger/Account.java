package io.github.taiwoteni.ledgerescrow.ledger;

import java.time.OffsetDateTime;
import java.util.UUID;

/** An account and its cached balance, in minor units. */
public record Account(
        UUID id, String name, AccountKind kind, long balance, boolean allowNegative, OffsetDateTime createdAt) {}
