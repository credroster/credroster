package dev.credroster.audit;

import com.sun.net.httpserver.HttpServer;
import dev.credroster.audit.stream.AuditForwarder;
import dev.credroster.audit.stream.AuditStreamService;
import dev.credroster.notification.AdminNoticeRepository;
import dev.credroster.notification.NotificationEvent;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.support.MutableClock;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Forwarding to a SIEM over HTTP and syslog, and retention. */
@MicronautTest(transactional = false)
class AuditStreamTest {

    @Inject OrganizationService orgs;
    @Inject AuditService audit;
    @Inject AuditRepository entries;
    @Inject AuditStreamService streams;
    @Inject AuditStreamRepository streamRows;
    @Inject AuditForwarder forwarder;
    @Inject AuditRetentionService retention;
    @Inject AuditReader reader;
    @Inject AdminNoticeRepository notices;
    @Inject MutableClock clock;

    Organization org;
    Principal admin;
    HttpServer receiver;
    final List<String> bodies = new CopyOnWriteArrayList<>();
    final List<String> authorizations = new CopyOnWriteArrayList<>();
    volatile int answer = 200;

    @BeforeEach
    void setUp() throws Exception {
        String code = "s" + UUID.randomUUID().toString().substring(0, 8);
        org = orgs.create("Stream org", code, null, "credroster-admin");
        OrganizationUser adminUser = orgs.findOrProvisionPerson(org, "admin-" + code + "@example.com", "Admin");
        admin = new Principal(org, adminUser, true);
        receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        receiver.createContext("/ingest", exchange -> {
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.sendResponseHeaders(answer, -1);
            exchange.close();
        });
        receiver.start();
    }

    @AfterEach
    void stop() {
        receiver.stop(0);
    }

    String url() {
        return "http://127.0.0.1:" + receiver.getAddress().getPort() + "/ingest";
    }

    AuditStreamService.StreamInput http(String name, List<String> actions) {
        return new AuditStreamService.StreamInput(name, AuditStream.Kind.HTTP, url(), "Authorization",
                "Splunk hec-token-1", "splunk-hec", false, null, null, null, null, actions, null, true, null);
    }

    void record(AuditAction action, String name) {
        audit.record(AuditEvent.of(org.id(), action).actor(admin.user().id()).with("name", name).detail(name));
    }

    List<String> lines() {
        List<String> out = new ArrayList<>();
        bodies.forEach(b -> out.addAll(b.lines().toList()));
        return out;
    }

    static int indexOf(List<String> lines, String text) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    // ---- HTTP ----

    @Test
    void entriesAreSentOnceInOrderWithTheHeaderAfterTheSettleWindow() {
        AuditStreamService.View stream = streams.create(admin, http("Splunk", List.of()));
        assertTrue(stream.headerValueSet());
        clock.advance(Duration.ofMillis(1));
        record(AuditAction.SPEC_DELETED, "one");
        clock.advance(Duration.ofMillis(1));
        record(AuditAction.SPEC_DELETED, "two");

        forwarder.run(stream.stream().id());
        assertTrue(bodies.isEmpty(), "entries younger than the settle window wait");

        clock.advance(Duration.ofSeconds(31));
        forwarder.run(stream.stream().id());
        List<String> lines = lines();
        // The organization's own setup shares the stream's start instant here (the test clock stands still).
        int created = indexOf(lines, "AUDIT_STREAM_CREATED");
        int one = indexOf(lines, "\"one\"");
        int two = indexOf(lines, "\"two\"");
        assertTrue(created >= 0 && created < one && one < two, lines.toString());
        assertEquals(lines.size(), lines.stream().distinct().count(), "no line twice");
        assertEquals("Splunk hec-token-1", authorizations.getFirst());

        forwarder.run(stream.stream().id());
        assertEquals(1, bodies.size(), "nothing is sent twice");
        assertEquals(0, streams.get(admin, stream.stream().id()).backlog());
    }

    @Test
    void aFailingReceiverKeepsTheCursorAndRaisesANoticeAfterAnHour() {
        AuditStreamService.View stream = streams.create(admin, http("Down", List.of()));
        answer = 503;
        clock.advance(Duration.ofSeconds(31));
        Instant next = forwarder.run(stream.stream().id());
        AuditStream failing = streamRows.findById(stream.stream().id()).orElseThrow();
        assertNotNull(failing.failingSince());
        assertTrue(failing.lastError().contains("503"), failing.lastError());
        assertEquals(stream.stream().cursorAt(), failing.cursorAt());
        assertTrue(next.isAfter(clock.instant()));

        clock.advance(Duration.ofMinutes(61));
        forwarder.run(stream.stream().id());
        forwarder.run(stream.stream().id());
        assertEquals(1, notices.findByOrganizationIdAndEventAndTargetIdAndResolvedAtIsNull(org.id(),
                NotificationEvent.AUDIT_STREAM_FAILING, stream.stream().id().toString()).size());

        answer = 200;
        forwarder.run(stream.stream().id());
        AuditStream recovered = streamRows.findById(stream.stream().id()).orElseThrow();
        assertNull(recovered.failingSince());
        assertNull(recovered.lastError());
        assertTrue(notices.findByOrganizationIdAndEventAndTargetIdAndResolvedAtIsNull(org.id(),
                NotificationEvent.AUDIT_STREAM_FAILING, stream.stream().id().toString()).isEmpty());
    }

    @Test
    void aStreamCanBeLimitedToSomeActions() {
        AuditStreamService.View stream = streams.create(admin, http("Deletes", List.of("SPEC_DELETED")));
        record(AuditAction.SPEC_DELETED, "kept");
        record(AuditAction.SPEC_ARCHIVED, "skipped");
        clock.advance(Duration.ofSeconds(31));
        forwarder.run(stream.stream().id());
        assertEquals(1, lines().size());
        assertTrue(lines().getFirst().contains("kept"));
    }

    @Test
    void theHeaderValueIsKeptRemovedAndValidated() {
        AuditStreamService.View stream = streams.create(admin, http("Secrets", List.of()));
        AuditStreamService.StreamInput keep = new AuditStreamService.StreamInput("Secrets", AuditStream.Kind.HTTP,
                url(), "Authorization", null, null, false, null, null, null, null, List.of(), "warning", true, null);
        assertTrue(streams.update(admin, stream.stream().id(), keep).headerValueSet());
        AuditStreamService.StreamInput remove = new AuditStreamService.StreamInput("Secrets", AuditStream.Kind.HTTP,
                url(), "Authorization", "", null, false, null, null, null, null, List.of(), null, true, null);
        assertFalse(streams.update(admin, stream.stream().id(), remove).headerValueSet());

        assertThrows(RuntimeException.class, () -> streams.create(admin, new AuditStreamService.StreamInput("Bad",
                AuditStream.Kind.HTTP, "ftp://x", null, null, null, false, null, null, null, null, List.of(), null,
                true, null)));
        assertThrows(RuntimeException.class, () -> streams.create(admin, new AuditStreamService.StreamInput("Bad",
                AuditStream.Kind.HTTP, url(), null, null, null, false, null, null, null, null, List.of("NOPE"), null,
                true, null)));
        assertThrows(RuntimeException.class, () -> streams.create(admin, http("Secrets", List.of())), "same name");
        assertThrows(RuntimeException.class, () -> streams.create(admin, new AuditStreamService.StreamInput("Old",
                AuditStream.Kind.HTTP, url(), null, null, null, false, null, null, null, null, List.of(), null, true,
                clock.instant().minus(Duration.ofDays(500)))));
    }

    @Test
    void aTestRecordReachesTheReceiver() {
        AuditStreamService.View stream = streams.create(admin, http("Test", List.of()));
        AuditStreamService.TestResult result = streams.test(admin, stream.stream().id());
        assertTrue(result.ok(), result.message());
        assertTrue(lines().getFirst().contains("AUDIT_STREAM_TEST"));
        answer = 401;
        AuditStreamService.TestResult refused = streams.test(admin, stream.stream().id());
        assertFalse(refused.ok());
        assertTrue(refused.message().contains("401"), refused.message());
    }

    // ---- syslog ----

    @Test
    void syslogFramesAreOctetCountedRfc5424() throws Exception {
        try (ServerSocket collector = new ServerSocket(0)) {
            List<String> frames = new CopyOnWriteArrayList<>();
            Thread reading = Thread.ofVirtual().start(() -> {
                try (Socket socket = collector.accept(); InputStream in = socket.getInputStream()) {
                    while (true) {
                        StringBuilder length = new StringBuilder();
                        int c;
                        while ((c = in.read()) != ' ') {
                            if (c < 0) {
                                return;
                            }
                            length.append((char) c);
                        }
                        byte[] frame = in.readNBytes(Integer.parseInt(length.toString()));
                        frames.add(new String(frame, StandardCharsets.UTF_8));
                    }
                } catch (Exception ignored) {
                    // the sender closed the connection
                }
            });
            AuditStreamService.View stream = streams.create(admin, new AuditStreamService.StreamInput("Syslog",
                    AuditStream.Kind.SYSLOG, null, null, null, null, false, "127.0.0.1", collector.getLocalPort(),
                    "tcp", null, List.of(), null, true, null));
            audit.record(AuditEvent.of(org.id(), AuditAction.CREDENTIAL_REVOKED).actor(admin.user().id()));
            clock.advance(Duration.ofSeconds(31));
            forwarder.run(stream.stream().id());
            reading.join(5000);

            // auth (4) * 8 + notice (5) = 37; auth * 8 + warning (4) = 36
            String created = frames.get(indexOf(frames, "AUDIT_STREAM_CREATED"));
            assertTrue(created.startsWith("<37>1 "), created);
            assertTrue(created.contains(" credroster - AUDIT_STREAM_CREATED - {\"id\""), created);
            String revoked = frames.get(indexOf(frames, " CREDENTIAL_REVOKED "));
            assertTrue(revoked.startsWith("<36>1 "), revoked);
        }
    }

    // ---- retention ----

    @Test
    void retentionDeletesOldEntriesAfterAGraceDayHeldBackByStreams() {
        assertThrows(RuntimeException.class, () -> retention.save(admin, 30));
        Instant now = clock.instant();
        for (int days : new int[]{200, 120, 10}) {
            entries.save(new AuditEntry(UUID.randomUUID(), org.id(), null, null, null, null, "SPEC_DELETED", null, null,
                    "aged " + days, now.minus(Duration.ofDays(days)), null));
        }
        AuditRetentionService.View saved = retention.save(admin, 90);
        assertEquals(90, saved.retentionDays());
        assertNull(saved.cutoff(), "nothing is deleted during the grace day");
        AuditSettings settings = new AuditSettings(org.id(), 90, saved.purgeAfter(), now);
        assertEquals(0, retention.purge(settings));

        // An enabled stream that has not delivered past 150 days ago holds the cutoff there.
        AuditStreamService.View behind = streams.create(admin, new AuditStreamService.StreamInput("Behind",
                AuditStream.Kind.HTTP, url(), null, null, null, false, null, null, null, null, List.of(), null, true,
                now.minus(Duration.ofDays(150))));
        clock.advance(Duration.ofDays(1).plusMinutes(1));
        AuditRetentionService.View pending = retention.view(admin);
        assertEquals("Behind", pending.heldBackBy());
        assertEquals(1, pending.toDelete());
        assertEquals(1, retention.purge(settings));

        // Disabled, it no longer holds anything back.
        streams.update(admin, behind.stream().id(), new AuditStreamService.StreamInput("Behind",
                AuditStream.Kind.HTTP, url(), null, null, null, false, null, null, null, null, List.of(), null, false,
                null));
        assertEquals(1, retention.purge(settings));
        assertTrue(audit.recent(org.id(), 50).stream().anyMatch(e -> e.action().equals("AUDIT_PURGED")));
        assertTrue(audit.recent(org.id(), 50).stream().anyMatch(e -> "aged 10".equals(e.detail())));

        assertNull(retention.save(admin, null).retentionDays());
    }
}
