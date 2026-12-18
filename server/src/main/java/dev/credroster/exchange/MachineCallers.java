package dev.credroster.exchange;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.credential.CredentialService;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.TeamRoles;
import dev.credroster.team.Team;
import dev.credroster.team.TeamMembership;
import dev.credroster.team.TeamService;
import dev.credroster.workload.WorkloadIdentityService;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.security.authentication.Authentication;
import jakarta.inject.Singleton;

import java.text.ParseException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Rebuilds the {@link MachineCaller} for a machine-API request from the {@link Authentication} that
 * {@link MachineAuthenticationFetcher} put on it. For an exchange token the caller is fully determined by the
 * authentication. For a workload token, authorization (matching the verified claims to one trust policy, with the
 * {@code ?policy=} selector) happens here — so a valid token that matches no policy is a 403, not a 401.
 */
@Singleton
public class MachineCallers {

    private final OrganizationService organizations;
    private final WorkloadIdentityService workloads;
    private final CredentialService credentials;
    private final AuditService audit;
    private final CliSessionService cliSessions;
    private final TeamMembership teamMembership;
    private final TeamService teams;

    public MachineCallers(OrganizationService organizations, WorkloadIdentityService workloads,
                          CredentialService credentials, AuditService audit, CliSessionService cliSessions,
                          TeamMembership teamMembership, TeamService teams) {
        this.cliSessions = cliSessions;
        this.teamMembership = teamMembership;
        this.teams = teams;
        this.organizations = organizations;
        this.workloads = workloads;
        this.credentials = credentials;
        this.audit = audit;
    }

    public MachineCaller resolve(Authentication authentication, HttpRequest<?> request) {
        Map<String, Object> attributes = authentication.getAttributes();
        Organization org = organizations.get(UUID.fromString(String.valueOf(attributes.get("orgId"))));
        if ("exchange".equals(attributes.get("kind"))) {
            OrganizationUser user = organizations.user(org.id(),
                    UUID.fromString(String.valueOf(attributes.get("userId"))));
            return new MachineCaller(org, user, specIds(attributes.get("specIds")),
                    String.valueOf(attributes.get("application")),
                    UUID.fromString(String.valueOf(attributes.get("exchangeTokenId"))), null, null);
        }
        if ("session".equals(attributes.get("kind"))) {
            // A person reads their own credentials and their teams' shared ones: no spec list to grant, just what they
            // and their teams hold an active value for.
            OrganizationUser user = organizations.user(org.id(),
                    UUID.fromString(String.valueOf(attributes.get("userId"))));
            UUID sessionId = UUID.fromString(String.valueOf(attributes.get("cliSessionId")));
            TeamRoles roles = teamMembership.roles(org.id(), user, cliSessions.teamClaims(sessionId));
            Set<UUID> specIds = new LinkedHashSet<>(credentials.heldSpecIds(org.id(), user.id()));
            Map<UUID, String> memberOf = new LinkedHashMap<>();
            for (UUID teamId : roles.member()) {
                teams.find(teamId).map(Team::key).ifPresent(key -> memberOf.put(teamId, key));
                specIds.addAll(credentials.heldSpecIds(org.id(), teamId));
            }
            return new MachineCaller(org, user, specIds, "cli: " + attributes.get("client"), null, null, sessionId,
                    memberOf);
        }
        JWTClaimsSet claims = parse(String.valueOf(attributes.get("token")));
        WorkloadIdentityService.Authorized ok;
        try {
            ok = workloads.authorize(org, claims, request.getParameters().get("policy"));
        } catch (CredrosterException e) {
            // The token is signed by a trusted issuer, so this is a real workload that no policy lets in.
            String who = "workload: " + claims.getIssuer() + " sub " + claims.getSubject();
            audit.record(AuditEvent.of(org.id(), AuditAction.CREDENTIAL_READ_REFUSED).with("application", who)
                    .with("via", "workload").with("reason", e.getMessage()).detail(who + ": " + e.getMessage()));
            throw e;
        }
        return new MachineCaller(org, ok.user(), ok.policy().specIdSet(),
                "workload: " + ok.policy().name(), null, ok.policy().id(), null);
    }

    private static Set<UUID> specIds(Object stored) {
        Set<UUID> ids = new LinkedHashSet<>();
        if (stored instanceof List<?> list) {
            list.forEach(id -> ids.add(UUID.fromString(String.valueOf(id))));
        }
        return ids;
    }

    private static JWTClaimsSet parse(String jwt) {
        try {
            // Already verified by the fetcher; this only reads the claims back, no signature check.
            return SignedJWT.parse(jwt).getJWTClaimsSet();
        } catch (ParseException e) {
            throw new CredrosterException(HttpStatus.UNAUTHORIZED, "invalid workload token");
        }
    }
}
