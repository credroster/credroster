package dev.credroster.adminapi;

import dev.credroster.audit.AuditRetentionService;
import dev.credroster.audit.stream.AuditStreamService;
import dev.credroster.org.Principal;
import dev.credroster.web.api.AuditSettingsApiController;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.Put;
import io.micronaut.openapi.annotation.OpenAPIGroup;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.serde.annotation.Serdeable;
import io.swagger.v3.oas.annotations.tags.Tag;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Audit retention and audit streams over the versioned admin API, for Terraform. Streams are keyed by their natural
 * {@code name}: {@code PUT} creates or replaces, {@code DELETE} is idempotent. A stream's header value is accepted and
 * never returned; a {@code PUT} without it keeps the stored one. {@code DELETE /audit-settings} sets retention back to
 * forever.
 */
@Tag(name = "Admin API (v1)")
@OpenAPIGroup("admin-v1")
@Controller("/api/v1/admin")
@Secured(AdminApiKeyService.ROLE)
@ExecuteOn(TaskExecutors.BLOCKING)
@Produces(MediaType.APPLICATION_JSON)
public class V1AuditSettingsController {

    @Serdeable
    public record AuditSettingsView(@Nullable Integer retentionDays) {
    }

    @Serdeable
    public record AuditSettingsUpsert(@Nullable Integer retentionDays) {
    }

    /** The stream body: as the browser API's, without {@code name} (it is in the path). */
    @Serdeable
    public record StreamUpsert(String kind, @Nullable String url, @Nullable String headerName,
                               @Nullable String headerValue, @Nullable String preset, @Nullable Boolean gzip,
                               @Nullable String host, @Nullable Integer port, @Nullable String transport,
                               @Nullable String caPem, @Nullable List<String> actions, @Nullable String minSeverity,
                               @Nullable Boolean enabled, @Nullable Instant startFrom) {
    }

    private final AdminApiPrincipals principals;
    private final AuditRetentionService retention;
    private final AuditStreamService streams;

    public V1AuditSettingsController(AdminApiPrincipals principals, AuditRetentionService retention,
                                     AuditStreamService streams) {
        this.principals = principals;
        this.retention = retention;
        this.streams = streams;
    }

    @Get("/audit-settings")
    public AuditSettingsView settings(Authentication authentication) {
        return new AuditSettingsView(retention.view(principals.resolve(authentication)).retentionDays());
    }

    @Put("/audit-settings")
    public AuditSettingsView put(Authentication authentication, @Body AuditSettingsUpsert body) {
        return new AuditSettingsView(retention.save(principals.resolve(authentication), body.retentionDays())
                .retentionDays());
    }

    @Delete("/audit-settings")
    public HttpResponse<?> reset(Authentication authentication) {
        retention.save(principals.resolve(authentication), null);
        return HttpResponse.noContent();
    }

    @Get("/audit-streams")
    public List<AuditSettingsApiController.StreamDto> streams(Authentication authentication) {
        return streams.list(principals.resolve(authentication)).stream()
                .map(V1AuditSettingsController::toDto).toList();
    }

    @Get("/audit-streams/{name}")
    public AuditSettingsApiController.StreamDto stream(Authentication authentication, @PathVariable String name) {
        return streams.findByName(principals.resolve(authentication), name).map(V1AuditSettingsController::toDto)
                .orElseThrow(() -> dev.credroster.common.CredrosterException.notFound("audit stream"));
    }

    @Put("/audit-streams/{name}")
    public AuditSettingsApiController.StreamDto putStream(Authentication authentication, @PathVariable String name,
                                                         @Body StreamUpsert b) {
        Principal admin = principals.resolve(authentication);
        AuditStreamService.StreamInput input = AuditSettingsApiControllerInputs.input(name, b);
        Optional<AuditStreamService.View> existing = streams.findByName(admin, name);
        return toDto(existing.isPresent() ? streams.update(admin, existing.get().stream().id(), input)
                : streams.create(admin, input));
    }

    @Delete("/audit-streams/{name}")
    public HttpResponse<?> deleteStream(Authentication authentication, @PathVariable String name) {
        Principal admin = principals.resolve(authentication);
        streams.findByName(admin, name).ifPresent(v -> streams.delete(admin, v.stream().id()));
        return HttpResponse.noContent();
    }

    private static AuditSettingsApiController.StreamDto toDto(AuditStreamService.View v) {
        return AuditSettingsApiControllerInputs.toDto(v);
    }

    /** Bridges to the browser API's request mapping, so both APIs validate a stream the same way. */
    static final class AuditSettingsApiControllerInputs {
        private AuditSettingsApiControllerInputs() {
        }

        static AuditStreamService.StreamInput input(String name, StreamUpsert b) {
            return AuditSettingsApiController.input(new AuditSettingsApiController.SaveStreamRequest(name, b.kind(),
                    b.url(), b.headerName(), b.headerValue(), b.preset(), b.gzip(), b.host(), b.port(),
                    b.transport(), b.caPem(), b.actions(), b.minSeverity(), b.enabled(), b.startFrom()));
        }

        static AuditSettingsApiController.StreamDto toDto(AuditStreamService.View v) {
            return AuditSettingsApiController.toDto(v);
        }
    }
}
