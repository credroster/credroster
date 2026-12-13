package dev.credroster.secretstore;

import io.micronaut.context.annotation.Requires;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/** A secret store problem is the organization's or operator's to fix: report 503 and keep the details in the log. */
@Produces
@Singleton
@Requires(classes = SecretStoreException.class)
public class SecretStoreExceptionHandler implements ExceptionHandler<SecretStoreException, HttpResponse<?>> {

    private static final Logger LOG = LoggerFactory.getLogger(SecretStoreExceptionHandler.class);
    private static final String MESSAGE = "The secret store is unavailable or misconfigured. Try again later or ask an admin.";

    @Override
    public HttpResponse<?> handle(HttpRequest request, SecretStoreException exception) {
        LOG.error("secret store failure: {}", exception.getMessage(), exception);
        boolean browser = !request.getPath().startsWith("/api/")
                && request.getHeaders().accept().stream().anyMatch(MediaType.TEXT_HTML_TYPE::equals);
        if (browser) {
            return HttpResponse.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.TEXT_HTML).body(
                    "<!DOCTYPE html><html><head><title>Unavailable</title></head><body style=\"font-family:sans-serif;"
                            + "max-width:40rem;margin:3rem auto\"><h1>503</h1><p>" + MESSAGE
                            + "</p><p><a href=\"/\">Back to Credroster</a></p></body></html>");
        }
        return HttpResponse.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", MESSAGE));
    }
}
