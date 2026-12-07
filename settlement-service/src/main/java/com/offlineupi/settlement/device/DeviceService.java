package com.offlineupi.settlement.device;

import com.offlineupi.common.crypto.CryptoException;
import com.offlineupi.common.crypto.Keys;
import com.offlineupi.settlement.domain.AccountKind;
import com.offlineupi.settlement.domain.AccountRepository;
import com.offlineupi.settlement.domain.Device;
import com.offlineupi.settlement.domain.DeviceRepository;
import com.offlineupi.settlement.error.ApiException;
import java.security.PublicKey;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeviceService {

    private final DeviceRepository devices;
    private final AccountRepository accounts;
    private final Clock clock;
    private final ConcurrentMap<String, PublicKey> publicKeys = new ConcurrentHashMap<>();

    public DeviceService(DeviceRepository devices, AccountRepository accounts, Clock clock) {
        this.devices = devices;
        this.accounts = accounts;
        this.clock = clock;
    }

    @Transactional
    public Device register(String vpa, String publicKeyBase64) {
        accounts.findIdByVpaAndKind(vpa, AccountKind.MAIN)
                .orElseThrow(() -> ApiException.notFound("ACCOUNT_NOT_FOUND", "No account " + vpa));
        try {
            Keys.publicKey(Keys.ED25519, publicKeyBase64);
        } catch (CryptoException e) {
            throw ApiException.badRequest("INVALID_PUBLIC_KEY", "publicKey must be a Base64 X.509 Ed25519 key");
        }
        return devices.save(new Device(UUID.randomUUID().toString(), vpa, publicKeyBase64, clock.instant()));
    }

    @Transactional(readOnly = true)
    public Device get(String deviceId) {
        return devices.findById(deviceId)
                .orElseThrow(() -> ApiException.notFound("DEVICE_NOT_FOUND", "No device " + deviceId));
    }

    @Transactional
    public Device freeze(String deviceId, String reason) {
        Device device = get(deviceId);
        device.freeze("OPS: " + reason);
        return device;
    }

    @Transactional
    public Device unfreeze(String deviceId) {
        Device device = get(deviceId);
        device.unfreeze();
        return device;
    }

    /** Device keys never change after registration, so parsed keys are cached for the hot settlement path. */
    public PublicKey publicKey(Device device) {
        return publicKeys.computeIfAbsent(device.getId(), id -> Keys.publicKey(Keys.ED25519, device.getPublicKey()));
    }
}
