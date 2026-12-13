package dev.credroster.web;

import io.micronaut.context.annotation.Value;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.swagger.v3.oas.annotations.Hidden;

import java.net.URI;

/** {@code /} is the app (the credentials page) and {@code /login/start} goes straight to the identity provider. */
@Hidden
@Controller
@Secured(SecurityRule.IS_ANONYMOUS)
public class RootController {

    private final SpaPage page;
    private final String oidcLoginPath;

    public RootController(SpaPage page, @Value("${credroster.oidc-login-path:/oauth/login/oidc}") String oidcLoginPath) {
        this.page = page;
        this.oidcLoginPath = oidcLoginPath;
    }

    @Get(uri = "/", produces = "text/html")
    public HttpResponse<String> index() {
        return page.response();
    }

    @Get(uri = "/login/start", produces = "text/html")
    public HttpResponse<?> start() {
        return HttpResponse.seeOther(URI.create(oidcLoginPath));
    }
}
