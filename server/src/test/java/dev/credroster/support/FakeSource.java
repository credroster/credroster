package dev.credroster.support;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** A local HTTP service whose probe endpoint accepts a configurable set of bearer tokens. */
public class FakeSource implements AutoCloseable {

    private final HttpServer server;
    private final Set<String> validTokens = ConcurrentHashMap.newKeySet();
    private final java.util.List<String> received = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile boolean down;

    public FakeSource() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/probe", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (auth != null) {
                received.add(auth.replace("Bearer ", ""));
            }
            int status = down ? 503 : (auth != null && validTokens.contains(auth.replace("Bearer ", "")) ? 200 : 401);
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    public String probeUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/probe";
    }

    public void accept(String token) {
        validTokens.add(token);
    }

    public void reject(String token) {
        validTokens.remove(token);
    }

    /** Every token this service was sent, in order: to check what reached it, and what never did. */
    public java.util.List<String> received() {
        return java.util.List.copyOf(received);
    }

    public void goDown(boolean value) {
        down = value;
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
