package com.offlineupi.simulator;

import com.fasterxml.jackson.databind.JsonNode;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.protocol.DeviceRequests;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The end-to-end story in one run: vouchers, offline payments, mesh gossip, duplicate uploads from two bridges,
 * a double-spend attempt caught and frozen, and a ledger that still reconciles.
 */
final class DemoScenario {

    private final ApiClient api;
    private final Simulator.Options options;

    DemoScenario(ApiClient api, Simulator.Options options) {
        this.api = api;
        this.options = options;
    }

    int run() throws InterruptedException {
        String run = UUID.randomUUID().toString().substring(0, 4);

        step("1. Online: accounts open, phones register, Alice and Mallory load offline vouchers");
        ApiClient.ServerKeys server = api.keys();
        String kirana = "kirana-" + run + "@upi";
        String chai = "chai-" + run + "@upi";
        SimPhone alice = new SimPhone("Alice", "alice-" + run + "@upi", false);
        SimPhone mallory = new SimPhone("Mallory", "mallory-" + run + "@upi", false);
        api.openAccount(kirana, "Sharma Kirana Store", 0);
        api.openAccount(chai, "Chai Stall", 0);
        api.openAccount(alice.vpa(), "Alice", 500_000);
        api.openAccount(mallory.vpa(), "Mallory", 100_000);
        alice.register(api);
        mallory.register(api);
        alice.loadVoucher(api, 200_000);
        mallory.loadVoucher(api, 50_000);
        System.out.printf("   Alice holds voucher %s for %s offline%n", alice.voucher().voucher().serial(),
                rupees(alice.voucher().voucher().limitPaise()));
        System.out.printf("   Merchant checks the voucher signature offline: %s%n",
                DeviceRequests.verifyVoucher(alice.voucher(), server.voucherKey()) ? "valid" : "INVALID");

        step("2. Offline: the network is down. Alice pays two shops");
        Map<String, PaymentInstruction> payments = new LinkedHashMap<>();
        payments.put("Alice -> Kirana  Rs 450.00", alice.nextInstruction(kirana, 45_000));
        payments.put("Alice -> Chai    Rs  30.00", alice.nextInstruction(chai, 3_000));
        payments.values().forEach(i -> alice.send(i, server));

        step("3. Mallory's modified app signs the same Rs 400 twice (same counter, two shops)");
        PaymentInstruction honest = mallory.nextInstruction(kirana, 40_000);
        PaymentInstruction cheat = new PaymentInstruction(UUID.randomUUID().toString(), honest.deviceId(),
                honest.payerVpa(), chai, honest.amountPaise(), honest.counter(), honest.cumulativeSpentPaise(),
                honest.voucherSerial(), System.currentTimeMillis());
        payments.put("Mallory -> Kirana Rs 400.00", honest);
        payments.put("Mallory -> Chai   Rs 400.00", cheat);
        mallory.send(honest, server);
        mallory.send(cheat, server);

        step("4. Packets hop phone to phone until they reach phones with internet");
        List<SimPhone> relays = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            relays.add(new SimPhone("Relay-" + i, "relay-" + i, false));
        }
        SimPhone bridgeAlpha = new SimPhone("Bridge-alpha", "bridge-alpha", true);
        SimPhone bridgeBeta = new SimPhone("Bridge-beta", "bridge-beta", true);
        Mesh mesh = new Mesh();
        mesh.link(alice, relays.get(0));
        mesh.link(relays.get(0), relays.get(1));
        mesh.link(relays.get(1), relays.get(2));
        mesh.link(relays.get(2), bridgeAlpha);
        mesh.link(relays.get(0), relays.get(3));
        mesh.link(mallory, relays.get(3));
        mesh.link(relays.get(3), relays.get(4));
        mesh.link(relays.get(4), bridgeBeta);
        mesh.link(relays.get(1), relays.get(4));
        int rounds = mesh.gossipUntilQuiet(10);
        System.out.printf("   Gossip settled after %d rounds. Relays could forward but not read or alter them.%n", rounds);
        for (SimPhone bridge : List.of(bridgeAlpha, bridgeBeta)) {
            System.out.printf("   %s carries %d packets, hop counts %s%n", bridge.name(), bridge.carried().size(),
                    bridge.carried().stream().map(ApiClient.CarriedPacket::hops).toList());
        }

        step("5. Both bridges reach the internet and upload everything they carry");
        upload(bridgeAlpha, "bridge-alpha", options.get("bridge-alpha-secret", "alpha-dev-secret-change-me"));
        upload(bridgeBeta, "bridge-beta", options.get("bridge-beta-secret", "beta-dev-secret-change-me"));

        step("6. Settlement results");
        Map<String, JsonNode> results = new LinkedHashMap<>();
        long deadline = System.currentTimeMillis() + 30_000;
        while (results.size() < payments.size() && System.currentTimeMillis() < deadline) {
            for (Map.Entry<String, PaymentInstruction> payment : payments.entrySet()) {
                if (!results.containsKey(payment.getKey())) {
                    JsonNode found = api.paymentOrNull(payment.getValue().paymentId());
                    if (found != null) {
                        results.put(payment.getKey(), found);
                    }
                }
            }
            Thread.sleep(300);
        }
        for (Map.Entry<String, PaymentInstruction> payment : payments.entrySet()) {
            JsonNode result = results.get(payment.getKey());
            System.out.printf("   %-28s %-9s %-13s via %s, %s hops%n", payment.getKey(),
                    result == null ? "PENDING" : result.get("status").asText(),
                    result == null || result.get("reason").isNull() ? "" : result.get("reason").asText(),
                    result == null ? "-" : result.get("bridgeId").asText(),
                    result == null ? "-" : result.get("hopCount").asText());
        }
        for (JsonNode alert : api.fraudAlerts()) {
            if (alert.get("deviceId").asText().equals(honest.deviceId())) {
                System.out.printf("   FRAUD ALERT %s: %s%n", alert.get("type").asText(), alert.get("details").asText());
            }
        }

        step("7. Balances and ledger check");
        for (String vpa : List.of(alice.vpa(), mallory.vpa(), kirana, chai)) {
            JsonNode b = api.balances(vpa);
            System.out.printf("   %-22s main %12s   offline escrow %12s%n", vpa,
                    rupees(b.get("mainBalancePaise").asLong()), rupees(b.get("offlineEscrowPaise").asLong()));
        }
        JsonNode reconciliation = api.reconciliation();
        boolean balanced = reconciliation.get("mismatches").isEmpty();
        System.out.printf("   Reconciliation: %s (debits = credits = %s, sum of balances = %s)%n",
                balanced ? "BALANCED" : "MISMATCH " + reconciliation.get("mismatches"),
                rupees(reconciliation.get("totalDebitsPaise").asLong()),
                rupees(reconciliation.get("sumOfBalancesPaise").asLong()));

        long settledMallory = results.entrySet().stream()
                .filter(e -> e.getKey().startsWith("Mallory"))
                .filter(e -> e.getValue().get("status").asText().equals("SETTLED")).count();
        boolean aliceSettled = results.entrySet().stream()
                .filter(e -> e.getKey().startsWith("Alice"))
                .allMatch(e -> e.getValue().get("status").asText().equals("SETTLED"));
        boolean ok = results.size() == payments.size() && aliceSettled && settledMallory == 1 && balanced;
        System.out.println(ok ? "\nDemo passed." : "\nDemo did NOT behave as expected.");
        return ok ? 0 : 1;
    }

    private void upload(SimPhone bridge, String bridgeId, String secret) {
        ApiClient.Response response = api.upload(bridgeId, secret, bridge.carried());
        System.out.printf("   %s upload -> HTTP %d %s%n", bridge.name(), response.status(), response.body());
    }

    private static void step(String title) {
        System.out.println();
        System.out.println(title);
    }

    static String rupees(long paise) {
        return String.format("Rs %,d.%02d", paise / 100, Math.abs(paise % 100));
    }
}
