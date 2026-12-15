package io.github.taiwoteni.ledgerescrow.escrow;

import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.DELIVER;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.DISPUTE;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.FUND;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.REFUND;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.RELEASE;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowAction.SHIP;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowState.CREATED;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowState.DELIVERED;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowState.DISPUTED;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowState.FUNDED;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowState.IN_TRANSIT;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowState.REFUNDED;
import static io.github.taiwoteni.ledgerescrow.escrow.EscrowState.RELEASED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Checks the whole 7 x 6 matrix: the nine listed transitions are allowed and every other pair is rejected. */
class EscrowStateTest {

    private static final Map<String, EscrowState> EXPECTED = Map.of(
            key(CREATED, FUND), FUNDED,
            key(FUNDED, SHIP), IN_TRANSIT,
            key(FUNDED, REFUND), REFUNDED,
            key(IN_TRANSIT, DELIVER), DELIVERED,
            key(IN_TRANSIT, DISPUTE), DISPUTED,
            key(DELIVERED, RELEASE), RELEASED,
            key(DELIVERED, DISPUTE), DISPUTED,
            key(DISPUTED, RELEASE), RELEASED,
            key(DISPUTED, REFUND), REFUNDED);

    @Test
    void everyStateActionPairMatchesTheTable() {
        int allowed = 0;
        for (EscrowState state : EscrowState.values()) {
            for (EscrowAction action : EscrowAction.values()) {
                EscrowState expected = EXPECTED.get(key(state, action));
                if (expected == null) {
                    assertThat(state.after(action))
                            .as("%s --%s-->", state, action)
                            .isEmpty();
                } else {
                    assertThat(state.after(action))
                            .as("%s --%s-->", state, action)
                            .contains(expected);
                    allowed++;
                }
            }
        }
        assertThat(allowed).isEqualTo(9);
    }

    @Test
    void onlyReleasedAndRefundedAreTerminal() {
        for (EscrowState state : EscrowState.values()) {
            boolean terminal = state == RELEASED || state == REFUNDED;
            assertThat(state.isTerminal()).as(state.name()).isEqualTo(terminal);
            assertThat(state.allowedActions().isEmpty()).as(state.name()).isEqualTo(terminal);
        }
    }

    @Test
    void fundsAreHeldExactlyBetweenFundingAndSettlement() {
        assertThat(CREATED.holdsFunds()).isFalse();
        assertThat(FUNDED.holdsFunds()).isTrue();
        assertThat(IN_TRANSIT.holdsFunds()).isTrue();
        assertThat(DELIVERED.holdsFunds()).isTrue();
        assertThat(DISPUTED.holdsFunds()).isTrue();
        assertThat(RELEASED.holdsFunds()).isFalse();
        assertThat(REFUNDED.holdsFunds()).isFalse();
    }

    private static String key(EscrowState state, EscrowAction action) {
        return state + "/" + action;
    }
}
