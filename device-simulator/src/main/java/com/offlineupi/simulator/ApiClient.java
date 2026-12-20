package com.offlineupi.simulator;

import com.fasterxml.jackson.databind.JsonNode;
import com.offlineupi.common.crypto.Keys;
import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.SignedPayment;
import com.offlineupi.common.model.SignedVoucher;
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
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** HTTP calls a phone (and the bank's ops console) makes, using the JDK's built-in HttpClient. */
final class ApiClient {

    record Response(int status, String body) {
        JsonNode json() {
            return Json.read(body, JsonNode.class);
        }
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String baseUrl;
    private final String opsAuthorization;
    private long lastRequestTimestamp;

    ApiClient(String baseUrl, String opsUser, String opsPassword) {
        this.baseUrl = baseUrl;
        this.opsAuthorization = "Basic " + Base64.getEncoder()
                .encodeToString((opsUser + ":" + opsPassword).getBytes(StandardCharsets.UTF_8));
    }

    PublicKey voucherPublicKey() {
        JsonNode keys = ok(get("/api/v1/keys", false), "fetch the server key").json();
        return Keys.publicKey(Keys.ED25519, keys.get("voucherPublicKey").asText());
    }

    void openAccount(String vpa, String holderName, long depositPaise) {
        ok(post("/api/v1/ops/accounts",
                Map.of("vpa", vpa, "holderName", holderName, "initialDepositPaise", depositPaise), true),
                "open account " + vpa);
    }

    String registerDevice(String vpa, PublicKey deviceKey) {
        return ok(post("/api/v1/ops/devices", Map.of("vpa", vpa, "publicKey", Keys.encode(deviceKey)), true),
                "register device for " + vpa).json().get("deviceId").asText();
    }

    SignedVoucher loadVoucher(String deviceId, PrivateKey deviceKey, long amountPaise) {
        // Each request needs a newer timestamp than the last one, so a captured request cannot be replayed.
        long timestamp = Math.max(lastRequestTimestamp + 1, System.currentTimeMillis());
        lastRequestTimestamp = timestamp;
        String signature = DeviceRequests.signLoadVoucher(deviceKey, deviceId, amountPaise, timestamp);
        Response response = post("/api/v1/devices/" + deviceId + "/vouchers",
                Map.of("amountPaise", amountPaise, "requestTimestampMs", timestamp, "signature", signature), false);
        return Json.read(ok(response, "load voucher").body(), SignedVoucher.class);
    }

    /** Uploads payments collected offline; returns one result per payment, in order. */
    JsonNode sync(List<SignedPayment> payments) {
        return ok(post("/api/v1/payments/sync", Map.of("payments", payments), false), "sync payments").json();
    }

    JsonNode balances(String vpa) {
        return ok(get("/api/v1/ops/accounts/" + vpa, true), "balances " + vpa).json();
    }

    JsonNode fraudAlerts() {
        return ok(get("/api/v1/ops/fraud-alerts", true), "fraud alerts").json();
    }

    JsonNode reconciliation() {
        return ok(get("/api/v1/ops/ledger/reconciliation", true), "reconciliation").json();
    }

    private Response get(String path, boolean ops) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(30)).GET();
        if (ops) {
            builder.header("Authorization", opsAuthorization);
        }
        return send(builder.build());
    }

    private Response post(String path, Object body, boolean ops) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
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
            return new Response(response.statusCode(), response.body());
        } catch (IOException e) {
            throw new IllegalStateException("Cannot reach " + request.uri() + " - is the server running? " + e, e);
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
