package com.offlineupi.settlement.api;

import com.offlineupi.settlement.account.AccountService;
import com.offlineupi.settlement.account.AccountService.Balances;
import com.offlineupi.settlement.api.ApiModels.DepositRequest;
import com.offlineupi.settlement.api.ApiModels.OpenAccountRequest;
import com.offlineupi.settlement.idempotency.IdempotencyService;
import com.offlineupi.settlement.idempotency.IdempotencyService.Outcome;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ops/accounts")
class AccountController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String REPLAYED = "Idempotent-Replayed";

    private final AccountService accounts;
    private final IdempotencyService idempotency;

    AccountController(AccountService accounts, IdempotencyService idempotency) {
        this.accounts = accounts;
        this.idempotency = idempotency;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Balances open(@Valid @RequestBody OpenAccountRequest request) {
        return accounts.open(request.vpa(), request.holderName(), request.initialDepositPaise());
    }

    /**
     * Moves money, so the client must send an Idempotency-Key. Retrying with the same key returns the first
     * response (marked {@code Idempotent-Replayed: true}) and credits nothing; reusing it for a different
     * request is rejected with 422.
     */
    @PostMapping("/{vpa}/deposits")
    ResponseEntity<Balances> deposit(@PathVariable String vpa, @RequestHeader(IDEMPOTENCY_KEY) String key,
                                     @Valid @RequestBody DepositRequest request) {
        Outcome<Balances> outcome = idempotency.execute(key, "DEPOSIT", vpa + ":" + request.amountPaise(),
                Balances.class, () -> accounts.deposit(vpa, request.amountPaise(), "deposit:" + key));
        return ResponseEntity.ok()
                .header(REPLAYED, String.valueOf(outcome.replayed()))
                .body(outcome.response());
    }

    @GetMapping("/{vpa}")
    Balances get(@PathVariable String vpa) {
        return accounts.balances(vpa);
    }
}
