package com.offlineupi.settlement.api;

import com.offlineupi.settlement.domain.Device;
import com.offlineupi.settlement.domain.FraudAlert;
import com.offlineupi.settlement.domain.OfflinePayment;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Map;

/** Request and response bodies of the HTTP API. */
public final class ApiModels {

    public static final String VPA_PATTERN = "^[a-z0-9._-]{2,64}@[a-z0-9]{2,32}$";

    private ApiModels() {
    }

    public record OpenAccountRequest(
            @NotBlank @Pattern(regexp = VPA_PATTERN, message = "must look like name@bank") String vpa,
            @NotBlank @Size(max = 200) String holderName,
            @PositiveOrZero long initialDepositPaise) {
    }

    public record DepositRequest(@Positive long amountPaise) {
    }

    public record RegisterDeviceRequest(
            @NotBlank @Pattern(regexp = VPA_PATTERN, message = "must look like name@bank") String vpa,
            @NotBlank @Size(max = 512) String publicKey) {
    }

    public record FreezeRequest(@NotBlank @Size(max = 200) String reason) {
    }

    public record LoadVoucherRequest(
            @Positive long amountPaise,
            @Positive long requestTimestampMs,
            @NotBlank String signature) {
    }

    public record DeviceView(String deviceId, String vpa, String status, String frozenReason) {
        static DeviceView of(Device device) {
            return new DeviceView(device.getId(), device.getOwnerVpa(), device.getStatus().name(),
                    device.getFrozenReason());
        }
    }

    public record KeysView(String packetKeyId, String packetPublicKey, String voucherKeyId,
                           String voucherPublicKey) {
    }

    public record PaymentView(String paymentId, String deviceId, long counter, String payerVpa, String payeeVpa,
                              long amountPaise, String status, String reason, String bridgeId, int hopCount,
                              Instant signedAt, Instant processedAt) {
        static PaymentView of(OfflinePayment p) {
            return new PaymentView(p.getPaymentId(), p.getDeviceId(), p.getCounter(), p.getPayerVpa(),
                    p.getPayeeVpa(), p.getAmountPaise(), p.getStatus().name(),
                    p.getReason() == null ? null : p.getReason().name(), p.getBridgeId(), p.getHopCount(),
                    p.getSignedAt(), p.getProcessedAt());
        }
    }

    public record FraudAlertView(long id, String deviceId, String type, String paymentId, String details,
                                 Instant createdAt) {
        static FraudAlertView of(FraudAlert a) {
            return new FraudAlertView(a.getId(), a.getDeviceId(), a.getType().name(), a.getPaymentId(),
                    a.getDetails(), a.getCreatedAt());
        }
    }

    public record StatsView(Map<String, Long> paymentsByStatus, Map<String, Long> rejectionsByReason,
                            Map<String, Long> packetsByOutcome, long fraudAlerts, long pendingOutboxEvents) {
    }
}
