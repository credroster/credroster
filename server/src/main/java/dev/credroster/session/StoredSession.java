package dev.credroster.session;

import io.micronaut.core.convert.value.MutableConvertibleValues;
import io.micronaut.session.InMemorySession;

import java.time.Duration;
import java.time.Instant;

/**
 * A session held in Postgres by {@link JdbcSessionStore}. It is an {@link InMemorySession} while a request uses it,
 * and remembers whether anything was put in or taken out, so only a changed session is written back.
 */
public class StoredSession extends InMemorySession {

    private final Instant expiresAt;
    private boolean modified;

    StoredSession(String id, Instant creationTime, Instant expiresAt, Duration maxInactiveInterval) {
        super(id, creationTime, maxInactiveInterval);
        this.expiresAt = expiresAt;
    }

    /** The absolute end of the session, however active it is. */
    public Instant expiresAt() {
        return expiresAt;
    }

    /** Ends the session now: the store refuses to save it, and the cookie is cleared in the response. */
    public void expire() {
        setMaxInactiveInterval(Duration.ZERO);
        modified = true;
    }

    @Override
    public boolean isExpired() {
        return !expiresAt.isAfter(Instant.now()) || super.isExpired();
    }

    @Override
    public boolean isModified() {
        return isNew() || modified;
    }

    /** Restores an attribute read from the store, without marking the session changed. */
    void restore(String key, Object value) {
        attributeMap.put(key, value);
    }

    void saved() {
        setNew(false);
        modified = false;
    }

    @Override
    public MutableConvertibleValues<Object> put(CharSequence key, Object value) {
        modified = true;
        return super.put(key, value);
    }

    @Override
    public MutableConvertibleValues<Object> remove(CharSequence key) {
        modified = true;
        return super.remove(key);
    }

    @Override
    public MutableConvertibleValues<Object> clear() {
        modified = true;
        return super.clear();
    }
}
