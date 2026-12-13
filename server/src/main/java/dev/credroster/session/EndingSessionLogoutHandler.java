package dev.credroster.session;

import io.micronaut.context.annotation.Replaces;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.security.config.RedirectConfiguration;
import io.micronaut.security.config.RedirectService;
import io.micronaut.security.session.SessionLogoutHandler;
import io.micronaut.session.Session;
import io.micronaut.session.http.HttpSessionFilter;
import jakarta.inject.Singleton;

/**
 * Ends the session on logout, on the server. Micronaut's {@link SessionLogoutHandler} only takes the sign-in out of
 * the session. Here the session is expired: the store deletes its row when the response is written, and the session
 * filter sends the browser an expired cookie.
 */
@Singleton
@Replaces(SessionLogoutHandler.class)
public class EndingSessionLogoutHandler extends SessionLogoutHandler {

    public EndingSessionLogoutHandler(RedirectConfiguration redirectConfiguration, RedirectService redirectService) {
        super(redirectConfiguration, redirectService);
    }

    @Override
    public MutableHttpResponse<?> logout(HttpRequest<?> request) {
        request.getAttributes().get(HttpSessionFilter.SESSION_ATTRIBUTE, Session.class).ifPresent(session -> {
            if (session instanceof StoredSession stored) {
                stored.expire();
            } else {
                session.setMaxInactiveInterval(java.time.Duration.ZERO);
            }
        });
        return super.logout(request);
    }
}
