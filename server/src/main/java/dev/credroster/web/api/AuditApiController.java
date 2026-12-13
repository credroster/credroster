package dev.credroster.web.api;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditExportService;
import dev.credroster.audit.AuditQueries;
import dev.credroster.audit.AuditQuery;
import dev.credroster.audit.AuditRecord;
import dev.credroster.org.Principal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;
import reactor.core.publisher.Flux;

import java.util.Arrays;
import java.util.List;

/** The Audit page: filtered, paged entries, the action catalogue, and exports. Admins only. */
@Controller("/api/admin/audit")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class AuditApiController {

    @Serdeable
    public record AuditPageDto(List<AuditRecord> entries, @Nullable String nextCursor) {
    }

    /**
     * An action: {@code severity} is its usual one; {@code dependsOnData} marks the few whose severity depends on what
     * happened (a check that degraded a credential is a warning, one that passed is routine).
     */
    @Serdeable
    public record ActionDto(String name, String description, String severity, boolean dependsOnData,
                            List<String> fields) {
    }

    private final ApiSupport api;
    private final AuditExportService exports;

    public AuditApiController(ApiSupport api, AuditExportService exports) {
        this.api = api;
        this.exports = exports;
    }

    /** Newest first, filtered by the query parameters {@link AuditQueries} reads, continuing at {@code cursor}. */
    @Get
    @Produces(MediaType.APPLICATION_JSON)
    public AuditPageDto page(HttpRequest<?> request, Authentication authentication,
                             @QueryValue @Nullable String cursor, @QueryValue(defaultValue = "100") int limit) {
        Principal admin = admin(request, authentication);
        AuditExportService.RecordPage page = exports.page(admin, AuditQueries.from(request.getParameters()), cursor,
                limit);
        return new AuditPageDto(page.records(), page.next());
    }

    @Get("/actions")
    @Produces(MediaType.APPLICATION_JSON)
    public List<ActionDto> actions(HttpRequest<?> request, Authentication authentication) {
        admin(request, authentication);
        return catalogue();
    }

    static List<ActionDto> catalogue() {
        return Arrays.stream(AuditAction.values()).map(a -> new ActionDto(a.name(), a.description(),
                a.severity(java.util.Map.of()).label(), a.dependsOnData(), a.fields().stream().sorted().toList()))
                .toList();
    }

    /**
     * The entries matching the filters, oldest first, as {@code format=csv} or {@code format=json} (JSON lines). A
     * {@code from} is required; {@code to} defaults to now; at most 400 days.
     */
    @Get("/export")
    public HttpResponse<Flux<byte[]>> export(HttpRequest<?> request, Authentication authentication,
                                             @QueryValue @Nullable String format) {
        Principal admin = admin(request, authentication);
        AuditExportService.Format chosen = AuditExportService.Format.parse(format);
        AuditQuery query = exports.exportRange(AuditQueries.from(request.getParameters()));
        String file = "credroster-audit-" + admin.org().code() + "-" + query.from().toString().substring(0, 10) + "-"
                + query.to().toString().substring(0, 10) + "." + chosen.extension();
        return HttpResponse.ok(exports.export(admin, query, chosen, AuditQueries.describe(request.getParameters())))
                .contentType(chosen.contentType() + "; charset=utf-8")
                .header("Content-Disposition", "attachment; filename=\"" + file + "\"");
    }

    private Principal admin(HttpRequest<?> request, Authentication authentication) {
        Principal principal = api.principal(request, authentication);
        principal.requireAdmin();
        return principal;
    }
}
