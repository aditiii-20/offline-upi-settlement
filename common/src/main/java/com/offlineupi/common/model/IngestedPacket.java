package com.offlineupi.common.model;

/** Message on {@code packets.ingested}: a mesh packet plus where and how it reached the internet. */
public record IngestedPacket(
        String packetHash,
        String bridgeId,
        int hopCount,
        long receivedAtEpochMs,
        MeshPacket packet) {
}
