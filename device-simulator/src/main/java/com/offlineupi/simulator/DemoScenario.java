package com.offlineupi.simulator;

import com.fasterxml.jackson.databind.JsonNode;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.model.SignedPayment;
import com.offlineupi.common.protocol.DeviceRequests;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The whole story in one run: vouchers, offline payments, a payment uploaded twice, a double-spend attempt
 * caught and frozen, and a ledger that still reconciles.
 */
final class DemoScenario {

    private final ApiClient api;

    DemoScenario(ApiClient api) {
        this.api = api;
    }

    int run() {
        String run = UUID.randomUUID().toString().substring(0, 4);

        step("1. Online: accounts open, phones register, Alice and Mallory load offline vouchers");
        PublicKey serverKey = api.voucherPublicKey();
        SimPhone alice = new SimPhone("Alice", "alice-" + run + "@upi");
        SimPhone mallory = new SimPhone("Mallory", "mallory-" + run + "@upi");
        SimPhone kirana = new SimPhone("Kirana", "kirana-" + run + "@upi");
        SimPhone chai = new SimPhone("Chai", "chai-" + run + "@upi");
        api.openAccount(alice.vpa(), "Alice", 500_000);
        api.openAccount(mallory.vpa(), "Mallory", 100_000);
        api.openAccount(kirana.vpa(), "Sharma Kirana Store", 0);
        api.openAccount(chai.vpa(), "Chai Stall", 0);
        alice.register(api);
        mallory.register(api);
        alice.loadVoucher(api, 200_000);
        mallory.loadVoucher(api, 50_000);
        System.out.printf("   Alice holds voucher %s for %s offline%n", alice.voucher().voucher().serial(),
                rupees(alice.voucher().voucher().limitPaise()));
        System.out.printf("   Kirana checks Alice's voucher signature with no internet: %s%n",
                DeviceRequests.verifyVoucher(alice.voucher(), serverKey) ? "valid" : "INVALID");

        step("2. Offline: the network is down. Alice pays two shops by QR code");
        SignedPayment toKirana = alice.sign(alice.nextInstruction(kirana.vpa(), 45_000));
        SignedPayment toChai = alice.sign(alice.nextInstruction(chai.vpa(), 3_000));
        kirana.receive(toKirana);
        chai.receive(toChai);
        System.out.println("   Kirana received Rs 450.00, Chai received Rs 30.00 (signed, not yet settled)");

        step("3. Mallory's modified app signs the same Rs 400 twice (same counter, two shops)");
        PaymentInstruction honest = mallory.nextInstruction(kirana.vpa(), 40_000);
        PaymentInstruction cheat = new PaymentInstruction(UUID.randomUUID().toString(), honest.deviceId(),
                honest.payerVpa(), chai.vpa(), honest.amountPaise(), honest.counter(), honest.cumulativeSpentPaise(),
                honest.voucherSerial(), System.currentTimeMillis());
        kirana.receive(mallory.sign(honest));
        chai.receive(mallory.sign(cheat));

        step("4. Back online: both shops sync what they collected. Alice's phone also re-uploads her payment");
        List<String> labels = new ArrayList<>();
        List<JsonNode> results = new ArrayList<>();
        sync(kirana, List.of("Alice -> Kirana  Rs 450", "Mallory -> Kirana Rs 400"), labels, results);
        sync(chai, List.of("Alice -> Chai    Rs  30", "Mallory -> Chai   Rs 400"), labels, results);
        labels.add("Alice -> Kirana  (2nd upload)");
        results.add(api.sync(List.of(toKirana)).get(0));
        for (int i = 0; i < labels.size(); i++) {
            JsonNode r = results.get(i);
            System.out.printf("   %-30s %-9s %s%n", labels.get(i), r.get("outcome").asText(),
                    r.get("reason").isNull() ? "" : r.get("reason").asText());
        }
        for (JsonNode alert : api.fraudAlerts()) {
            if (alert.get("deviceId").asText().equals(mallory.deviceId())) {
                System.out.printf("   FRAUD ALERT %s: %s%n", alert.get("type").asText(), alert.get("details").asText());
            }
        }

        step("5. Balances and ledger check");
        for (SimPhone phone : List.of(alice, mallory, kirana, chai)) {
            JsonNode b = api.balances(phone.vpa());
            System.out.printf("   %-22s main %12s   offline escrow %12s%n", phone.vpa(),
                    rupees(b.get("mainBalancePaise").asLong()), rupees(b.get("offlineEscrowPaise").asLong()));
        }
        JsonNode reconciliation = api.reconciliation();
        boolean balanced = reconciliation.get("mismatches").isEmpty();
        System.out.printf("   Reconciliation: %s (debits = credits = %s, sum of balances = %s)%n",
                balanced ? "BALANCED" : "MISMATCH " + reconciliation.get("mismatches"),
                rupees(reconciliation.get("totalDebitsPaise").asLong()),
                rupees(reconciliation.get("sumOfBalancesPaise").asLong()));

        boolean aliceSettled = outcome(results, 0).equals("SETTLED") && outcome(results, 2).equals("SETTLED");
        long mallorySettled = List.of(outcome(results, 1), outcome(results, 3)).stream()
                .filter("SETTLED"::equals).count();
        boolean duplicateCaught = outcome(results, 4).equals("DUPLICATE");
        boolean ok = aliceSettled && mallorySettled == 1 && duplicateCaught && balanced;
        System.out.println(ok ? "\nDemo passed." : "\nDemo did NOT behave as expected.");
        return ok ? 0 : 1;
    }

    private void sync(SimPhone merchant, List<String> names, List<String> labels, List<JsonNode> results) {
        JsonNode response = api.sync(merchant.received());
        for (int i = 0; i < response.size(); i++) {
            labels.add(names.get(i));
            results.add(response.get(i));
        }
    }

    private static String outcome(List<JsonNode> results, int index) {
        return results.get(index).get("outcome").asText();
    }

    private static void step(String title) {
        System.out.println();
        System.out.println(title);
    }

    static String rupees(long paise) {
        return String.format("Rs %,d.%02d", paise / 100, Math.abs(paise % 100));
    }
}
