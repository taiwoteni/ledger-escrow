package io.github.taiwoteni.ledgerescrow.reconciliation;

import io.github.taiwoteni.ledgerescrow.api.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reconciliations")
class ReconciliationController {

    private final ReconciliationService reconciliation;

    ReconciliationController(ReconciliationService reconciliation) {
        this.reconciliation = reconciliation;
    }

    /** Runs a reconciliation now. Read-only against the ledger, so it needs no idempotency key. */
    @Operation(summary = "Run a reconciliation now and return its report")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ReconciliationReport run() {
        return reconciliation.run();
    }

    @Operation(summary = "Get the most recent reconciliation report")
    @GetMapping("/latest")
    ReconciliationReport latest() {
        return reconciliation.latest().orElseThrow(() -> ApiException.notFound("Reconciliation run", "latest"));
    }
}
