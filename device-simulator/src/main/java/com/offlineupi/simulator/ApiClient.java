package com.offlineupi.simulator;

import com.fasterxml.jackson.databind.JsonNode;
import com.offlineupi.common.crypto.Keys;
import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.MeshPacket;
import com.offlineupi.common.model.SignedVoucher;
import com.offlineupi.common.protocol.BridgeAuth;
import com.offlineupi.common.protocol.DeviceRequests;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/** HTTP calls a phone (and the bank's ops console) makes. */
final class ApiClient {

    record Response(int status, String body, String retryAfter) {
        JsonNode json() {
            return Json.read(body, JsonNode.class);
        }
    }

    record ServerKeys(String packetKeyId, PublicKey packetKey, String voucherKeyId, PublicKey voucherKey) {
    }

    /** A packet held by a bridge, with the number of hops it took to get there. */
    record CarriedPacket(MeshPacket packet, int hops) {
    }

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .executor(Executors.newVirtualThreadPerTaskExecutor())
            .build();
    private final String settlementUrl;
    private final String gatewayUrl;
    private final String opsAuthorization;
    private final AtomicLong lastRequestTimestamp = new AtomicLong();

    ApiClient(String settlementUrl, String gatewayUrl, String opsUser, String opsPassword) {
        this.settlementUrl = settlementUrl;
        this.gatewayUrl = gatewayUrl;
        this.opsAuthorization = "Basic " + Base64.getEncoder()
                .encodeToString((opsUser + ":" + opsPassword).getBytes(StandardCharsets.UTF_8));
    }

    ServerKeys keys() {
        JsonNode keys = ok(get(settlementUrl + "/api/v1/keys", false), "fetch server keys").json();
        return new ServerKeys(keys.get("packetKeyId").asText(),
                Keys.publicKey(Keys.RSA, keys.get("packetPublicKey").asText()),
                keys.get("voucherKeyId").asText(),
                Keys.publicKey(Keys.ED25519, keys.get("voucherPublicKey").asText()));
    }

    void openAccount(String vpa, String holderName, long depositPaise) {
        ok(post(settlementUrl + "/api/v1/ops/accounts",
                Map.of("vpa", vpa, "holderName", holderName, "initialDepositPaise", depositPaise), true),
                "open account " + vpa);
    }

    String registerDevice(String vpa, PublicKey deviceKey) {
        return ok(post(settlementUrl + "/api/v1/ops/devices",
                Map.of("vpa", vpa, "publicKey", Keys.encode(deviceKey)), true), "register device for " + vpa)
                .json().get("deviceId").asText();
    }

    SignedVoucher loadVoucher(String deviceId, PrivateKey deviceKey, long amountPaise) {
        long timestamp = lastRequestTimestamp.updateAndGet(last -> Math.max(last + 1, System.currentTimeMillis()));
        String signature = DeviceRequests.signLoadVoucher(deviceKey, deviceId, amountPaise, timestamp);
        Response response = post(settlementUrl + "/api/v1/devices/" + deviceId + "/vouchers",
                Map.of("amountPaise", amountPaise, "requestTimestampMs", timestamp, "signature", signature), false);
        return Json.read(ok(response, "load voucher").body(), SignedVoucher.class);
    }

    Response upload(String bridgeId, String bridgeSecret, List<CarriedPacket> packets) {
        List<Map<String, Object>> body = new ArrayList<>(packets.size());
        for (CarriedPacket carried : packets) {
            MeshPacket p = carried.packet();
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("packetId", p.packetId());
            json.put("keyId", p.keyId());
            json.put("ttl", p.ttl());
            json.put("createdAtEpochMs", p.createdAtEpochMs());
            json.put("ciphertext", p.ciphertext());
            json.put("hopCount", carried.hops());
            body.add(json);
        }
        byte[] bytes = Json.canonicalBytes(Map.of("packets", body));
        long timestamp = System.currentTimeMillis();
        HttpRequest request = HttpRequest.newBuilder(URI.create(gatewayUrl + "/api/v1/bridge/packets"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header(BridgeAuth.HEADER_BRIDGE_ID, bridgeId)
                .header(BridgeAuth.HEADER_TIMESTAMP, Long.toString(timestamp))
                .header(BridgeAuth.HEADER_SIGNATURE, BridgeAuth.sign(bridgeSecret, timestamp, bytes))
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
                .build();
        return send(request);
    }

    JsonNode paymentOrNull(String paymentId) {
        Response response = get(settlementUrl + "/api/v1/ops/payments/" + paymentId, true);
        return response.status() == 404 ? null : ok(response, "payment " + paymentId).json();
    }

    JsonNode balances(String vpa) {
        return ok(get(settlementUrl + "/api/v1/ops/accounts/" + vpa, true), "balances " + vpa).json();
    }

    JsonNode stats() {
        return ok(get(settlementUrl + "/api/v1/ops/stats", true), "stats").json();
    }

    JsonNode fraudAlerts() {
        return ok(get(settlementUrl + "/api/v1/ops/fraud-alerts", true), "fraud alerts").json();
    }

    JsonNode reconciliation() {
        return ok(get(settlementUrl + "/api/v1/ops/ledger/reconciliation", true), "reconciliation").json();
    }

    private Response get(String url, boolean ops) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET();
        if (ops) {
            builder.header("Authorization", opsAuthorization);
        }
        return send(builder.build());
    }

    private Response post(String url, Object body, boolean ops) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body)));
        if (ops) {
            builder.header("Authorization", opsAuthorization);
        }
        return send(builder.build());
    }

    private Response send(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.body(),
                    response.headers().firstValue("Retry-After").orElse(null));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot reach " + request.uri() + " - is the stack running? " + e, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }

    private static Response ok(Response response, String what) {
        if (response.status() / 100 != 2) {
            throw new IllegalStateException("Failed to " + what + ": HTTP " + response.status() + " " + response.body());
        }
        return response;
    }
}
