package dev.credroster.support;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A local stand-in for an OpenBao KV v2 mount that accepts one access token. */
public class FakeOpenBao implements AutoCloseable {

    private static final Pattern VALUE = Pattern.compile("\"value\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    private final HttpServer server;
    private final String token;
    private final Map<String, String> values = new ConcurrentHashMap<>();

    public FakeOpenBao(String token) throws IOException {
        this.token = token;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/", exchange -> {
            String path = exchange.getRequestURI().getPath().substring("/v1/".length());
            int status;
            String body = "";
            if (!token.equals(exchange.getRequestHeaders().getFirst("X-Vault-Token"))) {
                status = 403;
                body = "{\"errors\":[\"permission denied\"]}";
            } else {
                switch (exchange.getRequestMethod()) {
                    case "POST" -> {
                        String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                        Matcher m = VALUE.matcher(request);
                        if (m.find()) {
                            values.put(path.replaceFirst("^([^/]+)/data/", "$1/"), m.group(1));
                        }
                        status = 200;
                        body = "{}";
                    }
                    case "GET" -> {
                        String value = values.get(path.replaceFirst("^([^/]+)/data/", "$1/"));
                        status = value == null ? 404 : 200;
                        body = value == null ? "{\"errors\":[]}"
                                : "{\"data\":{\"data\":{\"value\":\"" + value + "\"}}}";
                    }
                    case "DELETE" -> {
                        values.remove(path.replaceFirst("^([^/]+)/metadata/", "$1/"));
                        status = 204;
                    }
                    default -> status = 405;
                }
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, status == 204 ? -1 : bytes.length);
            if (status != 204) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
    }

    public String uri() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** The stored value at {@code mount/path}, or null. */
    public String value(String mountAndPath) {
        return values.get(mountAndPath);
    }

    public int count() {
        return values.size();
    }

    public String token() {
        return token;
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
