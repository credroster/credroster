package dev.credroster.source;

import com.sun.net.httpserver.HttpServer;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** GitHub refuses requests without a User-Agent with a 403, so every source request must carry one. */
@MicronautTest(transactional = false)
class SourceHttpTest {

    @Inject SourceHttp http;

    private String userAgentSent(Map<String, String> headers) throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            seen.set(exchange.getRequestHeaders().getFirst("User-Agent"));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        try {
            http.get("http://127.0.0.1:" + server.getAddress().getPort() + "/", headers);
        } finally {
            server.stop(0);
        }
        return seen.get();
    }

    @Test
    void sendsAUserAgent() throws Exception {
        assertEquals("Credroster", userAgentSent(Map.of()));
    }

    @Test
    void anAdapterMayChooseItsOwn() throws Exception {
        assertEquals("special", userAgentSent(Map.of("user-agent", "special")));
    }
}
