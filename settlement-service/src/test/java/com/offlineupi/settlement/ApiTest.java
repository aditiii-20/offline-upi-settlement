package com.offlineupi.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.offlineupi.common.crypto.Keys;
import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.SignedPayment;
import com.offlineupi.common.model.SignedVoucher;
import com.offlineupi.common.protocol.DeviceRequests;
import com.offlineupi.settlement.support.IntegrationTestBase;
import com.offlineupi.settlement.support.TestPhone;
import java.security.KeyPair;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class ApiTest extends IntegrationTestBase {

    @Autowired
    private MockMvc mvc;

    @Test
    void opsEndpointsRequireOpsCredentials() throws Exception {
        mvc.perform(get("/api/v1/ops/stats")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/ops/stats").with(httpBasic("ops", "wrong"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/ops/stats").with(ops())).andExpect(status().isOk());
        mvc.perform(get("/api/v1/keys")).andExpect(status().isOk());
    }

    @Test
    void phoneLoadsAVoucherThatAMerchantCanVerifyOffline() throws Exception {
        String vpa = uniqueVpa("asha");
        mvc.perform(json(post("/api/v1/ops/accounts"),
                        Map.of("vpa", vpa, "holderName", "Asha", "initialDepositPaise", 300_000)).with(ops()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mainBalancePaise").value(300_000));

        KeyPair deviceKeys = Keys.generateEd25519();
        JsonNode device = body(mvc.perform(json(post("/api/v1/ops/devices"),
                        Map.of("vpa", vpa, "publicKey", Keys.encode(deviceKeys.getPublic()))).with(ops()))
                .andExpect(status().isCreated()));
        String deviceId = device.get("deviceId").asText();

        clock.advance(Duration.ofMillis(1));
        long timestamp = clock.millis();
        Map<String, Object> load = Map.of("amountPaise", 100_000, "requestTimestampMs", timestamp,
                "signature", DeviceRequests.signLoadVoucher(deviceKeys.getPrivate(), deviceId, 100_000, timestamp));
        String voucherJson = mvc.perform(json(post("/api/v1/devices/{id}/vouchers", deviceId), load))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        SignedVoucher voucher = Json.read(voucherJson, SignedVoucher.class);

        JsonNode keysView = body(mvc.perform(get("/api/v1/keys")).andExpect(status().isOk()));
        assertThat(DeviceRequests.verifyVoucher(voucher,
                Keys.publicKey(Keys.ED25519, keysView.get("voucherPublicKey").asText()))).isTrue();
        assertThat(voucher.voucher().limitPaise()).isEqualTo(100_000);
        assertThat(balances(vpa).offlineEscrowPaise()).isEqualTo(100_000);

        // The same signed request cannot be replayed to lock more money.
        mvc.perform(json(post("/api/v1/devices/{id}/vouchers", deviceId), load))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("REPLAYED_REQUEST"));

        clock.advance(Duration.ofMillis(1));
        long later = clock.millis();
        String wrongKeySignature = DeviceRequests.signLoadVoucher(Keys.generateEd25519().getPrivate(), deviceId,
                100_000, later);
        mvc.perform(json(post("/api/v1/devices/{id}/vouchers", deviceId),
                        Map.of("amountPaise", 100_000, "requestTimestampMs", later, "signature", wrongKeySignature)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("BAD_DEVICE_SIGNATURE"));

        mvc.perform(json(post("/api/v1/devices/{id}/vouchers", deviceId),
                        Map.of("amountPaise", 900_000, "requestTimestampMs", later, "signature",
                                DeviceRequests.signLoadVoucher(deviceKeys.getPrivate(), deviceId, 900_000, later))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
    }

    @Test
    void invalidRequestsReturnProblemDetails() throws Exception {
        mvc.perform(json(post("/api/v1/ops/accounts"),
                        Map.of("vpa", "NOT A VPA", "holderName", "x", "initialDepositPaise", 0)).with(ops()))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/ops/payments/{id}", "missing").with(ops()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PAYMENT_NOT_FOUND"));
    }

    @Test
    void reconciliationEndpointReportsABalancedLedger() throws Exception {
        mvc.perform(get("/api/v1/ops/ledger/reconciliation").with(ops()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mismatches").isEmpty())
                .andExpect(jsonPath("$.sumOfBalancesPaise").value(0));
    }

    @Test
    void merchantPhoneSyncsOfflinePaymentsWhenBackOnline() throws Exception {
        TestPhone alice = phone("alice", 100_000, 50_000);
        String shop = merchant("shop");
        SignedPayment chai = alice.pay(shop, 2_000);
        SignedPayment snacks = alice.pay(shop, 3_000);

        // chai is uploaded twice: by the merchant and again by Alice later. It must count once.
        mvc.perform(json(post("/api/v1/payments/sync"), Map.of("payments", List.of(chai, snacks, chai))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].outcome").value("SETTLED"))
                .andExpect(jsonPath("$[1].outcome").value("SETTLED"))
                .andExpect(jsonPath("$[2].outcome").value("DUPLICATE"));

        assertThat(balances(shop).mainBalancePaise()).isEqualTo(5_000);
        assertThat(balances(alice.vpa()).offlineEscrowPaise()).isEqualTo(45_000);
        mvc.perform(json(post("/api/v1/payments/sync"), Map.of("payments", List.of())))
                .andExpect(status().isBadRequest());
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor ops() {
        return httpBasic("ops", "ops-password");
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(Json.write(body));
    }

    private static JsonNode body(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        return Json.MAPPER.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
