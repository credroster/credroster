package dev.credroster.web;

import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.swagger.v3.oas.annotations.Hidden;

/**
 * Serves the single-page app for its routes ({@code /tokens}, {@code /cli-login}, {@code /teams/**}, {@code /admin/**}).
 * The document is public; every piece of data it shows comes from the JSON API, which enforces sign-in and membership.
 * "/" is served by {@link RootController}.
 */
@Hidden
@Controller
@Secured(SecurityRule.IS_ANONYMOUS)
public class SpaController {

    private final SpaPage page;

    public SpaController(SpaPage page) {
        this.page = page;
    }

    @Get(uri = "/tokens", produces = "text/html")
    public HttpResponse<String> tokens() {
        return page.response();
    }

    /** Where {@code credroster login} sends the person to approve the CLI. */
    @Get(uri = "/cli-login", produces = "text/html")
    public HttpResponse<String> cliLogin() {
        return page.response();
    }

    @Get(uri = "/teams", produces = "text/html")
    public HttpResponse<String> teams() {
        return page.response();
    }

    @Get(uri = "/teams/{+path}", produces = "text/html")
    public HttpResponse<String> team(String path) {
        return page.response();
    }

    @Get(uri = "/admin/{+path}", produces = "text/html")
    public HttpResponse<String> admin(String path) {
        return page.response();
    }
}
