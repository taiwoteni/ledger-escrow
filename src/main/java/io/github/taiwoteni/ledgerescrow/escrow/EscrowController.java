package io.github.taiwoteni.ledgerescrow.escrow;

import io.github.taiwoteni.ledgerescrow.api.ApiException;
import io.github.taiwoteni.ledgerescrow.idempotency.Idempotency;
import io.github.taiwoteni.ledgerescrow.idempotency.Idempotency.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/escrows")
class EscrowController {

    private final EscrowService escrows;
    private final Idempotency idempotency;

    EscrowController(EscrowService escrows, Idempotency idempotency) {
        this.escrows = escrows;
        this.idempotency = idempotency;
    }

    record CreateEscrowRequest(
            @NotNull UUID buyerAccountId,
            @NotNull UUID sellerAccountId,
            @Positive long amount) {}

    @Operation(summary = "Open an escrow between a buyer and a seller")
    @PostMapping
    ResponseEntity<String> create(
            @RequestHeader(Idempotency.HEADER) String key, @Valid @RequestBody CreateEscrowRequest request) {
        return idempotency.execute(
                key,
                "POST /api/escrows",
                request,
                () -> new Result(
                        HttpStatus.CREATED,
                        escrows.create(request.buyerAccountId(), request.sellerAccountId(), request.amount())));
    }

    @Operation(summary = "Get an escrow, the actions it accepts next, and its history")
    @GetMapping("/{id}")
    Escrow get(@PathVariable UUID id) {
        return escrows.get(id);
    }

    @Operation(summary = "Move an escrow to its next state: fund, ship, deliver, dispute, release or refund")
    @PostMapping("/{id}/{action}")
    ResponseEntity<String> act(
            @RequestHeader(Idempotency.HEADER) String key,
            @PathVariable UUID id,
            @Parameter(description = "fund, ship, deliver, dispute, release or refund") @PathVariable String action) {
        EscrowAction parsed = EscrowAction.fromPath(action);
        if (parsed == null) {
            throw ApiException.notFound("Escrow action", action);
        }
        return idempotency.execute(
                key,
                "POST /api/escrows/" + id + "/" + parsed.pathName(),
                Map.of(),
                () -> new Result(HttpStatus.OK, escrows.apply(id, parsed)));
    }
}
