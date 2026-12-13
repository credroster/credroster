package dev.credroster.audit.stream;

import dev.credroster.audit.AuditRecord;
import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.zip.GZIPOutputStream;

/**
 * POSTs a batch as JSON lines ({@code application/x-ndjson}), one record per line, with the configured header (for
 * example {@code Authorization: Splunk <token>}). A 2xx answer is success. The URL goes through the outbound guard on
 * every send, as source calls do.
 */
@Singleton
class HttpStreamSender implements StreamSender {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    private final OutboundUrlGuard guard;

    HttpStreamSender(OutboundUrlGuard guard) {
        this.guard = guard;
    }

    @Override
    public void send(StreamSettings settings, @Nullable String headerValue, List<AuditRecord> records,
                     List<String> lines) throws StreamException {
        URI uri;
        try {
            uri = guard.check(settings.url());
        } catch (IllegalArgumentException e) {
            throw new StreamException("URL: " + e.getMessage());
        }
        byte[] body = (String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8);
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/x-ndjson");
        if (settings.gzip()) {
            body = gzip(body);
            request.header("Content-Encoding", "gzip");
        }
        if (settings.headerName() != null && headerValue != null) {
            request.header(settings.headerName(), headerValue);
        }
        HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT)
                .sslContext(Tls.context(settings.caPem())).followRedirects(HttpClient.Redirect.NEVER).build();
        try {
            HttpResponse<String> response = client.send(request.POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                String text = response.body() == null ? "" : response.body().replaceAll("\\s+", " ").trim();
                throw new StreamException("the receiver answered " + response.statusCode()
                        + (text.isEmpty() ? "" : ": " + (text.length() > 200 ? text.substring(0, 200) + "…" : text)));
            }
        } catch (IOException e) {
            throw new StreamException("could not reach " + uri.getHost() + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StreamException("interrupted", e);
        } finally {
            client.close();
        }
    }

    private static byte[] gzip(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(data);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }
}
