package dev.credroster.common;

import io.micronaut.context.annotation.Replaces;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.server.exceptions.response.Error;
import io.micronaut.http.server.exceptions.response.ErrorContext;
import io.micronaut.http.server.exceptions.response.JsonErrorResponseBodyProvider;
import jakarta.inject.Singleton;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * Errors Micronaut raises itself (security rejections, unknown routes, binding and validation failures) get the same
 * {@code {"message": "..."}} body as {@link CredrosterException}, instead of Micronaut's HATEOAS {@code JsonError} with
 * its {@code _links} and {@code _embedded} fields (which {@code serde.serialization.inclusion: ALWAYS} also fills with
 * nulls).
 */
@Singleton
@Replaces(JsonErrorResponseBodyProvider.class)
public class MessageErrorResponseBodyProvider implements JsonErrorResponseBodyProvider<Map<String, String>> {

    @Override
    public Map<String, String> body(ErrorContext errorContext, HttpResponse<?> response) {
        String message = errorContext.hasErrors()
                ? errorContext.getErrors().stream().map(Error::getMessage).collect(Collectors.joining("; "))
                : response.reason();
        return Map.of("message", message);
    }
}
