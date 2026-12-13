package dev.credroster.support;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A local stand-in for Gitea's {@code GET /api/v1/user}, behaving as a real Gitea 1.22 does (checked against one): a
 * token with {@code read:user} (or {@code all}) gets its user, a valid token without it gets a 403 that names the scope,
 * and an unknown token gets a 401. Tokens are accepted as {@code Authorization: token <t>} or {@code Bearer <t>}. There
 * is no endpoint for a token to read its own scopes or to revoke itself.
 */
public class FakeGitea implements AutoCloseable {

    private record Token(long id, String login, Set<String> scopes) {
    }

    private final HttpServer server;
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();

    public FakeGitea() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/user", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " " + auth);
            String value = auth == null ? "" : auth.replaceFirst("^(token|Bearer) ", "");
            Token token = tokens.get(value);
            int status;
            String body;
            if (token == null) {
                status = 401;
                body = "{\"message\":\"user does not exist [uid: 0, name: ]\"}";
            } else if (token.scopes().contains("all") || token.scopes().contains("read:user")) {
                status = 200;
                body = "{\"id\":" + token.id() + ",\"login\":\"" + token.login() + "\"}";
            } else {
                status = 403;
                body = "{\"message\":\"token does not have at least one of required scope(s): [read:user]\"}";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    /** A token that works, belonging to user {@code id}/{@code login}, with these scopes (e.g. {@code all}). */
    public void token(String token, long id, String login, String... scopes) {
        tokens.put(token, new Token(id, login, Set.of(scopes)));
    }

    /** The token is deleted in Gitea: from now on it gets a 401. */
    public void delete(String token) {
        tokens.remove(token);
    }

    /** What was asked of this server: method, path and the Authorization header. */
    public List<String> requests() {
        return requests;
    }

    /** The base URL to configure on the gitea source: the instance's address (the API root is added). */
    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
