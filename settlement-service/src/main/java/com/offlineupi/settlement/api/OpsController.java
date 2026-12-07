package com.offlineupi.settlement.api;

import com.offlineupi.settlement.api.ApiModels.FraudAlertView;
import com.offlineupi.settlement.api.ApiModels.PaymentView;
import com.offlineupi.settlement.api.ApiModels.StatsView;
import com.offlineupi.settlement.domain.FraudAlertRepository;
import com.offlineupi.settlement.domain.OfflinePaymentRepository;
import com.offlineupi.settlement.domain.OutboxEventRepository;
import com.offlineupi.settlement.domain.ProcessedPacketRepository;
import com.offlineupi.settlement.error.ApiException;
import com.offlineupi.settlement.ledger.ReconciliationService;
import com.offlineupi.settlement.voucher.VoucherService;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ops")
class OpsController {

    private final OfflinePaymentRepository payments;
    private final ProcessedPacketRepository packets;
    private final FraudAlertRepository fraudAlerts;
    private final OutboxEventRepository outbox;
    private final ReconciliationService reconciliation;
    private final VoucherService vouchers;

    OpsController(OfflinePaymentRepository payments, ProcessedPacketRepository packets,
                  FraudAlertRepository fraudAlerts, OutboxEventRepository outbox,
                  ReconciliationService reconciliation, VoucherService vouchers) {
        this.payments = payments;
        this.packets = packets;
        this.fraudAlerts = fraudAlerts;
        this.outbox = outbox;
        this.reconciliation = reconciliation;
        this.vouchers = vouchers;
    }

    @GetMapping("/payments/{paymentId}")
    PaymentView payment(@PathVariable String paymentId) {
        return payments.findById(paymentId).map(PaymentView::of)
                .orElseThrow(() -> ApiException.notFound("PAYMENT_NOT_FOUND",
                        "Payment " + paymentId + " has not reached the server yet"));
    }

    @GetMapping("/devices/{deviceId}/payments")
    List<PaymentView> devicePayments(@PathVariable String deviceId) {
        return payments.findByDeviceIdOrderByCounter(deviceId).stream().map(PaymentView::of).toList();
    }

    @GetMapping("/fraud-alerts")
    List<FraudAlertView> fraudAlerts() {
        return fraudAlerts.findTop100ByOrderByIdDesc().stream().map(FraudAlertView::of).toList();
    }

    @GetMapping("/stats")
    StatsView stats() {
        return new StatsView(toMap(payments.countByStatus()), toMap(payments.countByReason()),
                toMap(packets.countByOutcome()), fraudAlerts.count(), outbox.countByPublishedAtIsNull());
    }

    @GetMapping("/ledger/reconciliation")
    ReconciliationService.Report reconcile() {
        return reconciliation.run();
    }

    @PostMapping("/vouchers/close-expired")
    Map<String, Integer> closeExpiredVouchers() {
        return Map.of("closed", vouchers.closeExpiredVouchers());
    }

    private static Map<String, Long> toMap(List<Object[]> rows) {
        Map<String, Long> result = new TreeMap<>();
        for (Object[] row : rows) {
            result.put(String.valueOf(row[0]), ((Number) row[1]).longValue());
        }
        return result;
    }
}
