package dev.credroster.session;

import io.micronaut.context.annotation.Value;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.http.cookie.SameSite;
import io.micronaut.session.http.HttpSessionConfiguration;
import jakarta.inject.Singleton;

import java.time.Duration;

/**
 * Sets the SESSION cookie's flags from Credroster's own settings. It is always HttpOnly (Micronaut's default) and
 * {@code SameSite=Lax}. It is {@code Secure} when {@code credroster.public-url} is https, since behind a TLS-terminating
 * proxy the request itself arrives over plain http. Its max age is the session's absolute lifetime, so the browser
 * drops it when the server would refuse it anyway.
 */
@Singleton
public class SessionCookieSettings implements BeanCreatedEventListener<HttpSessionConfiguration> {

    private final boolean https;
    private final long seconds;

    public SessionCookieSettings(@Value("${credroster.public-url:}") String publicUrl,
                                 @Value("${credroster.session.seconds:28800}") long seconds) {
        this.https = publicUrl.startsWith("https://");
        this.seconds = seconds;
    }

    @Override
    public HttpSessionConfiguration onCreated(BeanCreatedEvent<HttpSessionConfiguration> event) {
        HttpSessionConfiguration config = event.getBean();
        if (https) {
            config.setCookieSecure(true);
        }
        if (config.getCookieSameSite().isEmpty()) {
            config.setCookieSameSite(SameSite.Lax);
        }
        config.setCookieMaxAge(Duration.ofSeconds(seconds));
        return config;
    }
}
