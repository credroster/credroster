package dev.credroster.web.api;

import dev.credroster.org.Identities;
import dev.credroster.org.Identity;
import dev.credroster.org.MembershipService;
import dev.credroster.web.api.ApiDtos.Session;
import dev.credroster.web.api.ApiDtos.UserInfo;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Produces;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;

/** Who the visitor is. */
@Controller("/api")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_ANONYMOUS)
@ExecuteOn(TaskExecutors.BLOCKING)
public class SessionApiController {

    private final MembershipService membership;
    private final Identities identities;
    private final String oidcLoginPath;

    public SessionApiController(MembershipService membership, Identities identities,
                                @Value("${credroster.oidc-login-path:/oauth/login/oidc}") String oidcLoginPath) {
        this.membership = membership;
        this.identities = identities;
        this.oidcLoginPath = oidcLoginPath;
    }

    @Get("/session")
    public Session session(@Nullable Authentication authentication) {
        if (authentication == null) {
            return new Session(false, null, oidcLoginPath);
        }
        Identity identity = identities.require(authentication);
        membership.accountFor(identity);
        return new Session(true, new UserInfo(identity.name(), identity.email()), oidcLoginPath);
    }
}
