package com.offlineupi.common.protocol;

import com.offlineupi.common.crypto.Signatures;
import com.offlineupi.common.json.Json;
import com.offlineupi.common.model.OfflineVoucher;
import com.offlineupi.common.model.SignedVoucher;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;

/** Messages signed by devices (online requests) and by the server (vouchers). */
public final class DeviceRequests {

    private DeviceRequests() {
    }

    /** Bytes a device signs to ask for a voucher. The timestamp makes each request single-use. */
    public static byte[] loadVoucherMessage(String deviceId, long amountPaise, long requestTimestampMs) {
        return ("LOAD_VOUCHER|" + deviceId + "|" + amountPaise + "|" + requestTimestampMs)
                .getBytes(StandardCharsets.UTF_8);
    }

    public static String signLoadVoucher(PrivateKey deviceKey, String deviceId, long amountPaise, long timestampMs) {
        return Signatures.signBase64(deviceKey, loadVoucherMessage(deviceId, amountPaise, timestampMs));
    }

    public static SignedVoucher signVoucher(OfflineVoucher voucher, String keyId, PrivateKey serverKey) {
        return new SignedVoucher(voucher, keyId, Signatures.signBase64(serverKey, Json.canonicalBytes(voucher)));
    }

    /** A merchant can run this offline with the server's cached voucher public key. */
    public static boolean verifyVoucher(SignedVoucher signed, PublicKey serverVoucherKey) {
        return signed.voucher() != null
                && Signatures.verifyBase64(serverVoucherKey, Json.canonicalBytes(signed.voucher()), signed.signature());
    }
}
