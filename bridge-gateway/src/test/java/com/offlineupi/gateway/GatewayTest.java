package com.offlineupi.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.IngestedPacket;
import com.offlineupi.common.protocol.BridgeAuth;
import com.offlineupi.gateway.ingest.PacketPublisher;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = {
        "offlineupi.gateway.dedupe=memory",
        "offlineupi.gateway.bridges.bridge-1=secret-1",
        "offlineupi.gateway.bridges.bridge-rl=secret-rl",
        "resilience4j.ratelimiter.configs.bridge.limit-for-period=20",
        "spring.kafka.admin.auto-create=false",
        "management.tracing.enabled=false",
        "management.health.redis.enabled=false"})
@AutoConfigureMockMvc
class GatewayTest {

    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private PacketPublisher publisher;

    @BeforeEach
    void kafkaAcceptsEverything() {
        doReturn(CompletableFuture.completedFuture(null)).when(publisher).publish(anyString(), anyString());
    }

    @Test
    void unsignedOrWronglySignedUploadsAreRejected() throws Exception {
        byte[] body = Json.canonicalBytes(Map.of("packets", List.of(packet())));
        long now = System.currentTimeMillis();

        mvc.perform(post("/api/v1/bridge/packets").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(signed(body, "bridge-1", "wrong-secret", now))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("BAD_SIGNATURE"));
        mvc.perform(signed(body, "bridge-unknown", "secret-1", now))
                .andExpect(status().isUnauthorized());
        mvc.perform(signed(body, "bridge-1", "secret-1", now - 10 * 60_000))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("STALE_REQUEST"));
        verify(publisher, never()).publish(anyString(), anyString());
    }

    @Test
    void validBatchIsQueuedToKafkaKeyedByPacketHash() throws Exception {
        upload("bridge-1", "secret-1", List.of(packet(), packet()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.accepted").value(2))
                .andExpect(jsonPath("$.duplicates").value(0));

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(publisher, times(2)).publish(key.capture(), message.capture());
        IngestedPacket first = Json.read(message.getAllValues().getFirst(), IngestedPacket.class);
        assertThat(first.bridgeId()).isEqualTo("bridge-1");
        assertThat(first.packetHash()).isEqualTo(key.getAllValues().getFirst());
        assertThat(first.hopCount()).isEqualTo(2);
    }

    @Test
    void packetsAlreadySeenAreCountedAsDuplicatesAndNotRequeued() throws Exception {
        Map<String, Object> packet = packet();
        upload("bridge-1", "secret-1", List.of(packet, packet))
                .andExpect(jsonPath("$.accepted").value(1))
                .andExpect(jsonPath("$.duplicates").value(1));
        upload("bridge-1", "secret-1", List.of(packet))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.accepted").value(0))
                .andExpect(jsonPath("$.duplicates").value(1));
        verify(publisher, times(1)).publish(anyString(), anyString());
    }

    @Test
    void malformedPacketsAreRejectedIndividually() throws Exception {
        Map<String, Object> bad = new LinkedHashMap<>(packet());
        bad.put("ciphertext", "%%% not base64 %%%");
        upload("bridge-1", "secret-1", List.of(bad, packet()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.accepted").value(1))
                .andExpect(jsonPath("$.rejected[0].reason").value("MALFORMED"));
    }

    @Test
    void bridgeOverItsRateLimitGets429WithRetryAfter() throws Exception {
        upload("bridge-rl", "secret-rl", packets(15)).andExpect(status().isAccepted());
        upload("bridge-rl", "secret-rl", packets(15))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1"));
    }

    @Test
    void kafkaFailureReturns503AndTheRetryIsNotMistakenForADuplicate() throws Exception {
        doReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")))
                .when(publisher).publish(anyString(), anyString());
        Map<String, Object> packet = packet();

        upload("bridge-1", "secret-1", List.of(packet))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "5"));

        doReturn(CompletableFuture.completedFuture(null)).when(publisher).publish(anyString(), anyString());
        upload("bridge-1", "secret-1", List.of(packet))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.accepted").value(1));
    }

    private ResultActions upload(String bridge, String secret, List<Map<String, Object>> packets) throws Exception {
        byte[] body = Json.canonicalBytes(Map.of("packets", packets));
        return mvc.perform(signed(body, bridge, secret, System.currentTimeMillis()));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder signed(
            byte[] body, String bridge, String secret, long timestamp) {
        return post("/api/v1/bridge/packets")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .header(BridgeAuth.HEADER_BRIDGE_ID, bridge)
                .header(BridgeAuth.HEADER_TIMESTAMP, timestamp)
                .header(BridgeAuth.HEADER_SIGNATURE, BridgeAuth.sign(secret, timestamp, body));
    }

    private static List<Map<String, Object>> packets(int count) {
        return java.util.stream.IntStream.range(0, count).mapToObj(i -> packet()).toList();
    }

    private static Map<String, Object> packet() {
        byte[] ciphertext = new byte[300];
        RANDOM.nextBytes(ciphertext);
        Map<String, Object> packet = new LinkedHashMap<>();
        packet.put("packetId", UUID.randomUUID().toString());
        packet.put("keyId", "pk-test");
        packet.put("ttl", 3);
        packet.put("createdAtEpochMs", System.currentTimeMillis());
        packet.put("ciphertext", Base64.getEncoder().encodeToString(ciphertext));
        packet.put("hopCount", 2);
        return packet;
    }
}
