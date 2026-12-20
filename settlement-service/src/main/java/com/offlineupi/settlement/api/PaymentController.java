package com.offlineupi.settlement.api;

import com.offlineupi.settlement.api.ApiModels.SyncRequest;
import com.offlineupi.settlement.api.ApiModels.SyncResultView;
import com.offlineupi.settlement.settlement.SettlementService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PaymentController {

    private final SettlementService settlement;

    PaymentController(SettlementService settlement) {
        this.settlement = settlement;
    }

    /**
     * A phone that collected payments offline uploads them here once it is back online. No login is needed:
     * each payment carries the payer device's signature, which the server checks. Each payment is settled in
     * its own transaction, so one bad payment does not stop the others.
     */
    @PostMapping("/api/v1/payments/sync")
    List<SyncResultView> sync(@Valid @RequestBody SyncRequest request) {
        return request.payments().stream().map(settlement::settle).map(SyncResultView::of).toList();
    }
}
