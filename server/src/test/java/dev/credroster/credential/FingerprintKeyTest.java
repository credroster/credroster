package dev.credroster.credential;

import dev.credroster.org.OrganizationUserRepository;
import dev.credroster.secretstore.PlatformSecrets;
import dev.credroster.secretstore.SecretStore;
import dev.credroster.secretstore.SecretValue;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.transaction.TransactionOperations;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Several instances starting at once against a store with no fingerprint key must all end up with the same key. Each
 * instance is its own {@link FingerprintService} over the same store and database; the store is slowed down between
 * "is there a key?" and "write mine", which is where they would otherwise overwrite each other.
 */
@MicronautTest(transactional = false)
class FingerprintKeyTest {

    private static final int INSTANCES = 4;

    @Inject PlatformSecrets platform;
    @Inject TransactionOperations<Connection> tx;
    @Inject OrganizationUserRepository locks;

    private Optional<SecretValue> saved;

    @BeforeEach
    void emptyStore() {
        saved = platform.get(FingerprintService.KEY_PATH);
        platform.delete(FingerprintService.KEY_PATH);
    }

    @AfterEach
    void restore() {
        platform.delete(FingerprintService.KEY_PATH);
        saved.ifPresent(v -> platform.put(FingerprintService.KEY_PATH, v));
    }

    @Test
    void instancesStartingTogetherShareOneKey() throws Exception {
        PlatformSecrets slow = new PlatformSecrets(new SlowStore(platform.store()));
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<String>> instances = new ArrayList<>();
        for (int i = 0; i < INSTANCES; i++) {
            FingerprintService instance = new FingerprintService(slow, tx, locks);
            instances.add(() -> {
                start.await();
                instance.loadKey();
                return instance.fingerprint(SecretValue.of("the-same-value"));
            });
        }
        ExecutorService pool = Executors.newFixedThreadPool(INSTANCES);
        try {
            List<Future<String>> results = new ArrayList<>();
            for (Callable<String> instance : instances) {
                results.add(pool.submit(instance));
            }
            start.countDown();
            Set<String> fingerprints = results.stream().map(FingerprintKeyTest::get).collect(Collectors.toSet());
            assertEquals(1, fingerprints.size(), "every instance fingerprints with the same key: " + fingerprints);
        } finally {
            pool.shutdownNow();
        }

        // And a later instance reads that key rather than making one.
        FingerprintService later = new FingerprintService(platform, tx, locks);
        FingerprintService first = new FingerprintService(slow, tx, locks);
        assertEquals(first.fingerprint(SecretValue.of("x")), later.fingerprint(SecretValue.of("x")));
        assertTrue(platform.get(FingerprintService.KEY_PATH).isPresent());
    }

    private static String get(Future<String> f) {
        try {
            return f.get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Answers "no key" slowly, so every instance asks before any of them has written. */
    private record SlowStore(SecretStore delegate) implements SecretStore {
        @Override
        public String type() {
            return delegate.type();
        }

        @Override
        public void put(String path, SecretValue value) {
            delegate.put(path, value);
        }

        @Override
        public Optional<SecretValue> get(String path) {
            Optional<SecretValue> value = delegate.get(path);
            if (value.isEmpty()) {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return value;
        }

        @Override
        public void delete(String path) {
            delegate.delete(path);
        }
    }
}
