package com.offlineupi.settlement.keys;

import com.offlineupi.common.crypto.Keys;
import com.offlineupi.settlement.domain.ServerKey;
import com.offlineupi.settlement.domain.ServerKeyRepository;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.time.Clock;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The server's voucher-signing key. It is stored in the database so that vouchers issued before a restart
 * still verify after it (a key regenerated at every start would invalidate every voucher in the field).
 */
@Service
public class KeyService {

    private static final Logger log = LoggerFactory.getLogger(KeyService.class);

    private final ServerKeyRepository repository;
    private final Clock clock;
    private volatile PrivateKey signingKey;

    public KeyService(ServerKeyRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Called once at startup: creates the key on a fresh database. */
    @Transactional
    public void ensureKeyExists() {
        if (!repository.existsById(ServerKey.ID)) {
            KeyPair pair = Keys.generateEd25519();
            repository.save(new ServerKey(Keys.encode(pair.getPublic()), Keys.encode(pair.getPrivate()),
                    clock.instant()));
            log.info("Created the voucher signing key");
        }
    }

    /** Base64 public key. Phones download it while online and use it to check vouchers offline. */
    @Transactional(readOnly = true)
    public String publicKey() {
        return load().getPublicKey();
    }

    public PrivateKey signingKey() {
        PrivateKey key = signingKey;
        if (key == null) {
            key = Keys.privateKey(Keys.ED25519, Base64.getDecoder().decode(load().getPrivateKey()));
            signingKey = key;
        }
        return key;
    }

    private ServerKey load() {
        return repository.findById(ServerKey.ID)
                .orElseThrow(() -> new IllegalStateException("Voucher signing key has not been created"));
    }
}
