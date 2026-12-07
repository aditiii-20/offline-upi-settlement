package com.offlineupi.simulator;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.IntStream;

/**
 * Reconnection surge: many phones have been offline, the network comes back and every bridge uploads at once.
 * Measures gateway ingest throughput and latency, back-pressure (429/503), and how long settlement takes to
 * drain the queue. Every packet is uploaded {@code --copies} times, as several bridges would carry it.
 */
final class SurgeScenario {

    private static final long AMOUNT_PAISE = 100;
    private static final long MAX_VOUCHER_PAISE = 200_000;

    private final ApiClient api;
    private final Simulator.Options options;

    SurgeScenario(ApiClient api, Simulator.Options options) {
        this.api = api;
        this.options = options;
    }

    int run() throws Exception {
        int payerCount = options.getInt("payers", 100);
        int requestedPackets = options.getInt("packets", 50_000);
        int copies = options.getInt("copies", 2);
        int concurrency = options.getInt("concurrency", 32);
        int batchSize = options.getInt("batch", 200);
        String bridgeId = options.get("bridge-id", "bridge-loadtest");
        String bridgeSecret = options.get("bridge-secret", "loadtest-dev-secret-change-me");
        int perPayer = (requestedPackets + payerCount - 1) / payerCount;
        long voucherPaise = perPayer * AMOUNT_PAISE;
        if (voucherPaise > MAX_VOUCHER_PAISE) {
            System.err.printf("%d packets per payer needs a Rs %d voucher; use more --payers%n", perPayer,
                    voucherPaise / 100);
            return 2;
        }
        int uniquePackets = perPayer * payerCount;
        String run = UUID.randomUUID().toString().substring(0, 4);

        System.out.printf("Setting up %d payers with Rs %d vouchers...%n", payerCount, voucherPaise / 100);
        ApiClient.ServerKeys server = api.keys();
        List<String> merchants = IntStream.range(0, 10).mapToObj(i -> "shop" + i + "-" + run + "@upi").toList();
        merchants.forEach(m -> api.openAccount(m, "Shop", 0));
        List<SimPhone> payers = IntStream.range(0, payerCount)
                .mapToObj(i -> new SimPhone("payer" + i, "payer" + i + "-" + run + "@upi", false)).toList();
        try (ExecutorService setup = Executors.newFixedThreadPool(16)) {
            for (SimPhone payer : payers) {
                setup.submit(() -> {
                    api.openAccount(payer.vpa(), payer.name(), voucherPaise);
                    payer.register(api);
                    payer.loadVoucher(api, voucherPaise);
                    return null;
                });
            }
        }

        System.out.printf("Signing and sealing %,d offline payments...%n", uniquePackets);
        long signStart = System.nanoTime();
        List<ApiClient.CarriedPacket> unique = payers.parallelStream()
                .flatMap(payer -> IntStream.range(0, perPayer).mapToObj(i -> new ApiClient.CarriedPacket(
                        payer.pay(merchants.get(i % merchants.size()), AMOUNT_PAISE, server), 1 + i % 4)))
                .toList();
        System.out.printf("   %.1f s on this machine's CPUs (phones would do this one at a time)%n",
                (System.nanoTime() - signStart) / 1e9);

        List<ApiClient.CarriedPacket> uploads = new ArrayList<>(unique.size() * copies);
        for (int c = 0; c < copies; c++) {
            uploads.addAll(unique);
        }
        Collections.shuffle(uploads, ThreadLocalRandom.current());
        ConcurrentLinkedQueue<List<ApiClient.CarriedPacket>> batches = new ConcurrentLinkedQueue<>();
        for (int i = 0; i < uploads.size(); i += batchSize) {
            batches.add(uploads.subList(i, Math.min(i + batchSize, uploads.size())));
        }

        long baseline = settledOrRejected(api.stats());
        LongAdder accepted = new LongAdder();
        LongAdder duplicates = new LongAdder();
        LongAdder tooMany = new LongAdder();
        LongAdder unavailable = new LongAdder();
        ConcurrentLinkedQueue<Long> latencies = new ConcurrentLinkedQueue<>();

        System.out.printf("Uploading %,d packet copies in %,d batches with %d concurrent bridges...%n",
                uploads.size(), batches.size(), concurrency);
        long start = System.nanoTime();
        try (ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int w = 0; w < concurrency; w++) {
                workers.submit(() -> {
                    List<ApiClient.CarriedPacket> batch;
                    while ((batch = batches.poll()) != null) {
                        for (int attempt = 0; attempt < 200; attempt++) {
                            long t = System.nanoTime();
                            ApiClient.Response response = api.upload(bridgeId, bridgeSecret, batch);
                            latencies.add((System.nanoTime() - t) / 1_000);
                            if (response.status() == 202) {
                                JsonNode body = response.json();
                                accepted.add(body.get("accepted").asLong());
                                duplicates.add(body.get("duplicates").asLong());
                                break;
                            }
                            if (response.status() == 429) {
                                tooMany.increment();
                            } else if (response.status() == 503) {
                                unavailable.increment();
                            } else {
                                throw new IllegalStateException("Upload failed: " + response.status() + " "
                                        + response.body());
                            }
                            Thread.sleep(retryDelayMs(response.retryAfter()));
                        }
                    }
                    return null;
                });
            }
        }
        long ingestNanos = System.nanoTime() - start;

        System.out.println("Waiting for settlement to drain the queue...");
        long settled = 0;
        long drainDeadline = System.nanoTime() + 10L * 60 * 1_000_000_000;
        JsonNode stats = api.stats();
        while (System.nanoTime() < drainDeadline) {
            stats = api.stats();
            settled = settledOrRejected(stats) - baseline;
            if (settled >= uniquePackets) {
                break;
            }
            Thread.sleep(500);
        }
        long drainNanos = System.nanoTime() - start;
        JsonNode reconciliation = api.reconciliation();
        boolean balanced = reconciliation.get("mismatches").isEmpty();

        List<Long> sorted = new ArrayList<>(latencies);
        Collections.sort(sorted);
        double ingestSeconds = ingestNanos / 1e9;
        double drainSeconds = drainNanos / 1e9;
        System.out.println();
        System.out.println("| Metric | Value |");
        System.out.println("|---|---|");
        System.out.printf("| Unique offline payments | %,d |%n", uniquePackets);
        System.out.printf("| Packet copies uploaded (x%d bridges) | %,d |%n", copies, uploads.size());
        System.out.printf("| Upload requests (batch %d, %d concurrent) | %,d |%n", batchSize, concurrency, sorted.size());
        System.out.printf("| Gateway ingest time | %.1f s |%n", ingestSeconds);
        System.out.printf("| Gateway ingest throughput | %,.0f packet copies/s |%n", uploads.size() / ingestSeconds);
        System.out.printf("| Upload latency p50 / p95 / p99 | %.0f / %.0f / %.0f ms |%n", percentile(sorted, 0.50),
                percentile(sorted, 0.95), percentile(sorted, 0.99));
        System.out.printf("| Queued to Kafka / dropped as duplicate | %,d / %,d |%n", accepted.sum(), duplicates.sum());
        System.out.printf("| Back-pressure responses 429 / 503 | %,d / %,d |%n", tooMany.sum(), unavailable.sum());
        System.out.printf("| Settled + rejected | %,d of %,d |%n", settled, uniquePackets);
        System.out.printf("| Time until every payment was settled | %.1f s |%n", drainSeconds);
        System.out.printf("| End-to-end settlement throughput | %,.0f payments/s |%n", settled / drainSeconds);
        System.out.printf("| Payments by status | %s |%n", stats.get("paymentsByStatus"));
        System.out.printf("| Ledger reconciliation | %s |%n", balanced ? "balanced" : reconciliation.get("mismatches"));
        return settled >= uniquePackets && balanced ? 0 : 1;
    }

    private static long settledOrRejected(JsonNode stats) {
        long total = 0;
        for (JsonNode count : stats.get("paymentsByStatus")) {
            total += count.asLong();
        }
        return total;
    }

    private static long retryDelayMs(String retryAfter) {
        long base = retryAfter == null ? 500 : Long.parseLong(retryAfter) * 1_000;
        return base / 2 + ThreadLocalRandom.current().nextLong(base / 2 + 1);
    }

    private static double percentile(List<Long> sortedMicros, double q) {
        if (sortedMicros.isEmpty()) {
            return 0;
        }
        int index = (int) Math.min(sortedMicros.size() - 1, Math.ceil(q * sortedMicros.size()) - 1);
        return sortedMicros.get(Math.max(0, index)) / 1_000.0;
    }
}
