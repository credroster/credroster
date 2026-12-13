package dev.credroster.source;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.MediaType;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientException;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import jakarta.inject.Singleton;

import java.net.URI;
import java.util.Map;
import java.util.Optional;

/**
 * Outbound GET for adapters. Applies the URL guard and turns every outcome into a {@link Result}. Every request carries
 * a {@code User-Agent}: some sources, GitHub among them, refuse requests without one (GitHub answers 403).
 */
@Singleton
public class SourceHttp {

    static final String USER_AGENT = "Credroster";

    private final HttpClient client;
    private final OutboundUrlGuard guard;

    public SourceHttp(@Client HttpClient client, OutboundUrlGuard guard) {
        this.client = client;
        this.guard = guard;
    }

    public record Result(int status, Map<String, String> headers, String body) {
        public Optional<String> header(String name) {
            return Optional.ofNullable(headers.get(name.toLowerCase()));
        }
    }

    /** Returns empty when the source cannot be reached or the URL is not allowed. */
    public Optional<Result> get(String url, Map<String, String> headers) {
        return send("GET", url, headers, null);
    }

    /**
     * Any method, with an optional JSON body. Returns empty when the source cannot be reached or the URL is not
     * allowed; any answer, including errors, is a {@link Result}.
     */
    public Optional<Result> send(String method, String url, Map<String, String> headers, @Nullable String jsonBody) {
        try {
            URI uri = guard.check(url);
            MutableHttpRequest<Object> request = HttpRequest.create(HttpMethod.parse(method.toUpperCase()),
                    uri.toString());
            if (jsonBody != null) {
                request.body(jsonBody);
                request.contentType(MediaType.APPLICATION_JSON_TYPE);
            }
            if (headers.keySet().stream().noneMatch("User-Agent"::equalsIgnoreCase)) {
                request = request.header("User-Agent", USER_AGENT);
            }
            for (Map.Entry<String, String> h : headers.entrySet()) {
                request = request.header(h.getKey(), h.getValue());
            }
            try {
                HttpResponse<String> response = client.toBlocking().exchange(request, String.class);
                return Optional.of(toResult(response));
            } catch (HttpClientResponseException e) {
                return Optional.of(toResult(e.getResponse()));
            }
        } catch (HttpClientException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Result toResult(HttpResponse<?> response) {
        Map<String, String> headers = new java.util.HashMap<>();
        for (String name : response.getHeaders().names()) {
            String value = response.getHeaders().get(name);
            if (value != null) {
                headers.put(name.toLowerCase(), value);
            }
        }
        Optional<?> present = response.getBody();
        Object body = present.isPresent() ? present.get() : "";
        return new Result(response.code(), headers, body.toString());
    }
}
