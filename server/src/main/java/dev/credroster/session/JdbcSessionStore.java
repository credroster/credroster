package dev.credroster.session;

import dev.credroster.org.Identity;
import io.micronaut.context.annotation.Replaces;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.filters.SecurityFilter;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.session.InMemorySessionStore;
import io.micronaut.session.SessionStore;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * Keeps browser sessions in Postgres ({@code browser_session}), so a session can be ended on the server (logout,
 * deactivation) and every instance sees the same sessions.
 *
 * <ul>
 *   <li>The browser holds a random 256-bit id. Only its SHA-256 hash is stored.</li>
 *   <li>A session ends at {@code credroster.session.seconds} after it began (absolute) or after
 *       {@code credroster.session.idle-seconds} without a request, whichever is first. An ended session is deleted when
 *       it is next presented, and by {@link BrowserSessionPurgeHandler}.</li>
 *   <li>The signed-in {@link Authentication} (name, roles, the identity provider's claims) is stored as JSON. Other
 *       attributes are stored when they are plain JSON values and dropped with a warning otherwise.</li>
 *   <li>The last-seen time is written at most once a minute, so page loads do not each cost a write.</li>
 * </ul>
 *
 * <p>Database calls run on the blocking pool; the session filter waits on the returned futures.
 */
@Singleton
@Replaces(InMemorySessionStore.class)
public class JdbcSessionStore implements SessionStore<StoredSession> {

    private static final Logger LOG = LoggerFactory.getLogger(JdbcSessionStore.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration TOUCH_EVERY = Duration.ofMinutes(1);
    private static final String AUTH = "auth";
    private static final String VALUES = "values";

    private final BrowserSessionRepository sessions;
    private final ObjectMapper json;
    private final Clock clock;
    private final ExecutorService blocking;
    private final Duration maxAge;
    private final Duration idle;

    public JdbcSessionStore(BrowserSessionRepository sessions, ObjectMapper json, Clock clock,
                            @Named(TaskExecutors.BLOCKING) ExecutorService blocking,
                            @Value("${credroster.session.seconds:28800}") long seconds,
                            @Value("${credroster.session.idle-seconds:3600}") long idleSeconds) {
        if (seconds <= 0 || idleSeconds <= 0) {
            throw new IllegalStateException("credroster.session.seconds and credroster.session.idle-seconds must be positive");
        }
        this.sessions = sessions;
        this.json = json;
        this.clock = clock;
        this.blocking = blocking;
        this.maxAge = Duration.ofSeconds(seconds);
        this.idle = Duration.ofSeconds(idleSeconds);
    }

    public Duration maxAge() {
        return maxAge;
    }

    public Duration idle() {
        return idle;
    }

    @Override
    public StoredSession newSession() {
        Instant now = clock.instant();
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        StoredSession session = new StoredSession(id, now, now.plus(maxAge), idle);
        session.setLastAccessedTime(now);
        return session;
    }

    @Override
    public CompletableFuture<Optional<StoredSession>> findSession(String id) {
        return CompletableFuture.supplyAsync(() -> find(id), blocking);
    }

    @Override
    public CompletableFuture<Boolean> deleteSession(String id) {
        return CompletableFuture.supplyAsync(() -> delete(id), blocking);
    }

    @Override
    public CompletableFuture<StoredSession> save(StoredSession session) {
        return CompletableFuture.supplyAsync(() -> store(session), blocking);
    }

    /** Ends every session of this email at once. Returns how many there were. */
    public long revokeAll(String email) {
        return sessions.deleteByEmail(Identity.normalize(email));
    }

    /** Deletes the sessions that have ended. Returns how many. */
    public long purgeExpired() {
        Instant now = clock.instant();
        return sessions.deleteExpired(now, now.minus(idle));
    }

    Optional<StoredSession> find(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        String hash = hash(id);
        Optional<BrowserSession> row = sessions.findById(hash);
        if (row.isEmpty()) {
            return Optional.empty();
        }
        BrowserSession stored = row.get();
        Instant now = clock.instant();
        if (!stored.expiresAt().isAfter(now) || !stored.lastSeenAt().plus(idle).isAfter(now)) {
            sessions.deleteById(hash);
            return Optional.empty();
        }
        StoredSession session = new StoredSession(id, stored.createdAt(), stored.expiresAt(), idle);
        try {
            restore(session, stored.attributes());
        } catch (IOException | RuntimeException e) {
            LOG.warn("a stored browser session could not be read and was ended: {}", e.getMessage());
            sessions.deleteById(hash);
            return Optional.empty();
        }
        session.saved();
        if (stored.lastSeenAt().plus(TOUCH_EVERY).isBefore(now)) {
            sessions.touch(hash, now);
        }
        session.setLastAccessedTime(now);
        return Optional.of(session);
    }

    private boolean delete(String id) {
        String hash = hash(id);
        boolean existed = sessions.existsById(hash);
        sessions.deleteById(hash);
        return existed;
    }

    private StoredSession store(StoredSession session) {
        String hash = hash(session.getId());
        if (session.isExpired()) {
            sessions.deleteById(hash);
            return session;
        }
        Instant now = clock.instant();
        String attributes;
        try {
            attributes = json.writeValueAsString(serialize(session));
        } catch (IOException e) {
            throw new IllegalStateException("could not store the browser session", e);
        }
        String email = email(session).orElse(null);
        BrowserSession row = new BrowserSession(hash, email, attributes, session.getCreationTime(), now,
                session.expiresAt());
        if (sessions.existsById(hash)) {
            sessions.update(row);
        } else {
            sessions.save(row);
        }
        session.saved();
        session.setLastAccessedTime(now);
        return session;
    }

    // ---- the attributes as JSON ----

    private Map<String, Object> serialize(StoredSession session) {
        Map<String, Object> values = new LinkedHashMap<>();
        Map<String, Object> out = new LinkedHashMap<>();
        for (String name : session.names()) {
            Object value = session.get(name).orElse(null);
            if (SecurityFilter.AUTHENTICATION.toString().equals(name) && value instanceof Authentication auth) {
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("name", auth.getName());
                a.put("roles", new ArrayList<>(auth.getRoles()));
                a.put("attributes", plain(auth.getAttributes(), true));
                out.put(AUTH, a);
            } else if (isPlain(value)) {
                values.put(name, plain(value, false));
            } else {
                LOG.warn("browser session attribute '{}' ({}) is not plain JSON and is not kept", name,
                        value == null ? "null" : value.getClass().getName());
            }
        }
        out.put(VALUES, values);
        return out;
    }

    @SuppressWarnings("unchecked")
    private void restore(StoredSession session, String attributes) throws IOException {
        Map<String, Object> in = json.readValue(attributes, Map.class);
        if (in.get(AUTH) instanceof Map<?, ?> a) {
            Object roles = a.get("roles");
            Object attrs = a.get("attributes");
            session.restore(SecurityFilter.AUTHENTICATION.toString(), Authentication.build(String.valueOf(a.get("name")),
                    roles instanceof Collection<?> r ? r.stream().map(String::valueOf).toList() : List.of(),
                    attrs instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of()));
        }
        if (in.get(VALUES) instanceof Map<?, ?> values) {
            values.forEach((k, v) -> session.restore(String.valueOf(k), v));
        }
    }

    private static Optional<String> email(StoredSession session) {
        return session.get(SecurityFilter.AUTHENTICATION).filter(Authentication.class::isInstance)
                .map(a -> ((Authentication) a).getAttributes().get("email"))
                .map(String::valueOf).filter(Identity::isEmail).map(Identity::normalize);
    }

    private static boolean isPlain(@Nullable Object value) {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
            return true;
        }
        if (value instanceof Map<?, ?> map) {
            return map.keySet().stream().allMatch(String.class::isInstance) && map.values().stream()
                    .allMatch(JdbcSessionStore::isPlain);
        }
        return value instanceof Collection<?> c && c.stream().allMatch(JdbcSessionStore::isPlain);
    }

    /**
     * A copy made of JSON values only. Identity provider claims may hold dates; those become epoch seconds, and any
     * other type its text, when {@code lenient}.
     */
    private static Object plain(@Nullable Object value, boolean lenient) {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put(String.valueOf(k), plain(v, lenient)));
            return copy;
        }
        if (value instanceof Collection<?> c) {
            return c.stream().map(v -> plain(v, lenient)).toList();
        }
        if (value instanceof Date d) {
            return d.toInstant().getEpochSecond();
        }
        if (value instanceof Instant i) {
            return i.getEpochSecond();
        }
        if (lenient || value instanceof TemporalAccessor) {
            return value.toString();
        }
        throw new IllegalArgumentException("not plain JSON: " + value.getClass().getName());
    }

    static String hash(String id) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(id.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
