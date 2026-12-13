package dev.credroster.session;

import io.micronaut.context.annotation.Replaces;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.config.RedirectConfiguration;
import io.micronaut.security.config.RedirectService;
import io.micronaut.security.errors.PriorToLoginPersistence;
import io.micronaut.security.session.SessionLoginHandler;
import io.micronaut.security.session.SessionPopulator;
import io.micronaut.session.Session;
import io.micronaut.session.SessionStore;
import io.micronaut.session.http.HttpSessionFilter;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.Optional;

/**
 * Signs a person in with a new session id, always. Micronaut's {@link SessionLoginHandler} puts the sign-in into the
 * session the browser already had, so an id planted in the browser before sign-in (session fixation) would become a
 * signed-in session the planter also holds. Here any earlier session is deleted and forgotten first, so the handler
 * creates a fresh one.
 */
@Singleton
@Replaces(SessionLoginHandler.class)
public class FreshSessionLoginHandler extends SessionLoginHandler {

    public FreshSessionLoginHandler(RedirectConfiguration redirectConfiguration, SessionStore<Session> sessionStore,
                                    @Nullable PriorToLoginPersistence<HttpRequest<?>, MutableHttpResponse<?>> prior,
                                    RedirectService redirectService,
                                    List<SessionPopulator<HttpRequest<?>>> sessionPopulators) {
        super(redirectConfiguration, sessionStore, prior, redirectService, sessionPopulators);
    }

    @Override
    public MutableHttpResponse<?> loginSuccess(Authentication authentication, HttpRequest<?> request) {
        Optional<Session> earlier = request.getAttributes().get(HttpSessionFilter.SESSION_ATTRIBUTE, Session.class);
        if (earlier.isPresent()) {
            request.getAttributes().remove(HttpSessionFilter.SESSION_ATTRIBUTE);
            sessionStore.deleteSession(earlier.get().getId()); // not awaited: the old id is forgotten either way
        }
        return super.loginSuccess(authentication, request);
    }
}
