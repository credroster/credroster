package dev.credroster.exchange;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialService;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.serde.annotation.Serdeable;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * How applications and workloads read credentials. Authenticated through Micronaut Security by
 * {@link MachineAuthenticationFetcher} (an exchange token or a workload's OIDC token) and guarded by
 * {@code @Secured(MACHINE)}; {@link MachineCallers} turns the request's {@link Authentication} into the acting caller,
 * which for a workload token is where the trust-policy match (and its 403) happens.
 *
 * <p>A person's CLI session also reads their teams' shared credentials. For a spec, their own value comes first; with
 * none, the one team that holds one; several teams and no own value is a 409 until {@code ?team=<key>} picks one.
 */
@Tag(name = "Credentials")
@Controller("/api/v1/credentials")
@Secured(MachineAuthenticationFetcher.ROLE)
@ExecuteOn(TaskExecutors.BLOCKING)
public class MachineApiController {

    private final CredentialService credentials;
    private final CredentialSpecService specs;
    private final AuditService audit;
    private final MachineCallers callers;

    public MachineApiController(CredentialService credentials, CredentialSpecService specs, AuditService audit,
                                MachineCallers callers) {
        this.credentials = credentials;
        this.specs = specs;
        this.audit = audit;
        this.callers = callers;
    }

    /**
     * {@code owner} and {@code teams} are for a person's CLI session: {@code owner} is {@code self} for their own
     * value, a team's key for the one team's value served, and null when several teams hold one; {@code teams} lists
     * the keys of the teams that hold one. Both are empty for applications and workloads.
     */
    @Serdeable
    public record SpecSummary(String specId, String key, String name, String source, boolean available,
                              @Nullable String owner, List<String> teams) {
    }

    /** {@code owner}: {@code self} or the team's key for a person's CLI session; null for applications and workloads. */
    @Serdeable
    public record CredentialValue(String specId, String specKey, String specName, String value, String verification,
                                  Instant expiry, @Nullable String owner) {
    }

    @Operation(summary = "List the specs this token may read and whether a credential is available for each")
    @Get
    public List<SpecSummary> list(HttpRequest<?> request, Authentication authentication) {
        MachineCaller auth = callers.resolve(authentication, request);
        if (!auth.isPerson()) {
            noTeamSelector(request);
            return auth.specIds().stream().map(id -> specs.get(auth.organization().id(), id))
                    .sorted(java.util.Comparator.comparing(CredentialSpec::name))
                    .map(spec -> new SpecSummary(spec.id().toString(), spec.key(), spec.name(), spec.source(),
                            credentials.serve(auth.organization(), auth.user().id(), spec.id()).isPresent(), null,
                            List.of()))
                    .toList();
        }
        // A person's list is what they and their teams hold, so each one is available without reading it.
        java.util.Set<UUID> own = credentials.heldSpecIds(auth.organization().id(), auth.user().id());
        Map<UUID, java.util.Set<UUID>> byTeam = new java.util.LinkedHashMap<>();
        auth.teams().keySet().forEach(t -> byTeam.put(t, credentials.heldSpecIds(auth.organization().id(), t)));
        String teamKey = request.getParameters().get("team");
        UUID only = teamKey == null ? null : memberTeam(auth, teamKey, "the list");
        List<SpecSummary> out = new ArrayList<>();
        for (UUID id : auth.specIds()) {
            CredentialSpec spec = specs.get(auth.organization().id(), id);
            List<String> holders = byTeam.entrySet().stream().filter(e -> e.getValue().contains(id))
                    .map(e -> auth.teams().get(e.getKey())).sorted().toList();
            String owner;
            if (only != null) {
                if (!byTeam.get(only).contains(id)) {
                    continue;
                }
                owner = auth.teams().get(only);
            } else if (own.contains(id)) {
                owner = "self";
            } else {
                owner = holders.size() == 1 ? holders.getFirst() : null;
            }
            out.add(new SpecSummary(spec.id().toString(), spec.key(), spec.name(), spec.source(), true, owner,
                    holders));
        }
        out.sort(java.util.Comparator.comparing(SpecSummary::name));
        return out;
    }

    @Operation(summary = "Read the current credential for a spec, by its key (or id)")
    @Get("/{spec}")
    public HttpResponse<CredentialValue> read(HttpRequest<?> request, Authentication authentication, String spec) {
        MachineCaller auth = callers.resolve(authentication, request);
        // A key that names no spec answers like a spec the token does not cover, so a token cannot probe which keys
        // exist beyond its own.
        Optional<CredentialSpec> found = resolve(auth, spec);
        if (auth.isPerson() && found.isPresent() && !auth.specIds().contains(found.get().id())) {
            // A person may read any spec they hold a value for; one they hold none for is "not found", as in the app.
            throw CredrosterException.notFound("active credential for " + found.get().name());
        }
        Optional<CredentialSpec> allowed = found.filter(s -> auth.specIds().contains(s.id()));
        if (allowed.isEmpty()) {
            refused(auth, spec, "not one of the token's specs");
            throw CredrosterException.forbidden("this token may not read that credential spec");
        }
        CredentialSpec resolved = allowed.get();
        if (!auth.isPerson()) {
            noTeamSelector(request);
        }
        UUID ownerId = auth.isPerson() ? owner(auth, request, resolved, spec) : auth.user().id();
        String teamKey = auth.teams().get(ownerId);
        CredentialService.ServedCredential served = credentials.serve(auth.organization(), ownerId, resolved.id())
                .orElseThrow(() -> CredrosterException.notFound("active credential for " + resolved.name()
                        + (teamKey == null ? "" : " held by the team " + teamKey)));
        Credential c = served.credential();
        if (auth.isPerson()) {
            audit.record(AuditEvent.of(auth.organization().id(), AuditAction.CREDENTIAL_READ)
                    .actor(auth.user().id()).subject(ownerId).target("credential", c.id())
                    .with("application", auth.application()).with("via", "session").with("team", teamKey)
                    .detail(auth.application() + (teamKey == null ? "" : " for the team " + teamKey)));
        } else if (auth.workloadTrustId() != null) {
            audit.record(AuditEvent.of(auth.organization().id(), AuditAction.CREDENTIAL_READ)
                    .subject(auth.user().id()).workload(auth.workloadTrustId()).target("credential", c.id())
                    .with("application", auth.application()).with("via", "workload").detail(auth.application()));
        } else {
            audit.record(AuditEvent.of(auth.organization().id(), AuditAction.CREDENTIAL_READ)
                    .subject(auth.user().id()).token(auth.exchangeTokenId()).target("credential", c.id())
                    .with("application", auth.application()).with("via", "token").detail(auth.application()));
        }
        return HttpResponse.ok(new CredentialValue(resolved.id().toString(), resolved.key(), resolved.name(),
                        served.value().reveal(), c.verification() == null ? null : c.verification().name(),
                        c.expiry(), auth.isPerson() ? (teamKey == null ? "self" : teamKey) : null))
                .header("Cache-Control", "no-store");
    }

    /**
     * Whose value a person's CLI session reads: the team {@code ?team=} names (they must be in it); else their own;
     * else the one team of theirs that holds one. Several teams and no own value is a 409 naming them.
     */
    private UUID owner(MachineCaller auth, HttpRequest<?> request, CredentialSpec resolved, String asked) {
        String teamKey = request.getParameters().get("team");
        if (teamKey != null) {
            return memberTeam(auth, teamKey, asked);
        }
        UUID orgId = auth.organization().id();
        if (credentials.heldSpecIds(orgId, auth.user().id()).contains(resolved.id())) {
            return auth.user().id();
        }
        List<Map.Entry<UUID, String>> holders = auth.teams().entrySet().stream()
                .filter(e -> credentials.heldSpecIds(orgId, e.getKey()).contains(resolved.id()))
                .sorted(Map.Entry.comparingByValue()).toList();
        if (holders.size() > 1) {
            throw CredrosterException.conflict("several of your teams hold " + resolved.key() + ": "
                    + String.join(", ", holders.stream().map(Map.Entry::getValue).toList())
                    + ". Choose one with ?team=<key> (--team in the CLI).");
        }
        if (holders.isEmpty()) {
            throw CredrosterException.notFound("active credential for " + resolved.name());
        }
        return holders.getFirst().getKey();
    }

    /** The team the person names with {@code ?team=}; 403 (audited) if they are not in it or it does not exist. */
    private UUID memberTeam(MachineCaller auth, String teamKey, String asked) {
        return auth.teams().entrySet().stream().filter(e -> e.getValue().equals(teamKey)).map(Map.Entry::getKey)
                .findFirst().orElseGet(() -> {
                    refused(auth, asked, "not in the team " + teamKey);
                    throw CredrosterException.forbidden("you are not in the team " + teamKey);
                });
    }

    private static void noTeamSelector(HttpRequest<?> request) {
        if (request.getParameters().get("team") != null) {
            throw CredrosterException.invalid("?team= is for a person's CLI session; this token reads as "
                    + "its own identity");
        }
    }

    private void refused(MachineCaller auth, String spec, String reason) {
        AuditEvent event = AuditEvent.of(auth.organization().id(), AuditAction.CREDENTIAL_READ_REFUSED)
                .subject(auth.user().id()).with("application", auth.application()).with("spec", spec)
                .with("reason", reason).detail(auth.application() + " asked for " + spec + ": " + reason);
        if (auth.workloadTrustId() != null) {
            event = event.workload(auth.workloadTrustId()).with("via", "workload");
        } else if (auth.exchangeTokenId() != null) {
            event = event.token(auth.exchangeTokenId()).with("via", "token");
        } else {
            event = event.actor(auth.user().id()).with("via", "session");
        }
        audit.record(event);
    }

    private Optional<CredentialSpec> resolve(MachineCaller auth, String spec) {
        Optional<UUID> id = parseUuid(spec);
        if (id.isPresent()) {
            return auth.specIds().contains(id.get())
                    ? Optional.of(specs.get(auth.organization().id(), id.get())) : Optional.empty();
        }
        return specs.findByKey(auth.organization().id(), spec);
    }

    private static Optional<UUID> parseUuid(String value) {
        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
