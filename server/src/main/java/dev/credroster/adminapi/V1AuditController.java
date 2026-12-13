package dev.credroster.adminapi;

import dev.credroster.audit.AuditExportService;
import dev.credroster.audit.AuditQueries;
import dev.credroster.audit.AuditRecord;
import dev.credroster.org.Principal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.openapi.annotation.OpenAPIGroup;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * The audit log for automation: a SIEM or compliance tool pulling entries with an admin API key, including a read-only
 * {@code audit:read} key. Oldest first, JSON lines, one {@link AuditRecord} per line, filtered like the export. Pass
 * the {@code X-Next-Cursor} response header back as {@code after} to read on from where the last call ended; it is
 * absent when there is nothing more right now.
 */
@Tag(name = "Admin API (v1)")
@OpenAPIGroup("admin-v1")
@Controller("/api/v1/admin/audit")
@Secured(AdminApiKeyService.ROLE_AUDIT_READ)
@ExecuteOn(TaskExecutors.BLOCKING)
public class V1AuditController {

    private final AdminApiPrincipals principals;
    private final AuditExportService exports;

    public V1AuditController(AdminApiPrincipals principals, AuditExportService exports) {
        this.principals = principals;
        this.exports = exports;
    }

    @Get
    public HttpResponse<String> pull(HttpRequest<?> request, Authentication authentication,
                                     @QueryValue @Nullable String after, @QueryValue(defaultValue = "1000") int limit) {
        Principal reader = principals.resolve(authentication);
        AuditExportService.RecordPage page = exports.pull(reader, AuditQueries.from(request.getParameters()), after,
                limit);
        StringBuilder body = new StringBuilder();
        page.records().forEach(r -> body.append(exports.line(r)).append('\n'));
        HttpResponse<String> response = HttpResponse.ok(body.toString()).contentType("application/x-ndjson");
        if (page.next() != null) {
            return ((io.micronaut.http.MutableHttpResponse<String>) response).header("X-Next-Cursor", page.next());
        }
        return response;
    }
}
