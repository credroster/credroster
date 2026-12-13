package dev.credroster.audit;

import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationUser;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.MutableClock;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.json.JsonMapper;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.web.router.Router;
import io.micronaut.web.router.UriRouteInfo;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The audit log read out: structured data and severity, the record shape, filters and keyset paging, CSV and JSON
 * exports, and the versioned endpoint with a read-only {@code audit:read} key.
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "audit-admin@example.com")
class AuditExportTest extends ApiTestSupport {

    static final String ADMIN = "audit-admin@example.com";

    @Inject AuditService audit;
    @Inject AuditRepository entries;
    @Inject AuditFormatter formatter;
    @Inject MutableClock clock;
    @Inject Router router;
    @Inject JsonMapper jsonMapper;

    Organization org;
    OrganizationUser admin;

    @BeforeEach
    void setUp() {
        // Signing in once makes the admin a person in the default organization.
        json(get("/api/context", ADMIN, null));
        org = orgs.findByCode("default").orElseThrow();
        admin = orgs.findPersonByEmail(org.id(), ADMIN).orElseThrow();
    }

    String key(String scope) {
        String expiry = Instant.now().plus(90, ChronoUnit.DAYS).toString();
        return (String) json(post("/api/admin/settings/api-keys",
                Map.of("name", unique("k-"), "expiresAt", expiry, "scope", scope), ADMIN, null)).get("value");
    }

    MutableHttpRequest<?> v1(MutableHttpRequest<?> request, String key) {
        return request.accept(MediaType.APPLICATION_JSON).bearerAuth(key);
    }

    /** Records an entry with a unique marker in its detail, so a test can find its own. */
    void record(AuditAction action, String marker, Map<String, Object> data) {
        AuditEvent e = AuditEvent.of(org.id(), action).actor(admin.id()).target("test", marker).detail(marker);
        data.forEach(e::with);
        audit.record(e);
    }

    // ---- data and severity ----

    @Test
    void undeclaredFieldsAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> AuditEvent.of(org.id(), AuditAction.SPEC_DELETED).with("value", "nope"));
    }

    @Test
    void severityFollowsTheActionAndSometimesTheOutcome() {
        assertEquals(AuditSeverity.INFO, AuditAction.CREDENTIAL_READ.severity(Map.of()));
        assertEquals(AuditSeverity.WARNING, AuditAction.CREDENTIAL_REVOKED.severity(Map.of()));
        assertEquals(AuditSeverity.INFO, AuditAction.CREDENTIAL_VALIDATED.severity(Map.of("to", "ACTIVE")));
        assertEquals(AuditSeverity.WARNING, AuditAction.CREDENTIAL_VALIDATED.severity(Map.of("to", "DEGRADED")));
        // From forever to a number of days starts deleting: a warning. Keeping longer is not.
        assertEquals(AuditSeverity.WARNING, AuditAction.AUDIT_RETENTION_UPDATED.severity(Map.of("to", 365)));
        assertEquals(AuditSeverity.NOTICE,
                AuditAction.AUDIT_RETENTION_UPDATED.severity(Map.of("from", 90, "to", 365)));
        assertEquals(AuditSeverity.WARNING,
                AuditAction.AUDIT_RETENTION_UPDATED.severity(Map.of("from", 365, "to", 90)));
        assertEquals(4, AuditSeverity.WARNING.syslogCode());
    }

    // ---- records ----

    @Test
    void recordsNameTheActorAndCarryTheData() {
        String marker = unique("rec-");
        record(AuditAction.SPEC_UPDATED, marker, Map.of("name", "Deploy key", "allowUnverified", true));
        clock.advance(Duration.ofMillis(1));
        audit.record(AuditEvent.of(org.id(), AuditAction.CREDENTIAL_VALIDATED).target("test", marker)
                .with("to", "DEGRADED").detail(marker));

        List<Map<String, Object>> rows = page("targetId=" + marker);
        assertEquals(2, rows.size());
        Map<String, Object> validated = rows.get(0);
        Map<String, Object> updated = rows.get(1);
        assertEquals(Map.of("type", "credroster", "name", "Credroster"), withoutNulls(validated.get("actor")));
        assertEquals("warning", validated.get("severity"));
        assertEquals("person", ((Map<?, ?>) updated.get("actor")).get("type"));
        assertEquals(admin.id().toString(), ((Map<?, ?>) updated.get("actor")).get("id"));
        assertEquals(Map.of("name", "Deploy key", "allowUnverified", true), updated.get("data"));
        assertEquals("notice", updated.get("severity"));
        assertEquals(1, ((Number) updated.get("schema")).intValue());
        assertEquals("default", updated.get("organization"));
    }

    @Test
    void anApiKeyActsUnderItsOwnName() {
        String key = key("admin");
        assertEquals(HttpStatus.OK, status(v1(HttpRequest.PUT("/api/v1/admin/identities/" + unique("id-"), Map.of()),
                key)));
        Map<String, Object> created = page("action=IDENTITY_CREATED&limit=1").getFirst();
        assertEquals("api-key", ((Map<?, ?>) created.get("actor")).get("type"));
        assertTrue(((String) ((Map<?, ?>) created.get("actor")).get("name")).startsWith("API key: "));
    }

    // ---- filters and paging ----

    @Test
    void pagesWalkEveryEntryOnceWhileNewOnesArrive() {
        String marker = unique("page-");
        for (int i = 0; i < 7; i++) {
            record(AuditAction.SPEC_DELETED, marker, Map.of("name", "s" + i));
            clock.advance(Duration.ofMillis(1));
        }
        Set<Object> seen = new HashSet<>();
        String cursor = null;
        int pages = 0;
        do {
            Map<String, Object> page = json(get("/api/admin/audit?targetId=" + marker + "&limit=3"
                    + (cursor == null ? "" : "&cursor=" + cursor), ADMIN, null));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("entries");
            rows.forEach(r -> assertTrue(seen.add(r.get("id")), "an entry was repeated"));
            cursor = (String) page.get("nextCursor");
            if (pages == 0) {
                // Newer entries arriving meanwhile do not disturb the walk backwards.
                record(AuditAction.SPEC_DELETED, marker, Map.of("name", "late"));
            }
            pages++;
        } while (cursor != null && pages < 10);
        assertEquals(7, seen.size());
    }

    @Test
    void filtersCombine() {
        String marker = unique("filter-");
        record(AuditAction.SPEC_DELETED, marker, Map.of("name", "x"));
        record(AuditAction.CREDENTIAL_REVOKED, marker, Map.of());
        assertEquals(1, page("targetId=" + marker + "&action=CREDENTIAL_REVOKED").size());
        assertEquals(1, page("targetId=" + marker + "&minSeverity=warning").size());
        assertEquals(2, page("targetId=" + marker + "&person=" + admin.id()).size());
        assertEquals(0, page("targetId=" + marker + "&to=2000-01-01").size());
        assertEquals(HttpStatus.BAD_REQUEST, status(get("/api/admin/audit?action=NOPE", ADMIN, null)));
    }

    // ---- export ----

    @Test
    void csvExportsEscapeFormulasAndAreAudited() {
        String marker = unique("csv-");
        record(AuditAction.SPEC_DELETED, marker, Map.of("name", "=HYPERLINK(\"http://evil\")"));
        String from = clock.instant().minus(Duration.ofMinutes(1)).toString();
        HttpResponse<String> csv = raw(get("/api/admin/audit/export?format=csv&from=" + from + "&targetId=" + marker,
                ADMIN, null));
        assertEquals(HttpStatus.OK, csv.getStatus());
        assertTrue(csv.getHeaders().get("Content-Disposition").contains("credroster-audit-default-"));
        String[] lines = csv.body().split("\n");
        assertEquals(String.join(",", AuditExportService.CSV_COLUMNS), lines[0]);
        assertEquals(2, lines.length);
        assertTrue(lines[1].contains("'=HYPERLINK") || lines[1].contains("\"{\"\"name\"\":\"\"=HYPERLINK"),
                lines[1]);
        assertEquals("'=SUM(A1)", AuditExportService.csvCell("=SUM(A1)"));
        assertEquals("\"a,\"\"b\"\"\"", AuditExportService.csvCell("a,\"b\""));

        Map<String, Object> exported = page("action=AUDIT_EXPORTED&limit=1").getFirst();
        assertEquals(1, ((Number) ((Map<?, ?>) exported.get("data")).get("rows")).intValue());
    }

    @Test
    void jsonExportsAreJsonLinesInOrder() throws IOException {
        String marker = unique("jsonl-");
        record(AuditAction.SPEC_DELETED, marker, Map.of("name", "first"));
        clock.advance(Duration.ofMillis(1));
        record(AuditAction.SPEC_DELETED, marker, Map.of("name", "second"));
        String from = clock.instant().minus(Duration.ofMinutes(1)).toString();
        String body = raw(get("/api/admin/audit/export?format=json&from=" + from + "&targetId=" + marker, ADMIN,
                null)).body();
        List<Map<?, ?>> records = new ArrayList<>();
        for (String line : body.split("\n")) {
            records.add(jsonMapper.readValue(line, Map.class));
        }
        assertEquals(List.of("first", "second"),
                records.stream().map(r -> ((Map<?, ?>) r.get("data")).get("name")).toList());
    }

    @Test
    void exportsNeedAStartAndAReasonableRange() {
        assertEquals(HttpStatus.BAD_REQUEST, status(get("/api/admin/audit/export?format=csv", ADMIN, null)));
        assertEquals(HttpStatus.BAD_REQUEST, status(get("/api/admin/audit/export?format=csv&from=2020-01-01&to="
                + "2022-01-01", ADMIN, null)));
        assertEquals(HttpStatus.BAD_REQUEST, status(get("/api/admin/audit/export?format=xml&from=2026-01-01", ADMIN,
                null)));
        String person = unique("person") + "@example.com";
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/admin/audit?limit=1", person, null)));
    }

    // ---- the versioned endpoint and the read-only scope ----

    @Test
    void anAuditReadKeyPullsIncrementally() {
        String key = key("audit:read");
        String marker = unique("pull-");
        for (int i = 0; i < 3; i++) {
            record(AuditAction.SPEC_DELETED, marker, Map.of("name", "p" + i));
            clock.advance(Duration.ofMillis(1));
        }
        HttpResponse<String> first = raw(v1(HttpRequest.GET("/api/v1/admin/audit?targetId=" + marker + "&limit=2"),
                key));
        assertEquals(HttpStatus.OK, first.getStatus());
        assertEquals(2, first.body().strip().split("\n").length);
        String next = first.getHeaders().get("X-Next-Cursor");
        assertNotNull(next);
        HttpResponse<String> rest = raw(v1(HttpRequest.GET("/api/v1/admin/audit?targetId=" + marker + "&limit=2&after="
                + next), key));
        assertEquals(1, rest.body().strip().split("\n").length);
        assertTrue(rest.body().contains("p2"));
        assertNull(rest.getHeaders().get("X-Next-Cursor"));
    }

    @Test
    void anAuditReadKeyCanReadNothingElse() {
        String key = key("audit:read");
        List<String> allowed = new ArrayList<>();
        int checked = 0;
        for (UriRouteInfo<?, ?> route : router.uriRoutes().toList()) {
            String template = route.getUriMatchTemplate().toString();
            if (!template.startsWith("/api/v1/admin")) {
                continue;
            }
            String path = template.replaceAll("\\{[^}]*}", "x");
            HttpMethod method = route.getHttpMethod();
            if (method == HttpMethod.HEAD || method == HttpMethod.OPTIONS) {
                continue;
            }
            MutableHttpRequest<?> request = HttpRequest.create(method, path);
            if (method == HttpMethod.PUT || method == HttpMethod.POST || method == HttpMethod.PATCH) {
                request = request.body(Map.of());
            }
            HttpStatus status = status(v1(request, key));
            checked++;
            if (status != HttpStatus.FORBIDDEN) {
                allowed.add(method + " " + template);
            }
        }
        assertTrue(checked > 20, "the versioned routes were found: " + checked);
        assertEquals(List.of("GET /api/v1/admin/audit"), allowed);
        assertEquals(HttpStatus.OK, status(v1(HttpRequest.GET("/api/v1/admin/audit?limit=1"), key("admin"))));
    }

    @Test
    void anUnknownScopeIsRefused() {
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/settings/api-keys", Map.of("name", unique("k-"),
                "expiresAt", Instant.now().plus(1, ChronoUnit.DAYS).toString(), "scope", "root"), ADMIN, null)));
        List<Map<String, Object>> keys = jsonList(get("/api/admin/settings/api-keys", ADMIN, null));
        assertTrue(keys.stream().allMatch(k -> k.get("scope") != null));
    }

    // ---- helpers ----

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> page(String query) {
        return (List<Map<String, Object>>) json(get("/api/admin/audit?" + query, ADMIN, null)).get("entries");
    }

    static Map<String, Object> withoutNulls(Object map) {
        Map<String, Object> out = new java.util.HashMap<>();
        ((Map<?, ?>) map).forEach((k, v) -> {
            if (v != null) {
                out.put((String) k, v);
            }
        });
        return out;
    }
}
