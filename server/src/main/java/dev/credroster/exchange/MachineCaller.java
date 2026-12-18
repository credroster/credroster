package dev.credroster.exchange;

import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationUser;
import io.micronaut.core.annotation.Nullable;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Who is calling the machine API, however they proved it: an application with an exchange token, a workload with its
 * platform's OIDC token, or a person's CLI signed in with the browser. Either way the call acts as {@code user}, may
 * read {@code specIds}, and is attributed to {@code application} in the audit log; exactly one of
 * {@code exchangeTokenId}, {@code workloadTrustId} and {@code cliSessionId} says which kind of caller it is.
 * A person's CLI session also reads the shared credentials of the teams in {@code teams} (team id to key), and
 * {@code specIds} then covers those too.
 */
public record MachineCaller(Organization organization, OrganizationUser user, Set<UUID> specIds, String application,
                            @Nullable UUID exchangeTokenId, @Nullable UUID workloadTrustId,
                            @Nullable UUID cliSessionId, Map<UUID, String> teams) {

    public MachineCaller {
        teams = teams == null ? Map.of() : Map.copyOf(teams);
    }

    public MachineCaller(Organization organization, OrganizationUser user, Set<UUID> specIds, String application,
                         @Nullable UUID exchangeTokenId, @Nullable UUID workloadTrustId, @Nullable UUID cliSessionId) {
        this(organization, user, specIds, application, exchangeTokenId, workloadTrustId, cliSessionId, Map.of());
    }

    /** A person's own CLI session: it reads whatever the person holds, so {@code specIds} is what they hold now. */
    public boolean isPerson() {
        return cliSessionId != null;
    }
}
