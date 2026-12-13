package dev.credroster.common;

import io.micronaut.context.annotation.Requires;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;

import java.util.Map;

/** JSON for API clients; a small HTML page for browsers (anything that prefers text/html). */
@Produces
@Singleton
@Requires(classes = CredrosterException.class)
public class CredrosterExceptionHandler implements ExceptionHandler<CredrosterException, HttpResponse<?>> {

    @Override
    public HttpResponse<?> handle(HttpRequest request, CredrosterException exception) {
        boolean browser = !request.getPath().startsWith("/api/")
                && request.getHeaders().accept().stream().anyMatch(MediaType.TEXT_HTML_TYPE::equals);
        if (browser) {
            String page = "<!DOCTYPE html><html><head><title>Error</title></head><body style=\"font-family:sans-serif;"
                    + "max-width:40rem;margin:3rem auto\"><h1>" + exception.status().getCode() + "</h1><p>"
                    + escape(exception.getMessage()) + "</p><p><a href=\"/\">Back to Credroster</a></p></body></html>";
            return HttpResponse.status(exception.status()).contentType(MediaType.TEXT_HTML).body(page);
        }
        return HttpResponse.status(exception.status()).body(Map.of("message", exception.getMessage()));
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
