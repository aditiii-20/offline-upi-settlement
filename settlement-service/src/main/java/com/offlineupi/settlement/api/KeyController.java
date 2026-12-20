package com.offlineupi.settlement.api;

import com.offlineupi.settlement.api.ApiModels.KeysView;
import com.offlineupi.settlement.keys.KeyService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class KeyController {

    private final KeyService keys;

    KeyController(KeyService keys) {
        this.keys = keys;
    }

    /** Phones cache this while online so a merchant can verify a payer's voucher with no internet. */
    @GetMapping("/api/v1/keys")
    KeysView current() {
        return new KeysView(keys.publicKey());
    }
}
