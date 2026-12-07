package com.offlineupi.simulator;

import com.offlineupi.common.crypto.Keys;
import com.offlineupi.common.model.MeshPacket;
import com.offlineupi.common.model.PaymentInstruction;
import com.offlineupi.common.model.SignedVoucher;
import com.offlineupi.common.protocol.PaymentPackets;
import java.security.KeyPair;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A phone: holds its Ed25519 key (on Android, inside the Keystore), its voucher and counter, and the packets
 * it is carrying for others in the mesh.
 */
final class SimPhone {

    static final int INITIAL_TTL = 6;

    private final String name;
    private final String vpa;
    private final boolean bridge;
    private final KeyPair keys = Keys.generateEd25519();
    private final Map<String, ApiClient.CarriedPacket> carried = new LinkedHashMap<>();
    private String deviceId;
    private SignedVoucher voucher;
    private long counter;
    private long cumulative;

    SimPhone(String name, String vpa, boolean bridge) {
        this.name = name;
        this.vpa = vpa;
        this.bridge = bridge;
    }

    void register(ApiClient api) {
        deviceId = api.registerDevice(vpa, keys.getPublic());
    }

    void loadVoucher(ApiClient api, long amountPaise) {
        voucher = api.loadVoucher(deviceId, keys.getPrivate(), amountPaise);
        cumulative = 0;
    }

    PaymentInstruction nextInstruction(String payeeVpa, long amountPaise) {
        counter++;
        cumulative += amountPaise;
        return new PaymentInstruction(UUID.randomUUID().toString(), deviceId, vpa, payeeVpa, amountPaise, counter,
                cumulative, voucher.voucher().serial(), System.currentTimeMillis());
    }

    /** Signs, seals for the server and starts carrying the packet. */
    MeshPacket send(PaymentInstruction instruction, ApiClient.ServerKeys server) {
        MeshPacket packet = PaymentPackets.seal(PaymentPackets.sign(instruction, keys.getPrivate()),
                server.packetKeyId(), server.packetKey(), INITIAL_TTL, System.currentTimeMillis());
        carried.put(packet.packetId(), new ApiClient.CarriedPacket(packet, 0));
        return packet;
    }

    MeshPacket pay(String payeeVpa, long amountPaise, ApiClient.ServerKeys server) {
        return send(nextInstruction(payeeVpa, amountPaise), server);
    }

    /** Receives a packet from a neighbour, keeping the shortest route if it already has it. */
    boolean receive(MeshPacket packet, int hops) {
        ApiClient.CarriedPacket existing = carried.get(packet.packetId());
        if (existing != null && existing.hops() <= hops) {
            return false;
        }
        carried.put(packet.packetId(), new ApiClient.CarriedPacket(packet, hops));
        return existing == null;
    }

    List<ApiClient.CarriedPacket> carried() {
        return List.copyOf(carried.values());
    }

    String name() {
        return name;
    }

    String vpa() {
        return vpa;
    }

    boolean isBridge() {
        return bridge;
    }

    SignedVoucher voucher() {
        return voucher;
    }
}
