package dev.credroster.support;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.cookie.Cookie;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;

import java.net.URI;

/** Test classpath only: signs a browser in as {@code email|role,role} without an identity provider. */
@Controller("/__login")
@Secured(SecurityRule.IS_ANONYMOUS)
public class TestLoginController {

    @Get(produces = "text/html")
    public HttpResponse<?> login(@QueryValue String user, @QueryValue @Nullable String next) {
        return HttpResponse.seeOther(URI.create(next == null || next.isBlank() ? "/" : next))
                .cookie(Cookie.of(TestAuthenticationFetcher.COOKIE, user).path("/").httpOnly(true));
    }
}
