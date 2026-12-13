package dev.credroster.web.api;

import dev.credroster.audit.AuditService;
import dev.credroster.job.JobRunner;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationRepository;
import dev.credroster.secretstore.PlatformSecrets;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.FakeOpenBao;
import dev.credroster.support.FakeSource;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The settings sections: secret store and exchange tokens. */
@MicronautTest(transactional = false)
class SettingsApiTest extends ApiTestSupport {

    static FakeSource source;

    @Inject PlatformSecrets platform;
    @Inject OrganizationRepository organizationRows;
    @Inject AuditService audit;
    @Inject JobRunner jobs;

    @BeforeAll
    static void start() throws Exception {
        source = new FakeSource();
        source.accept("api-key-1");
    }

    @AfterAll
    static void stop() {
        source.close();
    }

    record Fixture(Organization org, String admin) {
    }

    Fixture fixture() {
        String admin = unique("admin") + "@example.net";
        return new Fixture(organization(admin), admin);
    }

    String message(HttpResponse<String> response) {
        return response.body();
    }

    // ---- shape and access ----

    @Test
    void settingsHaveDefaults() {
        Fixture f = fixture();
        Map<String, Object> settings = json(get("/api/admin/settings", f.admin(), f.org().code()));

        Map<String, Object> store = section(settings, "secretStore");
        assertEquals("MANAGED", store.get("mode"));
        assertTrue(((List<?>) store.get("availableModes")).stream().noneMatch("EXTERNAL"::equals));
        assertEquals(false, store.get("locked"));
        assertTrue(((List<?>) store.get("availableModes")).containsAll(List.of("MANAGED", "bao", "vault")));

        Map<String, Object> tokens = section(settings, "tokens");
        assertEquals(720, ((Number) tokens.get("maxHours")).intValue());
        assertEquals(24, ((Number) tokens.get("defaultHours")).intValue());
    }

    @Test
    void onlyAdminsCanReadOrChangeSettings() {
        Fixture f = fixture();
        String member = unique("member") + "@example.net";
        json(post("/api/admin/users/person", Map.of("email", member, "admin", false), f.admin(), f.org().code()));

        String code = f.org().code();
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/admin/settings", member, code)));
        assertEquals(HttpStatus.FORBIDDEN,
                status(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"), member, code)));
        assertEquals(HttpStatus.FORBIDDEN,
                status(put("/api/admin/settings/tokens", Map.of("maxHours", 5, "defaultHours", 1), member, code)));
        assertEquals(HttpStatus.UNAUTHORIZED, status(get("/api/admin/settings", null, code)));
    }

    // ---- secret store ----

    /** The organization's own OpenBao, as the {@code bao} backend: address, mount and a token. */
    Map<String, Object> ownOpenBao(Fixture f, FakeOpenBao bao, String token, String mount) {
        return json(put("/api/admin/settings/secret-store", openBaoBody(bao.uri(), token, mount), f.admin(),
                f.org().code()));
    }

    static Map<String, Object> openBaoBody(String address, String token, String mount) {
        Map<String, String> settings = new HashMap<>();
        settings.put("address", address);
        if (mount != null) {
            settings.put("mount", mount);
        }
        settings.put("auth", "token");
        Map<String, String> secrets = new HashMap<>();
        if (token != null) {
            secrets.put("token", token);
        }
        return Map.of("mode", "bao", "settings", settings, "secrets", secrets);
    }

    @Test
    void anOwnOpenBaoIsCheckedThenSavedWithItsTokenInThePlatformStore() throws Exception {
        try (FakeOpenBao bao = new FakeOpenBao("bao-token")) {
            Fixture f = fixture();
            Map<String, Object> saved = ownOpenBao(f, bao, "bao-token", "kv");

            Map<String, Object> store = section(saved, "secretStore");
            assertEquals("bao", store.get("mode"));
            assertEquals(bao.uri(), section(store, "settings").get("address"));
            assertEquals("kv", section(store, "settings").get("mount"));
            assertEquals(List.of("token"), store.get("secretsSet"));
            assertFalse(saved.toString().contains("bao-token"), "the token is never returned");
            assertEquals(0, bao.count(), "the connection check cleans up after itself");

            Organization row = organizationRows.findById(f.org().id()).orElseThrow();
            String ref = "orgs/" + f.org().id() + "/config/secret-store-secrets";
            assertEquals(ref, row.secretStoreConfigRef());
            assertTrue(platform.get(ref).orElseThrow().reveal().contains("bao-token"));
            assertFalse(row.toString().contains("bao-token"));
        }
    }

    @Test
    void credentialValuesGoToTheOrganizationsOpenBaoAndComeBack() throws Exception {
        try (FakeOpenBao bao = new FakeOpenBao("bao-token")) {
            Fixture f = fixture();
            String code = f.org().code();
            ownOpenBao(f, bao, "bao-token", "kv");
            json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", source.probeUrl())),
                    f.admin(), code));
            Map<String, Object> spec = json(post("/api/specs", Map.of("name", "deploy-key", "source", "apikey",
                    "allowUnverified", true), f.admin(), code));

            Map<String, Object> credential = json(post("/api/credentials", Map.of("specId", spec.get("id"),
                    "value", "api-key-1"), f.admin(), code));
            String id = (String) credential.get("id");
            assertEquals("api-key-1", bao.value("kv/credroster/credentials/" + id),
                    "the value is in the organization's OpenBao, under the credroster prefix");

            jobs.runDue();
            assertEquals("ACTIVE", json(get("/api/credentials/" + id, f.admin(), code)).get("state"));
            assertEquals("api-key-1", json(post("/api/credentials/" + id + "/reveal", Map.of(), f.admin(), code))
                    .get("value"));
        }
    }

    @Test
    void aWrongTokenAnUnreachableServerAndAMissingTokenAreRefusedWithoutChangingAnything() throws Exception {
        try (FakeOpenBao bao = new FakeOpenBao("right-token")) {
            Fixture f = fixture();
            String code = f.org().code();

            HttpResponse<String> wrong = raw(put("/api/admin/settings/secret-store",
                    openBaoBody(bao.uri(), "wrong-token", null), f.admin(), code));
            assertEquals(HttpStatus.BAD_REQUEST, wrong.getStatus());
            assertTrue(message(wrong).contains("403"));

            HttpResponse<String> down = raw(put("/api/admin/settings/secret-store",
                    openBaoBody("http://127.0.0.1:1", "x", null), f.admin(), code));
            assertEquals(HttpStatus.BAD_REQUEST, down.getStatus());
            assertTrue(message(down).contains("could not be reached"));

            HttpResponse<String> noToken = raw(put("/api/admin/settings/secret-store",
                    openBaoBody(bao.uri(), null, null), f.admin(), code));
            assertTrue(message(noToken).contains("Token is required"));

            HttpResponse<String> noAddress = raw(put("/api/admin/settings/secret-store",
                    openBaoBody("", "x", null), f.admin(), code));
            assertTrue(message(noAddress).contains("Address is required"));

            HttpResponse<String> badMount = raw(put("/api/admin/settings/secret-store",
                    openBaoBody(bao.uri(), "right-token", "../etc"), f.admin(), code));
            assertEquals(HttpStatus.BAD_REQUEST, badMount.getStatus());

            Map<String, Object> store = section(json(get("/api/admin/settings", f.admin(), code)), "secretStore");
            assertEquals("MANAGED", store.get("mode"));
            assertNull(organizationRows.findById(f.org().id()).orElseThrow().secretStoreConfigRef());
        }
    }

    @Test
    void theStoredTokenIsKeptWhenOtherFieldsChange() throws Exception {
        try (FakeOpenBao bao = new FakeOpenBao("bao-token")) {
            Fixture f = fixture();
            ownOpenBao(f, bao, "bao-token", "kv");

            Map<String, Object> saved = ownOpenBao(f, bao, "", "other-mount");
            assertEquals("other-mount", section(section(saved, "secretStore"), "settings").get("mount"));
            assertEquals(List.of("token"), section(saved, "secretStore").get("secretsSet"));
        }
    }

    @Test
    void managedModeUsesThePlatformStoreAndUnknownModesAreRefused() {
        Fixture f = fixture();
        String code = f.org().code();
        // "Managed" rides on the platform store (here the in-memory store), so choosing it works: its probe round-trips.
        Map<String, Object> saved = json(put("/api/admin/settings/secret-store", Map.of("mode", "MANAGED"),
                f.admin(), code));
        assertEquals("MANAGED", section(saved, "secretStore").get("mode"));
        // An unknown mode is refused.
        assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/settings/secret-store", Map.of("mode", "NOPE"),
                f.admin(), code)));
    }

    @Test
    void theSecretStoreIsLockedWhileCredentialValuesLiveInIt() throws Exception {
        try (FakeOpenBao bao = new FakeOpenBao("bao-token")) {
            Fixture f = fixture();
            String code = f.org().code();
            json(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"), f.admin(), code));
            json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", source.probeUrl())),
                    f.admin(), code));
            Map<String, Object> spec = json(post("/api/specs", Map.of("name", "k", "source", "apikey",
                    "allowUnverified", true), f.admin(), code));
            Map<String, Object> credential = json(post("/api/credentials", Map.of("specId", spec.get("id"),
                    "value", "api-key-1"), f.admin(), code));

            Map<String, Object> store = section(json(get("/api/admin/settings", f.admin(), code)), "secretStore");
            assertEquals(true, store.get("locked"));
            assertTrue(store.get("lockedReason").toString().contains("1 credential holds its value"));

            HttpResponse<String> move = raw(put("/api/admin/settings/secret-store",
                    openBaoBody(bao.uri(), "bao-token", null), f.admin(), code));
            assertEquals(HttpStatus.CONFLICT, move.getStatus());
            assertTrue(message(move).contains("revoke them first"));

            assertEquals(HttpStatus.OK, status(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"),
                    f.admin(), code)), "saving the same settings is not a change");

            json(post("/api/credentials/" + credential.get("id") + "/revoke", Map.of(), f.admin(), code));
            assertEquals(false, section(json(get("/api/admin/settings", f.admin(), code)), "secretStore")
                    .get("locked"));
            ownOpenBao(f, bao, "bao-token", "kv");
        }
    }

    @Test
    void leavingAnOwnStoreRemovesItsTokenFromThePlatformStore() throws Exception {
        try (FakeOpenBao bao = new FakeOpenBao("bao-token")) {
            Fixture f = fixture();
            ownOpenBao(f, bao, "bao-token", "kv");
            String ref = "orgs/" + f.org().id() + "/config/secret-store-secrets";
            assertTrue(platform.get(ref).isPresent());

            Map<String, Object> saved = json(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"),
                    f.admin(), f.org().code()));
            assertEquals("MEMORY", section(saved, "secretStore").get("mode"));
            assertTrue(platform.get(ref).isEmpty());
            assertNull(organizationRows.findById(f.org().id()).orElseThrow().secretStoreConfigRef());
        }
    }

    // ---- exchange tokens ----

    @Test
    void tokenSettingsAreSavedAndUsedByTheTokenForm() {
        Fixture f = fixture();
        String code = f.org().code();
        Map<String, Object> saved = json(put("/api/admin/settings/tokens", Map.of("maxHours", 48, "defaultHours", 12),
                f.admin(), code));
        assertEquals(48, ((Number) section(saved, "tokens").get("maxHours")).intValue());
        assertEquals(12, ((Number) section(saved, "tokens").get("defaultHours")).intValue());

        Map<String, Object> list = json(get("/api/tokens", f.admin(), code));
        assertEquals(48, ((Number) list.get("maxHours")).intValue());
        assertEquals(12, ((Number) list.get("defaultHours")).intValue());
        assertTrue(audit.recent(f.org().id(), 50).stream().anyMatch(e -> "TOKEN_SETTINGS_UPDATED".equals(e.action())));
    }

    @Test
    void tokenLifetimesMustMakeSense() {
        Fixture f = fixture();
        String code = f.org().code();
        assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/settings/tokens",
                Map.of("maxHours", 24, "defaultHours", 48), f.admin(), code)));
        assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/settings/tokens",
                Map.of("maxHours", 0, "defaultHours", 0), f.admin(), code)));
        assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/settings/tokens",
                Map.of("maxHours", 9000, "defaultHours", 24), f.admin(), code)));
        assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/settings/tokens",
                Map.of("maxHours", 24, "defaultHours", 0), f.admin(), code)));
        assertEquals(720, ((Number) section(json(get("/api/admin/settings", f.admin(), code)), "tokens")
                .get("maxHours")).intValue(), "nothing changed");
    }
}
