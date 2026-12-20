package com.offlineupi.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.offlineupi.common.json.Json;
import com.offlineupi.settlement.support.IntegrationTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** A client that retries a deposit (timeout, flaky network, double click) must never be credited twice. */
class IdempotentDepositTest extends IntegrationTestBase {

    @Autowired
    private MockMvc mvc;

    @Test
    void retryWithTheSameKeyReplaysTheFirstResponseAndCreditsOnce() throws Exception {
        String vpa = merchant("asha");
        String key = UUID.randomUUID().toString();

        deposit(vpa, key, 25_000)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andExpect(jsonPath("$.mainBalancePaise").value(25_000));
        deposit(vpa, key, 25_000)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.mainBalancePaise").value(25_000));

        assertThat(balances(vpa).mainBalancePaise()).isEqualTo(25_000);
    }

    @Test
    void reusingAKeyForADifferentRequestIsRejected() throws Exception {
        String vpa = merchant("asha");
        String key = UUID.randomUUID().toString();
        deposit(vpa, key, 25_000).andExpect(status().isOk());

        deposit(vpa, key, 99_000)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(balances(vpa).mainBalancePaise()).isEqualTo(25_000);
    }

    @Test
    void depositWithoutAKeyIsRefused() throws Exception {
        String vpa = merchant("asha");
        mvc.perform(post("/api/v1/ops/accounts/{vpa}/deposits", vpa).with(httpBasic("ops", "ops-password"))
                        .contentType(MediaType.APPLICATION_JSON).content(Json.write(Map.of("amountPaise", 1_000))))
                .andExpect(status().isBadRequest());
        assertThat(balances(vpa).mainBalancePaise()).isZero();
    }

    @Test
    void failedDepositReleasesTheKeySoTheSameRequestCanBeRetried() throws Exception {
        String vpa = uniqueVpa("asha");
        String key = UUID.randomUUID().toString();
        deposit(vpa, key, 1_000).andExpect(status().isNotFound()); // account not opened yet

        accounts.open(vpa, "Asha", 0);
        deposit(vpa, key, 1_000)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "false"));
        assertThat(balances(vpa).mainBalancePaise()).isEqualTo(1_000);
    }

    @Test
    void hundredConcurrentRetriesWithOneKeyCreditExactlyOnce() throws Exception {
        String vpa = merchant("asha");
        String key = UUID.randomUUID().toString();

        List<Integer> statuses = runConcurrently(100, i -> deposit(vpa, key, 10_000));

        assertThat(statuses).containsOnly(200);
        assertThat(balances(vpa).mainBalancePaise()).isEqualTo(10_000);
    }

    @Test
    void hundredConcurrentDepositsWithDifferentKeysAllLand() throws Exception {
        String vpa = merchant("asha");

        List<Integer> statuses = runConcurrently(100, i -> deposit(vpa, UUID.randomUUID().toString(), 1_000));

        assertThat(statuses).containsOnly(200);
        assertThat(balances(vpa).mainBalancePaise()).isEqualTo(100_000); // no lost updates
    }

    private ResultActions deposit(String vpa, String key, long amountPaise) {
        try {
            return mvc.perform(post("/api/v1/ops/accounts/{vpa}/deposits", vpa)
                    .with(httpBasic("ops", "ops-password"))
                    .header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(Json.write(Map.of("amountPaise", amountPaise))));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Integer> runConcurrently(int tasks, IntFunction<ResultActions> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < tasks; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.apply(index).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(60, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }
}
