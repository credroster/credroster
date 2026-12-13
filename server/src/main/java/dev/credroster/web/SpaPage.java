package dev.credroster.web;

import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * The single-page app's entry document, built into the jar under {@code static/index.html}. It is served for every
 * page route; the app itself reads the URL and calls the JSON API. It is never cached, so a new deployment's hashed
 * assets are picked up at once (the assets themselves are cached forever).
 */
@Singleton
public class SpaPage {

    private static final String RESOURCE = "/static/index.html";

    private final String html;

    public SpaPage() {
        String loaded = null;
        try (InputStream in = SpaPage.class.getResourceAsStream(RESOURCE)) {
            if (in != null) {
                loaded = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            loaded = null;
        }
        this.html = loaded;
    }

    public boolean available() {
        return html != null;
    }

    public MutableHttpResponse<String> response() {
        if (html == null) {
            return HttpResponse.<String>status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.TEXT_PLAIN)
                    .body("The web app is not built into this server. Build the frontend (see docs/develop/development.md).");
        }
        return HttpResponse.ok(html).contentType(MediaType.TEXT_HTML).header("Cache-Control", "no-cache");
    }
}
