package com.offlineupi.gateway.ingest;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;

public final class IngestModels {

    private IngestModels() {
    }

    public record UploadRequest(@NotEmpty @Size(max = 500) List<@Valid UploadedPacket> packets) {
    }

    /** A mesh packet as held by the bridge, plus how many hops it took to reach it. */
    public record UploadedPacket(
            @NotBlank @Size(max = 64) String packetId,
            @NotBlank @Size(max = 64) String keyId,
            @PositiveOrZero int ttl,
            long createdAtEpochMs,
            @NotBlank String ciphertext,
            @PositiveOrZero int hopCount) {
    }

    public record Rejected(String packetId, String reason) {
    }

    public record IngestResponse(int accepted, int duplicates, List<Rejected> rejected) {
    }
}
