package io.github.taiwoteni.ledgerescrow.escrow;

import io.github.taiwoteni.ledgerescrow.api.ApiException;
import io.github.taiwoteni.ledgerescrow.ledger.Account;
import io.github.taiwoteni.ledgerescrow.ledger.AccountKind;
import io.github.taiwoteni.ledgerescrow.ledger.AccountRepository;
import io.github.taiwoteni.ledgerescrow.ledger.LedgerService;
import io.github.taiwoteni.ledgerescrow.ledger.Leg;
import io.github.taiwoteni.ledgerescrow.ledger.Posting;
import io.github.taiwoteni.ledgerescrow.ledger.TransactionKind;
import io.github.taiwoteni.ledgerescrow.outbox.Outbox;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EscrowService {

    private final EscrowRepository escrows;
    private final AccountRepository accounts;
    private final LedgerService ledger;
    private final Outbox outbox;

    EscrowService(EscrowRepository escrows, AccountRepository accounts, LedgerService ledger, Outbox outbox) {
        this.escrows = escrows;
        this.accounts = accounts;
        this.ledger = ledger;
        this.outbox = outbox;
    }

    /** Opens an escrow in CREATED state with its own, empty holding account. No money moves yet. */
    @Transactional
    public Escrow create(UUID buyerAccountId, UUID sellerAccountId, long amount) {
        if (buyerAccountId.equals(sellerAccountId)) {
            throw ApiException.unprocessable("Invalid escrow", "Buyer and seller must be different accounts.");
        }
        requireUserAccount(buyerAccountId);
        requireUserAccount(sellerAccountId);

        Account holding = accounts.create("Escrow holding", AccountKind.ESCROW);
        EscrowRepository.Row row = escrows.insert(buyerAccountId, sellerAccountId, holding.id(), amount);
        escrows.recordTransition(row.id(), "CREATE", null, EscrowState.CREATED, null);
        outbox.append("escrow", row.id(), "EscrowCreated", payload(row, null, EscrowState.CREATED, "CREATE", null));
        return view(row.id());
    }

    /**
     * Applies one action. The escrow row is locked first, so two actions on the same escrow can't both pass the
     * state check; the loser sees the new state and is rejected as an illegal transition.
     */
    @Transactional
    public Escrow apply(UUID escrowId, EscrowAction action) {
        EscrowRepository.Row escrow =
                escrows.lock(escrowId).orElseThrow(() -> ApiException.notFound("Escrow", escrowId));
        EscrowState from = escrow.state();
        EscrowState to = from.after(action).orElseThrow(() -> illegalTransition(escrow, action));

        Posting posting = switch (action) {
            case FUND -> move(TransactionKind.ESCROW_FUND, escrow, escrow.buyerAccountId(), escrow.holdingAccountId());
            case RELEASE ->
                move(TransactionKind.ESCROW_RELEASE, escrow, escrow.holdingAccountId(), escrow.sellerAccountId());
            case REFUND ->
                move(TransactionKind.ESCROW_REFUND, escrow, escrow.holdingAccountId(), escrow.buyerAccountId());
            case SHIP, DELIVER, DISPUTE -> null;
        };
        UUID journalTransactionId = posting == null ? null : posting.transactionId();

        escrows.updateState(escrowId, to);
        escrows.recordTransition(escrowId, action.name(), from, to, journalTransactionId);
        outbox.append(
                "escrow", escrowId, eventType(to), payload(escrow, from, to, action.name(), journalTransactionId));
        return view(escrowId);
    }

    @Transactional(readOnly = true)
    public Escrow get(UUID escrowId) {
        return view(escrowId);
    }

    private Posting move(TransactionKind kind, EscrowRepository.Row escrow, UUID from, UUID to) {
        return ledger.post(
                kind,
                "escrow:" + escrow.id(),
                List.of(Leg.debit(from, escrow.amount()), Leg.credit(to, escrow.amount())));
    }

    private Escrow view(UUID escrowId) {
        EscrowRepository.Row row = escrows.find(escrowId).orElseThrow(() -> ApiException.notFound("Escrow", escrowId));
        return new Escrow(
                row.id(),
                row.buyerAccountId(),
                row.sellerAccountId(),
                row.holdingAccountId(),
                row.amount(),
                row.state(),
                row.state().allowedActions(),
                row.createdAt(),
                row.updatedAt(),
                escrows.history(escrowId));
    }

    private void requireUserAccount(UUID id) {
        Account account = accounts.find(id).orElseThrow(() -> ApiException.notFound("Account", id));
        if (account.kind() != AccountKind.USER) {
            throw ApiException.unprocessable("Invalid account", "Account " + id + " is not a USER account.");
        }
    }

    private static ApiException illegalTransition(EscrowRepository.Row escrow, EscrowAction action) {
        List<String> allowed = escrow.state().allowedActions().stream()
                .map(EscrowAction::pathName)
                .toList();
        return new ApiException(
                HttpStatus.CONFLICT,
                "Illegal transition",
                "Escrow " + escrow.id() + " is " + escrow.state() + "; it can't " + action.pathName() + ".",
                Map.of("state", escrow.state(), "action", action.pathName(), "allowedActions", allowed));
    }

    private static String eventType(EscrowState to) {
        return switch (to) {
            case CREATED -> "EscrowCreated";
            case FUNDED -> "EscrowFunded";
            case IN_TRANSIT -> "EscrowShipped";
            case DELIVERED -> "EscrowDelivered";
            case DISPUTED -> "EscrowDisputed";
            case RELEASED -> "EscrowReleased";
            case REFUNDED -> "EscrowRefunded";
        };
    }

    private static Map<String, Object> payload(
            EscrowRepository.Row escrow, EscrowState from, EscrowState to, String action, UUID journalTransactionId) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("escrowId", escrow.id());
        payload.put("buyerAccountId", escrow.buyerAccountId());
        payload.put("sellerAccountId", escrow.sellerAccountId());
        payload.put("amount", escrow.amount());
        payload.put("action", action);
        payload.put("fromState", from);
        payload.put("toState", to);
        payload.put("journalTransactionId", journalTransactionId);
        return payload;
    }
}
