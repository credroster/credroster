package dev.credroster.adminapi;

import dev.credroster.support.ApiTestSupport;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Notification settings and channels over the versioned admin API ({@code /api/v1/admin/notification-*}), as the
 * Terraform provider uses them: settings are one object with a write-only password; channels are keyed by name.
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "v1notify-admin@example.com")
class AdminV1NotificationsTest extends ApiTestSupport {

    static final String ADMIN = "v1notify-admin@example.com";

    String apiKey;

    @BeforeEach
    void setUp() {
        String expiry = Instant.now().plus(90, ChronoUnit.DAYS).toString();
        apiKey = (String) json(post("/api/admin/settings/api-keys",
                Map.of("name", unique("tf-"), "expiresAt", expiry), ADMIN, null)).get("value");
    }

    private MutableHttpRequest<?> v1(MutableHttpRequest<?> request) {
        return request.accept(MediaType.APPLICATION_JSON).bearerAuth(apiKey);
    }

    Map<String, Object> smtp(String password) {
        Map<String, Object> body = new HashMap<>();
        body.put("smtpHost", "localhost");
        body.put("smtpPort", 587);
        body.put("smtpSecurity", "starttls");
        body.put("smtpUsername", "mailer");
        body.put("smtpPassword", password);
        body.put("fromAddress", "credroster@example.com");
        return body;
    }

    @Test
    void settingsAreReplacedWithAWriteOnlyPasswordAndReset() {
        HttpResponse<String> saved = raw(v1(HttpRequest.PUT("/api/v1/admin/notification-settings",
                smtp("tf-s3cret"))));
        assertEquals(HttpStatus.OK, saved.getStatus());
        assertFalse(saved.body().contains("tf-s3cret"));
        Map<String, Object> read = json(v1(HttpRequest.GET("/api/v1/admin/notification-settings")));
        assertEquals(true, read.get("emailConfigured"));
        assertEquals("STARTTLS", read.get("smtpSecurity"));
        assertEquals(true, read.get("smtpPasswordSet"));
        assertEquals(true, read.get("ownerEmails"));
        assertFalse(read.toString().contains("tf-s3cret"));

        // A PUT without the password keeps it.
        Map<String, Object> without = smtp(null);
        without.put("ownerEmails", false);
        Map<String, Object> kept = json(v1(HttpRequest.PUT("/api/v1/admin/notification-settings", without)));
        assertEquals(true, kept.get("smtpPasswordSet"));
        assertEquals(false, kept.get("ownerEmails"));

        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/notification-settings"))));
        Map<String, Object> reset = json(v1(HttpRequest.GET("/api/v1/admin/notification-settings")));
        assertEquals(false, reset.get("emailConfigured"));
        assertEquals(false, reset.get("smtpPasswordSet"));
        assertEquals(true, reset.get("ownerEmails"));
    }

    @Test
    void invalidSettingsAre400() {
        Map<String, Object> body = smtp(null);
        body.put("smtpSecurity", "SSL3");
        assertEquals(HttpStatus.BAD_REQUEST, status(v1(HttpRequest.PUT("/api/v1/admin/notification-settings",
                body))));
    }

    @Test
    void channelsAreKeyedByName() {
        String name = unique("security-");
        Map<String, Object> created = json(v1(HttpRequest.PUT("/api/v1/admin/notification-channels/" + name,
                Map.of("address", "Security@Example.com", "events", List.of("LEAK_REPORTED")))));
        assertEquals(name, created.get("name"));
        assertEquals("security@example.com", created.get("address"));
        assertEquals(true, created.get("enabled"));

        Map<String, Object> updated = json(v1(HttpRequest.PUT("/api/v1/admin/notification-channels/" + name,
                Map.of("address", "sec@example.com", "events", List.of("OFFBOARDING_FINISHED", "LEAK_REPORTED"),
                        "enabled", false))));
        assertEquals(created.get("id"), updated.get("id"));
        assertEquals(List.of("OFFBOARDING_FINISHED", "LEAK_REPORTED"), updated.get("events"));
        assertEquals(false, updated.get("enabled"));
        assertEquals("sec@example.com",
                json(v1(HttpRequest.GET("/api/v1/admin/notification-channels/" + name))).get("address"));
        assertTrue(jsonList(v1(HttpRequest.GET("/api/v1/admin/notification-channels"))).stream()
                .anyMatch(c -> name.equals(c.get("name"))));

        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/notification-channels/"
                + name))));
        assertEquals(HttpStatus.NOT_FOUND, status(v1(HttpRequest.GET("/api/v1/admin/notification-channels/"
                + name))));
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/notification-channels/"
                + name))));
    }

    @Test
    void unknownEventsAre400AndTheEventListExcludesInternalOnes() {
        assertEquals(HttpStatus.BAD_REQUEST, status(v1(HttpRequest.PUT("/api/v1/admin/notification-channels/"
                + unique("bad-"), Map.of("address", "a@example.com", "events", List.of("NOPE"))))));
        List<Map<String, Object>> events = jsonList(v1(HttpRequest.GET("/api/v1/admin/notification-events")));
        assertTrue(events.stream().anyMatch(e -> "LEAK_REPORTED".equals(e.get("name"))));
        assertTrue(events.stream().noneMatch(e -> "EMAIL_FAILING".equals(e.get("name"))));
    }

    @Test
    void theKeyIsRequired() {
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/v1/admin/notification-channels")
                .accept(MediaType.APPLICATION_JSON)));
    }
}
