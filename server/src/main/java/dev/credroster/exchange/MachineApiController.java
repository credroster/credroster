package dev.credroster.exchange;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialService;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * How applications and workloads read credentials. Authenticated through Micronaut Security by
 * {@link MachineAuthenticationFetcher} (an exchange token or a workload's OIDC token) and guarded by
 * {@code @Secured(MACHINE)}; {@link MachineCallers} turns the request's {@link Authentication} into the acting caller,
 * which for a workload token is where the trust-policy match (and its 403) happens.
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

    @Serdeable
    public record SpecSummary(String specId, String key, String name, String source, boolean available) {
    }

    @Serdeable
    public record CredentialValue(String specId, String specKey, String specName, String value, String verification,
                                  Instant expiry) {
    }

    @Operation(summary = "List the specs this token may read and whether a credential is available for each")
    @Get
    public List<SpecSummary> list(HttpRequest<?> request, Authentication authentication) {
        MachineCaller auth = callers.resolve(authentication, request);
        return auth.specIds().stream().map(id -> specs.get(auth.organization().id(), id))
                .sorted(java.util.Comparator.comparing(CredentialSpec::name))
                .map(spec -> new SpecSummary(spec.id().toString(), spec.key(), spec.name(), spec.source(),
                        // A person's list is what they hold, so each one is available without reading it.
                        auth.isPerson()
                                || credentials.serve(auth.organization(), auth.user().id(), spec.id()).isPresent()))
                .toList();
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
        CredentialService.ServedCredential served = credentials.serve(auth.organization(), auth.user().id(),
                        resolved.id())
                .orElseThrow(() -> CredrosterException.notFound("active credential for " + resolved.name()));
        Credential c = served.credential();
        if (auth.isPerson()) {
            audit.record(AuditEvent.of(auth.organization().id(), AuditAction.CREDENTIAL_READ)
                    .actor(auth.user().id()).subject(auth.user().id()).target("credential", c.id())
                    .with("application", auth.application()).with("via", "session").detail(auth.application()));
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
                        c.expiry()))
                .header("Cache-Control", "no-store");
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
