package io.github.taiwoteni.ledgerescrow.ledger;

import io.github.taiwoteni.ledgerescrow.api.ApiException;
import io.github.taiwoteni.ledgerescrow.idempotency.Idempotency;
import io.github.taiwoteni.ledgerescrow.idempotency.Idempotency.Result;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@Validated
class LedgerController {

    private final LedgerService ledger;
    private final AccountRepository accounts;
    private final Idempotency idempotency;

    LedgerController(LedgerService ledger, AccountRepository accounts, Idempotency idempotency) {
        this.ledger = ledger;
        this.accounts = accounts;
        this.idempotency = idempotency;
    }

    record CreateAccountRequest(@NotBlank @Size(max = 200) String name) {}

    record DepositRequest(@NotNull UUID accountId, @Positive long amount) {}

    record TransferRequest(
            @NotNull UUID fromAccountId,
            @NotNull UUID toAccountId,
            @Positive long amount) {}

    @Operation(summary = "Open a user account with a zero balance")
    @PostMapping("/accounts")
    ResponseEntity<String> createAccount(
            @RequestHeader(Idempotency.HEADER) String key, @Valid @RequestBody CreateAccountRequest request) {
        return idempotency.execute(
                key,
                "POST /api/accounts",
                request,
                () -> new Result(
                        HttpStatus.CREATED, accounts.create(request.name().strip(), AccountKind.USER)));
    }

    @Operation(summary = "Get an account and its balance")
    @GetMapping("/accounts/{id}")
    Account account(@PathVariable UUID id) {
        return accounts.find(id).orElseThrow(() -> ApiException.notFound("Account", id));
    }

    @Operation(summary = "List an account's journal entries, newest first")
    @GetMapping("/accounts/{id}/entries")
    List<Entry> entries(@PathVariable UUID id, @RequestParam(defaultValue = "50") @Min(1) @Max(500) int limit) {
        account(id);
        return accounts.entries(id, limit);
    }

    @Operation(summary = "Deposit money into a user account from the external funding source")
    @PostMapping("/deposits")
    ResponseEntity<String> deposit(
            @RequestHeader(Idempotency.HEADER) String key, @Valid @RequestBody DepositRequest request) {
        return idempotency.execute(
                key,
                "POST /api/deposits",
                request,
                () -> new Result(HttpStatus.CREATED, ledger.deposit(request.accountId(), request.amount())));
    }

    @Operation(summary = "Move money between two user accounts")
    @PostMapping("/transfers")
    ResponseEntity<String> transfer(
            @RequestHeader(Idempotency.HEADER) String key, @Valid @RequestBody TransferRequest request) {
        return idempotency.execute(
                key,
                "POST /api/transfers",
                request,
                () -> new Result(
                        HttpStatus.CREATED,
                        ledger.transfer(request.fromAccountId(), request.toAccountId(), request.amount())));
    }
}
