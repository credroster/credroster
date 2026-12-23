package dev.credroster.support;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** A local stand-in for GitHub's {@code GET /user}: each known token belongs to a login and has no scopes. */
public class FakeGitHub implements AutoCloseable {

    private final HttpServer server;
    private final Map<String, String> logins = new ConcurrentHashMap<>();
    private final java.util.Set<String> fineGrained = ConcurrentHashMap.newKeySet();
    private final java.util.Set<String> revoked = ConcurrentHashMap.newKeySet();
    private final Map<String, String> scopes = new ConcurrentHashMap<>();

    public FakeGitHub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/user", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            String login = auth == null ? null : logins.get(auth.replace("Bearer ", ""));
            byte[] body = (login == null ? "{\"message\":\"Bad credentials\"}" : "{\"login\":\"" + login + "\"}")
                    .getBytes(StandardCharsets.UTF_8);
            // Classic tokens report their scopes; fine-grained ones do not send the header at all.
            if (login != null && !fineGrained.contains(auth.replace("Bearer ", ""))) {
                exchange.getResponseHeaders().add("X-OAuth-Scopes",
                        scopes.getOrDefault(auth.replace("Bearer ", ""), ""));
            }
            exchange.sendResponseHeaders(login == null ? 401 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        // GitHub's credential revocation API: takes tokens, answers 202, and they stop working.
        server.createContext("/credentials/revoke", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"([^\"]+)\"").matcher(body);
            while (m.find()) {
                if (!m.group(1).equals("credentials")) {
                    revoked.add(m.group(1));
                    logins.remove(m.group(1));
                }
            }
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        server.start();
    }

    /** Tokens GitHub was asked to revoke. */
    public java.util.Set<String> revoked() {
        return revoked;
    }

    /** The base URL to configure on the github source. */
    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void token(String token, String login) {
        logins.put(token, login);
    }

    /** A classic token with these scopes; call again to change them, as someone editing the token at GitHub would. */
    public void token(String token, String login, String... granted) {
        logins.put(token, login);
        scopes.put(token, String.join(", ", granted));
    }

    /** A fine-grained token: it works, but GitHub does not say what it may do. */
    public void fineGrainedToken(String token, String login) {
        logins.put(token, login);
        fineGrained.add(token);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
