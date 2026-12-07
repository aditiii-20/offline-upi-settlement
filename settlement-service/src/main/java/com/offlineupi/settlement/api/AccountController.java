package com.offlineupi.settlement.api;

import com.offlineupi.settlement.account.AccountService;
import com.offlineupi.settlement.account.AccountService.Balances;
import com.offlineupi.settlement.api.ApiModels.DepositRequest;
import com.offlineupi.settlement.api.ApiModels.OpenAccountRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ops/accounts")
class AccountController {

    private final AccountService accounts;

    AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Balances open(@Valid @RequestBody OpenAccountRequest request) {
        return accounts.open(request.vpa(), request.holderName(), request.initialDepositPaise());
    }

    @PostMapping("/{vpa}/deposits")
    Balances deposit(@PathVariable String vpa, @Valid @RequestBody DepositRequest request) {
        return accounts.deposit(vpa, request.amountPaise());
    }

    @GetMapping("/{vpa}")
    Balances get(@PathVariable String vpa) {
        return accounts.balances(vpa);
    }
}
