package dev.credroster.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The app shell and its assets must load before anyone has signed in. These need the frontend built into the
 * jar, so they are skipped when it was built with -PskipFrontend.
 */
@MicronautTest(transactional = false)
class AssetsTest {

    @Inject @Client("/") HttpClient http;
    @Inject SpaPage page;

    @Test
    void theAppShellIsServedWithoutSigningInAndNeverCached() {
        assumeTrue(page.available(), "frontend not built");
        HttpResponse<String> index = http.toBlocking().exchange(HttpRequest.GET("/").accept(MediaType.TEXT_HTML),
                String.class);
        assertEquals(200, index.code());
        assertTrue(index.body().contains("<div id=\"root\">"));
        assertEquals("no-cache", index.getHeaders().get("Cache-Control"));
    }

    @Test
    void appRoutesServeTheSameShellSoDeepLinksWork() {
        assumeTrue(page.available(), "frontend not built");
        for (String path : new String[]{"/tokens", "/cli-login", "/teams",
                "/teams/0b7c2f5e-3f1a-4c8e-9d2b-6a1e4f0c9d11", "/admin/specs", "/admin/users"}) {
            HttpResponse<String> response = http.toBlocking().exchange(HttpRequest.GET(path)
                    .accept(MediaType.TEXT_HTML), String.class);
            assertEquals(200, response.code(), path);
            assertTrue(response.body().contains("<div id=\"root\">"), path);
        }
    }

    @Test
    void theBuiltAssetsAreServedWithoutSigningIn() {
        assumeTrue(page.available(), "frontend not built");
        String index = http.toBlocking().retrieve(HttpRequest.GET("/").accept(MediaType.TEXT_HTML), String.class);
        Matcher assets = Pattern.compile("(/assets/[^\"]+\\.(?:js|css))").matcher(index);
        int found = 0;
        while (assets.find()) {
            found++;
            HttpResponse<byte[]> asset = http.toBlocking().exchange(HttpRequest.GET(assets.group(1)), byte[].class);
            assertEquals(200, asset.code(), assets.group(1));
            assertTrue(asset.body().length > 1000, assets.group(1));
        }
        assertTrue(found >= 2, "the shell references a script and a stylesheet");
    }

    @Test
    void theApiIsNotShadowedByTheShell() {
        HttpResponse<String> session = http.toBlocking().exchange(HttpRequest.GET("/api/session")
                .accept(MediaType.APPLICATION_JSON), String.class);
        assertTrue(session.body().contains("\"authenticated\":false"));
    }
}
