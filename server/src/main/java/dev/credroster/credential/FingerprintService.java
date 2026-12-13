package dev.credroster.credential;

import dev.credroster.org.OrganizationUserRepository;
import dev.credroster.secretstore.PlatformSecrets;
import dev.credroster.secretstore.SecretValue;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.TransactionOperations;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Keyed fingerprints of credential values: HMAC-SHA256 with a random key kept in Credroster's own secret store, never
 * in the database. A leaked value can then be traced to its credential, while the database alone cannot be used to
 * test guesses.
 *
 * <p>The key is created once, at startup ({@link FingerprintKeyStartup}), or at first use if that did not run. Several
 * instances may start at the same moment against an empty store, so creating it holds a Postgres advisory lock: the
 * first instance writes its key, and the others wait, then read that key instead of writing their own. Without the
 * lock, a later write would replace an earlier one, and an instance that had already loaded the replaced key would make
 * fingerprints that never match.
 */
@Singleton
public class FingerprintService {

    private static final Logger LOG = LoggerFactory.getLogger(FingerprintService.class);
    static final String KEY_PATH = "value-fingerprint-key";
    private static final String LOCK = "value-fingerprint-key";

    private final PlatformSecrets platform;
    private final TransactionOperations<Connection> tx;
    private final OrganizationUserRepository locks;
    private volatile byte[] key;

    public FingerprintService(PlatformSecrets platform, TransactionOperations<Connection> tx,
                              OrganizationUserRepository locks) {
        this.platform = platform;
        this.tx = tx;
        this.locks = locks;
    }

    /** Loads the key, creating it if the store has none. Throws when the store cannot be used. */
    public void loadKey() {
        key();
    }

    /** The fingerprint of a value (surrounding whitespace ignored), or null if the key cannot be had right now. */
    @Nullable
    public String fingerprint(SecretValue value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key(), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(value.reveal().strip().getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException | RuntimeException e) {
            LOG.warn("could not fingerprint a credential value: {}", e.getMessage());
            return null;
        }
    }

    private byte[] key() {
        byte[] k = key;
        if (k != null) {
            return k;
        }
        synchronized (this) {
            if (key == null) {
                key = tx.executeWrite(status -> {
                    // Held until this transaction ends: another instance creating the key waits here.
                    locks.lock(LOCK);
                    Optional<SecretValue> stored = platform.get(KEY_PATH);
                    if (stored.isPresent()) {
                        return Base64.getDecoder().decode(stored.get().reveal());
                    }
                    byte[] fresh = new byte[32];
                    new SecureRandom().nextBytes(fresh);
                    platform.put(KEY_PATH, SecretValue.of(Base64.getEncoder().encodeToString(fresh)));
                    LOG.info("created the value fingerprint key in the platform secret store");
                    return fresh;
                });
            }
            return key;
        }
    }
}
