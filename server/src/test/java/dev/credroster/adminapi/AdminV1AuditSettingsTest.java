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
import static org.junit.jupiter.api.Assertions.assertNull;

/** Audit retention and audit streams over the versioned admin API, as the Terraform provider uses them. */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "v1audit-admin@example.com")
class AdminV1AuditSettingsTest extends ApiTestSupport {

    static final String ADMIN = "v1audit-admin@example.com";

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

    @Test
    void retentionIsSetAndReset() {
        assertEquals(HttpStatus.BAD_REQUEST, status(v1(HttpRequest.PUT("/api/v1/admin/audit-settings",
                Map.of("retentionDays", 30)))));
        assertEquals(365, ((Number) json(v1(HttpRequest.PUT("/api/v1/admin/audit-settings",
                Map.of("retentionDays", 365)))).get("retentionDays")).intValue());
        assertEquals(365, ((Number) json(v1(HttpRequest.GET("/api/v1/admin/audit-settings"))).get("retentionDays"))
                .intValue());
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/audit-settings"))));
        assertNull(json(v1(HttpRequest.GET("/api/v1/admin/audit-settings"))).get("retentionDays"));
    }

    @Test
    void streamsAreKeyedByNameWithAWriteOnlyHeader() {
        String name = unique("siem-");
        Map<String, Object> body = new HashMap<>();
        body.put("kind", "HTTP");
        body.put("url", "http://127.0.0.1:9/services/collector/raw");
        body.put("headerName", "Authorization");
        body.put("headerValue", "Splunk tf-hec-token");
        body.put("actions", List.of("CREDENTIAL_REVOKED"));
        HttpResponse<String> created = raw(v1(HttpRequest.PUT("/api/v1/admin/audit-streams/" + name, body)));
        assertEquals(HttpStatus.OK, created.getStatus());
        assertFalse(created.body().contains("tf-hec-token"));
        Map<String, Object> read = json(v1(HttpRequest.GET("/api/v1/admin/audit-streams/" + name)));
        assertEquals(true, read.get("headerValueSet"));
        assertEquals(List.of("CREDENTIAL_REVOKED"), read.get("actions"));

        body.remove("headerValue");
        body.put("enabled", false);
        Map<String, Object> updated = json(v1(HttpRequest.PUT("/api/v1/admin/audit-streams/" + name, body)));
        assertEquals(read.get("id"), updated.get("id"));
        assertEquals(true, updated.get("headerValueSet"));
        assertEquals(false, updated.get("enabled"));

        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/audit-streams/" + name))));
        assertEquals(HttpStatus.NOT_FOUND, status(v1(HttpRequest.GET("/api/v1/admin/audit-streams/" + name))));
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/audit-streams/" + name))));
    }

    @Test
    void aStreamsKindCannotChange() {
        String name = unique("kind-");
        json(v1(HttpRequest.PUT("/api/v1/admin/audit-streams/" + name, Map.of("kind", "HTTP", "url",
                "http://127.0.0.1:9/x"))));
        assertEquals(HttpStatus.BAD_REQUEST, status(v1(HttpRequest.PUT("/api/v1/admin/audit-streams/" + name,
                Map.of("kind", "SYSLOG", "host", "127.0.0.1", "port", 514, "transport", "TCP")))));
    }
}
