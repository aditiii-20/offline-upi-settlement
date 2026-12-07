package com.offlineupi.settlement.api;

import com.offlineupi.settlement.api.ApiModels.KeysView;
import com.offlineupi.settlement.domain.KeyPurpose;
import com.offlineupi.settlement.domain.ServerKey;
import com.offlineupi.settlement.error.ApiException;
import com.offlineupi.settlement.keys.KeyService;
import java.util.Locale;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class KeyController {

    private final KeyService keys;

    KeyController(KeyService keys) {
        this.keys = keys;
    }

    /** Phones cache these while online: the packet key to encrypt to, the voucher key to verify vouchers offline. */
    @GetMapping("/api/v1/keys")
    KeysView current() {
        ServerKey packetKey = keys.active(KeyPurpose.PACKET_ENCRYPTION);
        ServerKey voucherKey = keys.active(KeyPurpose.VOUCHER_SIGNING);
        return new KeysView(packetKey.getKeyId(), packetKey.getPublicKey(), voucherKey.getKeyId(),
                voucherKey.getPublicKey());
    }

    @PostMapping("/api/v1/ops/keys/{purpose}/rotate")
    Map<String, String> rotate(@PathVariable String purpose) {
        KeyPurpose keyPurpose;
        try {
            keyPurpose = KeyPurpose.valueOf(purpose.toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("UNKNOWN_KEY_PURPOSE",
                    "Use packet-encryption or voucher-signing");
        }
        ServerKey fresh = keys.rotate(keyPurpose);
        return Map.of("keyId", fresh.getKeyId(), "purpose", fresh.getPurpose().name());
    }
}
