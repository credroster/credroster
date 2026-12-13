package dev.credroster.web.api;

import dev.credroster.offboarding.OffboardingService;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.TestAuthenticationFetcher;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Site settings → Notifications and the admin notices, through the browser API. */
@MicronautTest(transactional = false)
class NotificationsApiTest extends ApiTestSupport {

    @Inject OffboardingService offboardings;

    record Fixture(Organization org, String admin) {
    }

    Fixture fixture() {
        String admin = unique("admin") + "@example.net";
        return new Fixture(organization(admin), admin);
    }

    Map<String, Object> smtp(String password) {
        Map<String, Object> body = new HashMap<>();
        body.put("ownerEmails", true);
        body.put("smtpHost", "localhost");
        body.put("smtpPort", 587);
        body.put("smtpSecurity", "STARTTLS");
        body.put("smtpUsername", "mailer");
        body.put("smtpPassword", password);
        body.put("fromAddress", "credroster@example.net");
        return body;
    }

    @Test
    void settingsNeverReturnThePassword() {
        Fixture f = fixture();
        Map<String, Object> empty = json(get("/api/admin/settings/notifications", f.admin(), f.org().code()));
        assertEquals(false, empty.get("emailConfigured"));
        assertEquals(true, empty.get("ownerEmails"));

        var saved = raw(put("/api/admin/settings/notifications", smtp("hunter2-smtp"), f.admin(), f.org().code()));
        assertEquals(HttpStatus.OK, saved.getStatus());
        assertFalse(saved.body().contains("hunter2-smtp"));
        Map<String, Object> read = json(get("/api/admin/settings/notifications", f.admin(), f.org().code()));
        assertEquals(true, read.get("emailConfigured"));
        assertEquals(true, read.get("smtpPasswordSet"));
        assertFalse(read.toString().contains("hunter2-smtp"));
    }

    @Test
    void invalidSettingsAreRefusedWithAMessage() {
        Fixture f = fixture();
        Map<String, Object> body = smtp(null);
        body.put("fromAddress", "nope");
        var response = raw(put("/api/admin/settings/notifications", body, f.admin(), f.org().code()));
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatus());
        assertTrue(response.body().contains("not a valid email address"), response.body());
    }

    @Test
    void channelsCanBeCreatedChangedAndDeleted() {
        Fixture f = fixture();
        Map<String, Object> created = json(post("/api/admin/notification-channels", Map.of("name", "Security",
                "address", "Security@Example.net", "events", List.of("LEAK_REPORTED", "OFFBOARDING_FINISHED"),
                "enabled", true), f.admin(), f.org().code()));
        assertEquals("security@example.net", created.get("address"));
        String id = (String) created.get("id");

        Map<String, Object> updated = json(put("/api/admin/notification-channels/" + id, Map.of("name", "Security",
                "address", "security@example.net", "events", List.of("LEAK_REPORTED"), "enabled", false),
                f.admin(), f.org().code()));
        assertEquals(List.of("LEAK_REPORTED"), updated.get("events"));
        assertEquals(false, updated.get("enabled"));

        var deleted = raw(HttpRequest.DELETE("/api/admin/notification-channels/" + id)
                .header(TestAuthenticationFetcher.HEADER, f.admin()).header(ORG_HEADER, f.org().code())
                .header("X-Requested-With", "credroster"));
        assertEquals(HttpStatus.NO_CONTENT, deleted.getStatus());
        assertTrue(jsonList(get("/api/admin/notification-channels", f.admin(), f.org().code())).isEmpty());

        List<Map<String, Object>> events = jsonList(get("/api/admin/notification-events", f.admin(),
                f.org().code()));
        assertTrue(events.stream().noneMatch(e -> "EMAIL_FAILING".equals(e.get("name"))));
    }

    @Test
    void noticesShowInTheContextForAdminsAndCanBeDismissed() {
        Fixture f = fixture();
        OrganizationUser admin = orgs.findPersonByEmail(f.org().id(), f.admin()).orElseThrow();
        OrganizationUser leaver = orgs.findOrProvisionPerson(f.org(), unique("leaver") + "@example.net", "Leaver");
        String person = unique("person") + "@example.net";
        orgs.findOrProvisionPerson(f.org(), person, "Person");
        offboardings.offboard(new Principal(f.org(), admin, true), leaver.id());

        assertEquals(1, ((Number) json(get("/api/context", f.admin(), f.org().code())).get("openNotices")).intValue());
        assertEquals(0, ((Number) json(get("/api/context", person, f.org().code())).get("openNotices")).intValue());
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/admin/notices", person, f.org().code())));

        List<Map<String, Object>> notices = jsonList(get("/api/admin/notices", f.admin(), f.org().code()));
        assertEquals("OFFBOARDING_FINISHED", notices.getFirst().get("event"));
        assertEquals("/admin/users", notices.getFirst().get("link"));
        json(post("/api/admin/notices/" + notices.getFirst().get("id") + "/dismiss", Map.of(), f.admin(),
                f.org().code()));
        assertEquals(0, ((Number) json(get("/api/context", f.admin(), f.org().code())).get("openNotices")).intValue());
    }

    @Test
    void peopleCannotManageNotifications() {
        Fixture f = fixture();
        String person = unique("person") + "@example.net";
        orgs.findOrProvisionPerson(f.org(), person, "Person");
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/admin/settings/notifications", person, f.org().code())));
        assertEquals(HttpStatus.FORBIDDEN, status(put("/api/admin/settings/notifications", smtp("x"), person,
                f.org().code())));
    }
}
