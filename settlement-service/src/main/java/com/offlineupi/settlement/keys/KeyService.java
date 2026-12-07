package com.offlineupi.settlement.keys;

import com.offlineupi.common.crypto.Keys;
import com.offlineupi.settlement.config.OfflineUpiProperties;
import com.offlineupi.settlement.domain.KeyPurpose;
import com.offlineupi.settlement.domain.KeyStatus;
import com.offlineupi.settlement.domain.ServerKey;
import com.offlineupi.settlement.domain.ServerKeyRepository;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistent, rotatable server keys. Unlike the original demo (a key pair regenerated at every start,
 * which orphaned every packet still in the mesh), keys survive restarts and rotation keeps old packet
 * keys able to decrypt.
 */
@Service
public class KeyService {

    private static final Logger log = LoggerFactory.getLogger(KeyService.class);
    private static final DateTimeFormatter ID_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneOffset.UTC);
    private static final Duration SIGNING_KEY_CACHE = Duration.ofSeconds(60);

    private final ServerKeyRepository repository;
    private final SecretBox secretBox;
    private final Clock clock;
    private final int rsaBits;
    private final ConcurrentMap<String, PrivateKey> decryptionKeys = new ConcurrentHashMap<>();
    private volatile SigningKey signingKey;

    public KeyService(ServerKeyRepository repository, OfflineUpiProperties properties, Clock clock) {
        this.repository = repository;
        this.secretBox = new SecretBox(properties.keys().masterSecret());
        this.clock = clock;
        this.rsaBits = properties.keys().rsaBits();
    }

    public record SigningKey(String keyId, PrivateKey privateKey, Instant loadedAt) {
    }

    @Transactional
    public void ensureActiveKeys() {
        for (KeyPurpose purpose : KeyPurpose.values()) {
            if (repository.findByPurposeAndStatusOrderByCreatedAtDesc(purpose, KeyStatus.ACTIVE).isEmpty()) {
                ServerKey created = repository.save(newKey(purpose));
                log.info("Created {} key {}", purpose, created.getKeyId());
            }
        }
    }

    @Transactional
    public ServerKey rotate(KeyPurpose purpose) {
        Instant now = clock.instant();
        repository.findByPurposeAndStatusOrderByCreatedAtDesc(purpose, KeyStatus.ACTIVE)
                .forEach(key -> key.retire(now));
        ServerKey fresh = repository.save(newKey(purpose));
        signingKey = null;
        log.info("Rotated {} key, new key {}", purpose, fresh.getKeyId());
        return fresh;
    }

    @Transactional(readOnly = true)
    public ServerKey active(KeyPurpose purpose) {
        List<ServerKey> keys = repository.findByPurposeAndStatusOrderByCreatedAtDesc(purpose, KeyStatus.ACTIVE);
        if (keys.isEmpty()) {
            throw new IllegalStateException("No active " + purpose + " key");
        }
        return keys.getFirst();
    }

    /** Private key for a packet key id: active or retired keys decrypt, disabled or unknown keys do not. */
    public Optional<PrivateKey> packetDecryptionKey(String keyId) {
        if (keyId == null || keyId.isBlank()) {
            return Optional.empty();
        }
        PrivateKey cached = decryptionKeys.get(keyId);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<PrivateKey> loaded = repository.findById(keyId)
                .filter(key -> key.getPurpose() == KeyPurpose.PACKET_ENCRYPTION)
                .filter(key -> key.getStatus() != KeyStatus.DISABLED)
                .map(this::privateKeyOf);
        loaded.ifPresent(key -> decryptionKeys.put(keyId, key));
        return loaded;
    }

    public SigningKey voucherSigningKey() {
        SigningKey current = signingKey;
        if (current == null || current.loadedAt().plus(SIGNING_KEY_CACHE).isBefore(clock.instant())) {
            ServerKey key = active(KeyPurpose.VOUCHER_SIGNING);
            current = new SigningKey(key.getKeyId(), privateKeyOf(key), clock.instant());
            signingKey = current;
        }
        return current;
    }

    private ServerKey newKey(KeyPurpose purpose) {
        Instant now = clock.instant();
        KeyPair pair = purpose == KeyPurpose.PACKET_ENCRYPTION ? Keys.generateRsa(rsaBits) : Keys.generateEd25519();
        byte[] random = new byte[3];
        ThreadLocalRandom.current().nextBytes(random);
        String keyId = purpose.idPrefix() + "-" + ID_TIME.format(now) + "-" + HexFormat.of().formatHex(random);
        return new ServerKey(keyId, purpose, Keys.encode(pair.getPublic()),
                secretBox.seal(pair.getPrivate().getEncoded()), now);
    }

    private PrivateKey privateKeyOf(ServerKey key) {
        return Keys.privateKey(key.getPurpose().algorithm(), secretBox.open(key.getEncryptedPrivateKey()));
    }
}
