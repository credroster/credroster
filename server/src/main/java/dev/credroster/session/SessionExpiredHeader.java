package dev.credroster.session;

import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.ResponseFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.http.filter.ServerFilterPhase;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.filters.SecurityFilter;
import io.micronaut.session.Session;
import io.micronaut.session.http.HttpSessionConfiguration;
import io.micronaut.session.http.HttpSessionFilter;

/**
 * Tells the web app that a 401 is a session that ended, not someone who was never signed in: when the browser still
 * sends a SESSION cookie but it names no live session (it ended by idle time, its absolute limit, or was ended on the
 * server), the 401 carries {@value #HEADER}{@code : true}. The web app then explains that the session expired. After a
 * logout the cookie is gone, so the person simply sees that they are signed out.
 */
@ServerFilter("/api/**")
public class SessionExpiredHeader implements Ordered {

    public static final String HEADER = "X-Session-Expired";

    private final HttpSessionConfiguration config;

    public SessionExpiredHeader(HttpSessionConfiguration config) {
        this.config = config;
    }

    /** Runs before security, so it also sees the 401 that security answers with. */
    @Override
    public int getOrder() {
        return ServerFilterPhase.SESSION.after();
    }

    @ResponseFilter
    public void mark(HttpRequest<?> request, MutableHttpResponse<?> response) {
        if (response.code() != HttpStatus.UNAUTHORIZED.getCode()) {
            return;
        }
        if (request.getCookies().findCookie(config.getCookieName()).isEmpty() || signedIn(request)) {
            return;
        }
        response.getHeaders().add(HEADER, "true");
    }

    private static boolean signedIn(HttpRequest<?> request) {
        return request.getAttribute(HttpSessionFilter.SESSION_ATTRIBUTE, Session.class)
                .flatMap(s -> s.get(SecurityFilter.AUTHENTICATION, Authentication.class)).isPresent();
    }
}
