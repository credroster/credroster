package dev.credroster.audit;

import dev.credroster.common.CredrosterException;
import dev.credroster.org.Principal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Reading the audit log out: a page for the Audit page, and exports as CSV or JSON lines. Exports are streamed a page at
 * a time, oldest first, so a year of reads never sits in memory, and are themselves audited when they finish (or break
 * off).
 */
@Singleton
public class AuditExportService {

    public enum Format {
        CSV("text/csv"), JSON("application/x-ndjson");

        private final String contentType;

        Format(String contentType) {
            this.contentType = contentType;
        }

        public String contentType() {
            return contentType;
        }

        public String extension() {
            return this == CSV ? "csv" : "jsonl";
        }

        public static Format parse(@Nullable String value) {
            String v = value == null ? "csv" : value.trim().toLowerCase(Locale.ROOT);
            return switch (v) {
                case "csv" -> CSV;
                case "json", "jsonl", "ndjson" -> JSON;
                default -> throw CredrosterException.invalid("The format must be csv or json.");
            };
        }
    }

    /** A page of records for the Audit page, newest first. */
    public record RecordPage(List<AuditRecord> records, @Nullable String next) {
    }

    static final Duration MAX_RANGE = Duration.ofDays(400);
    static final int PAGE = 1000;
    static final List<String> CSV_COLUMNS = List.of("id", "time", "organization", "action", "severity", "actor_type",
            "actor_id", "actor_name", "subject_id", "subject_name", "target_type", "target_id", "detail", "data");

    private final AuditReader reader;
    private final AuditFormatter formatter;
    private final AuditService audit;
    private final ObjectMapper json;
    private final Clock clock;

    public AuditExportService(AuditReader reader, AuditFormatter formatter, AuditService audit, ObjectMapper json,
                              Clock clock) {
        this.reader = reader;
        this.formatter = formatter;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    /** A page for the Audit page, newest first. {@code limit} is 1 to 500. */
    public RecordPage page(Principal admin, AuditQuery query, @Nullable String cursor, int limit) {
        admin.requireAdmin();
        AuditReader.Page page = reader.page(admin.org().id(), query, AuditCursor.decode(cursor),
                Math.max(1, Math.min(limit, 500)), false);
        return new RecordPage(formatter.names(admin.org()).format(page.entries()),
                page.next() == null ? null : page.next().encode());
    }

    /**
     * A page for automation (the versioned API), oldest first, continuing after {@code cursor}: what a SIEM pulling
     * incrementally reads. {@code limit} is 1 to 5000.
     */
    public RecordPage pull(Principal reader, AuditQuery query, @Nullable String cursor, int limit) {
        AuditReader.Page page = this.reader.page(reader.org().id(), query, AuditCursor.decode(cursor),
                Math.max(1, Math.min(limit, 5000)), true);
        return new RecordPage(formatter.names(reader.org()).format(page.entries()),
                page.next() == null ? null : page.next().encode());
    }

    /** The range an export covers: {@code from} is required, {@code to} defaults to now, at most 400 days apart. */
    public AuditQuery exportRange(AuditQuery query) {
        if (query.from() == null) {
            throw CredrosterException.invalid("Choose where the export starts (from).");
        }
        // Up to now, including whatever was written this very second (the end is exclusive).
        Instant to = query.to() == null ? clock.instant().plusSeconds(1) : query.to();
        if (!to.isAfter(query.from())) {
            throw CredrosterException.invalid("The export must end after it starts.");
        }
        if (Duration.between(query.from(), to).compareTo(MAX_RANGE) > 0) {
            throw CredrosterException.invalid("An export covers at most 400 days. Export a longer period in parts.");
        }
        return query.between(query.from(), to);
    }

    /**
     * The export as a stream of chunks (a header for CSV, then one chunk per page). Call {@link #exportRange} first so a
     * bad range fails before the response starts.
     */
    public Flux<byte[]> export(Principal principal, AuditQuery query, Format format, Map<String, String> filters) {
        AuditFormatter.Names names = formatter.names(principal.org());
        AtomicReference<AuditCursor> cursor = new AtomicReference<>();
        AtomicLong rows = new AtomicLong();
        Flux<byte[]> pages = Flux.<byte[]>generate(sink -> {
            AuditReader.Page page = reader.page(principal.org().id(), query, cursor.get(), PAGE, true);
            StringBuilder chunk = new StringBuilder();
            for (AuditRecord record : names.format(page.entries())) {
                chunk.append(format == Format.CSV ? csvRow(record) : line(record)).append('\n');
                rows.incrementAndGet();
            }
            if (!chunk.isEmpty()) {
                sink.next(chunk.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (page.next() == null) {
                sink.complete();
            } else {
                cursor.set(page.next());
            }
        });
        Flux<byte[]> body = format == Format.CSV
                ? Flux.concat(Flux.just((String.join(",", CSV_COLUMNS) + "\n").getBytes(StandardCharsets.UTF_8)),
                pages)
                : pages;
        return body.subscribeOn(Schedulers.boundedElastic())
                .doOnComplete(() -> audit.record(event(principal, AuditAction.AUDIT_EXPORTED, query, format)
                        .with("filters", filters).with("rows", rows.get())
                        .detail(format.extension() + ", " + rows.get() + " entries from " + query.from() + " to "
                                + query.to())))
                .doOnError(e -> audit.record(event(principal, AuditAction.AUDIT_EXPORT_FAILED, query, format)
                        .with("rows", rows.get()).with("error", String.valueOf(e.getMessage()))
                        .detail(format.extension() + " export broke off after " + rows.get() + " entries")));
    }

    private static AuditEvent event(Principal principal, AuditAction action, AuditQuery query, Format format) {
        return AuditEvent.of(principal.org().id(), action).actor(principal.user().id())
                .with("format", format.extension()).with("from", String.valueOf(query.from()))
                .with("to", String.valueOf(query.to()));
    }

    /** One record as a JSON line (without the newline). */
    public String line(AuditRecord record) {
        try {
            return json.writeValueAsString(record);
        } catch (IOException e) {
            throw new IllegalStateException("could not write an audit record", e);
        }
    }

    String csvRow(AuditRecord r) {
        String data;
        try {
            data = r.data() == null ? "" : json.writeValueAsString(r.data());
        } catch (IOException e) {
            data = "";
        }
        List<String> cells = List.of(r.id(), r.time().toString(), r.organization(), r.action(), r.severity(),
                r.actor().type(), nz(r.actor().id()), nz(r.actor().name()),
                r.subject() == null ? "" : r.subject().id(), r.subject() == null ? "" : r.subject().name(),
                r.target() == null ? "" : nz(r.target().type()), r.target() == null ? "" : nz(r.target().id()),
                nz(r.detail()), data);
        return String.join(",", cells.stream().map(AuditExportService::csvCell).toList());
    }

    private static String nz(@Nullable String value) {
        return value == null ? "" : value;
    }

    /**
     * One CSV cell: RFC 4180 quoting, and a leading {@code '} on anything a spreadsheet would run as a formula
     * ({@code = + - @}, tab, carriage return), since names and details can hold text someone typed.
     */
    static String csvCell(String value) {
        String v = value;
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) {
            v = "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }
}
