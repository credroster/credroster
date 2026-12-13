package dev.credroster.web.api;

import dev.credroster.audit.AuditRetentionService;
import dev.credroster.audit.AuditStream;
import dev.credroster.audit.stream.AuditStreamService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Principal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Audit and discovery → Retention and streams: how long entries are kept, and the streams that forward them to a SIEM. Admins only. */
@Controller("/api/admin")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class AuditSettingsApiController {

    /** Retention, and what the next purge would do. {@code retentionDays} null is forever. */
    @Serdeable
    public record RetentionDto(@Nullable Integer retentionDays, int minimumDays, @Nullable Instant purgeAfter,
                               @Nullable Instant cutoff, @Nullable String heldBackBy, long toDelete,
                               @Nullable Instant oldestEntry) {
    }

    @Serdeable
    public record SaveRetentionRequest(@Nullable Integer retentionDays) {
    }

    /** A stream with its health. The header's value is never returned, only whether one is set. */
    @Serdeable
    public record StreamDto(String id, String name, String kind, @Nullable String url, @Nullable String headerName,
                            boolean headerValueSet, @Nullable String preset, boolean gzip, @Nullable String host,
                            @Nullable Integer port, @Nullable String transport, @Nullable String caPem,
                            List<String> actions, @Nullable String minSeverity, boolean enabled, Instant cursorAt,
                            @Nullable Instant lastSuccessAt, @Nullable Instant failingSince,
                            @Nullable String lastError, long backlog, Instant createdAt) {
    }

    /** {@code headerValue}: omit (null) to keep the stored one, empty to remove it. */
    @Serdeable
    public record SaveStreamRequest(String name, String kind, @Nullable String url, @Nullable String headerName,
                                    @Nullable String headerValue, @Nullable String preset, @Nullable Boolean gzip,
                                    @Nullable String host, @Nullable Integer port, @Nullable String transport,
                                    @Nullable String caPem, @Nullable List<String> actions,
                                    @Nullable String minSeverity, @Nullable Boolean enabled,
                                    @Nullable Instant startFrom) {
    }

    @Serdeable
    public record TestResultDto(boolean ok, String message) {
    }

    /** A starting point for the stream form: the URL shape and header a receiver expects. */
    @Serdeable
    public record PresetDto(String id, String name, String kind, @Nullable String url, @Nullable String headerName,
                            @Nullable String headerValuePrefix, String hint) {
    }

    static final List<PresetDto> PRESETS = List.of(
            new PresetDto("splunk-hec", "Splunk HTTP Event Collector", "HTTP",
                    "https://splunk.example.com:8088/services/collector/raw", "Authorization", "Splunk ",
                    "The raw endpoint takes one event per line. Use an HEC token; if HEC uses a self-signed certificate, "
                            + "paste its CA."),
            new PresetDto("http", "Any HTTP receiver (JSON lines)", "HTTP", null, "Authorization", "Bearer ",
                    "Records are POSTed as JSON lines (application/x-ndjson). Vector, Fluent Bit and Logstash "
                            + "HTTP inputs read this."),
            new PresetDto("syslog-tls", "Syslog over TLS (RFC 5425)", "SYSLOG", null, null, null,
                    "Usually port 6514. Messages are RFC 5424 with the record's JSON as the message."));

    private final ApiSupport api;
    private final AuditRetentionService retention;
    private final AuditStreamService streams;

    public AuditSettingsApiController(ApiSupport api, AuditRetentionService retention, AuditStreamService streams) {
        this.api = api;
        this.retention = retention;
        this.streams = streams;
    }

    // ---- retention ----

    @Get("/settings/audit")
    public RetentionDto retention(HttpRequest<?> request, Authentication authentication) {
        return toDto(retention.view(admin(request, authentication)));
    }

    @Put("/settings/audit")
    public RetentionDto saveRetention(HttpRequest<?> request, Authentication authentication,
                                      @Body SaveRetentionRequest body) {
        return toDto(retention.save(admin(request, authentication), body.retentionDays()));
    }

    // ---- streams ----

    @Get("/audit-streams")
    public List<StreamDto> streams(HttpRequest<?> request, Authentication authentication) {
        return streams.list(admin(request, authentication)).stream().map(AuditSettingsApiController::toDto).toList();
    }

    @Get("/audit-streams/presets")
    public List<PresetDto> presets(HttpRequest<?> request, Authentication authentication) {
        admin(request, authentication);
        return PRESETS;
    }

    @Post("/audit-streams")
    public HttpResponse<StreamDto> create(HttpRequest<?> request, Authentication authentication,
                                          @Body SaveStreamRequest body) {
        return HttpResponse.created(toDto(streams.create(admin(request, authentication), input(body))));
    }

    @Put("/audit-streams/{id}")
    public StreamDto update(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                            @Body SaveStreamRequest body) {
        return toDto(streams.update(admin(request, authentication), id, input(body)));
    }

    @Delete("/audit-streams/{id}")
    public HttpResponse<?> delete(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        streams.delete(admin(request, authentication), id);
        return HttpResponse.noContent();
    }

    @Post("/audit-streams/{id}/test")
    public TestResultDto test(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        AuditStreamService.TestResult result = streams.test(admin(request, authentication), id);
        return new TestResultDto(result.ok(), result.message());
    }

    // ---- helpers ----

    private Principal admin(HttpRequest<?> request, Authentication authentication) {
        Principal principal = api.principal(request, authentication);
        principal.requireAdmin();
        return principal;
    }

    public static RetentionDto toDto(AuditRetentionService.View v) {
        return new RetentionDto(v.retentionDays(), AuditRetentionService.MIN_DAYS, v.purgeAfter(), v.cutoff(),
                v.heldBackBy(), v.toDelete(), v.oldestEntry());
    }

    public static StreamDto toDto(AuditStreamService.View v) {
        AuditStream s = v.stream();
        var c = v.settings();
        return new StreamDto(s.id().toString(), s.name(), s.kind().name(), c.url(), c.headerName(), v.headerValueSet(),
                c.preset(), c.gzip(), c.host(), c.port(), c.transport(), c.caPem(), c.actions(), c.minSeverity(),
                s.enabled(), s.cursorAt(), s.lastSuccessAt(), s.failingSince(), s.lastError(), v.backlog(),
                s.createdAt());
    }

    public static AuditStreamService.StreamInput input(SaveStreamRequest b) {
        AuditStream.Kind kind;
        try {
            kind = AuditStream.Kind.valueOf(String.valueOf(b.kind()).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid("The kind must be HTTP or SYSLOG.");
        }
        return new AuditStreamService.StreamInput(b.name(), kind, b.url(), b.headerName(), b.headerValue(),
                b.preset(), Boolean.TRUE.equals(b.gzip()), b.host(), b.port(), b.transport(), b.caPem(), b.actions(),
                b.minSeverity(), b.enabled() == null || b.enabled(), b.startFrom());
    }
}
