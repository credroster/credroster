package dev.credroster.org;

import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The account for an automated actor is created once, even when the first calls arrive together. */
@MicronautTest(transactional = false)
class SystemActorTest {

    @Inject OrganizationService organizations;
    @Inject DefaultOrganization defaultOrganization;

    @Test
    void firstCallsAtTheSameTimeCreateOneAccount() throws Exception {
        UUID org = defaultOrganization.get().id();
        String name = "Actor " + UUID.randomUUID();
        int callers = 8;
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try {
            List<Future<UUID>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return organizations.systemActor(org, name).id();
                }));
            }
            go.countDown();
            Set<UUID> ids = new java.util.HashSet<>();
            for (Future<UUID> f : results) {
                ids.add(f.get());
            }
            assertEquals(1, ids.size(), "every caller got the same account");
            assertEquals(1, organizations.allUsers(org).stream().filter(u -> u.name().equals(name)).count(),
                    "and only one was created");
        } finally {
            pool.shutdownNow();
        }
    }
}
