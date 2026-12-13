package dev.credroster.audit.stream;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditFormatter;
import dev.credroster.audit.AuditReader;
import dev.credroster.audit.AuditRecord;
import dev.credroster.audit.AuditService;
import dev.credroster.audit.AuditSeverity;
import dev.credroster.audit.AuditStream;
import dev.credroster.audit.AuditStreamRepository;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Principal;
import dev.credroster.secretstore.PlatformSecrets;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Audit streams: where an organization's audit entries are forwarded as they happen (see {@link AuditForwarder}).
 * Admins add, change, test and remove them. A header value (an ingest token) is kept in Credroster's own secret store
 * and never returned.
 */
@Singleton
public class AuditStreamService {

    /**
     * What an admin sets. {@code headerValue}: null keeps the stored one, blank removes it. {@code startFrom} applies
     * when a stream is created: entries from then on are sent (default now; at most 400 days back, to backfill).
     */
    public record StreamInput(String name, AuditStream.Kind kind, @Nullable String url, @Nullable String headerName,
                              @Nullable String headerValue, @Nullable String preset, boolean gzip,
                              @Nullable String host, @Nullable Integer port, @Nullable String transport,
                              @Nullable String caPem, @Nullable List<String> actions, @Nullable String minSeverity,
                              boolean enabled, @Nullable Instant startFrom) {
    }

    /** A stream with its health: how many entries wait to be sent. */
    public record View(AuditStream stream, StreamSettings settings, boolean headerValueSet, long backlog) {
    }

    public record TestResult(boolean ok, String message) {
    }

    static final Duration MAX_BACKFILL = Duration.ofDays(400);

    private final AuditStreamRepository streams;
    private final AuditReader reader;
    private final AuditFormatter formatter;
    private final AuditService audit;
    private final AuditForwarder forwarder;
    private final PlatformSecrets platform;
    private final OutboundUrlGuard guard;
    private final ObjectMapper json;
    private final Clock clock;

    public AuditStreamService(AuditStreamRepository streams, AuditReader reader,
                              AuditFormatter formatter, AuditService audit, AuditForwarder forwarder,
                              PlatformSecrets platform, OutboundUrlGuard guard, ObjectMapper json,
                              Clock clock) {
        this.streams = streams;
        this.reader = reader;
        this.formatter = formatter;
        this.audit = audit;
        this.forwarder = forwarder;
        this.platform = platform;
        this.guard = guard;
        this.json = json;
        this.clock = clock;
    }

    public List<View> list(Principal admin) {
        admin.requireAdmin();
        return streams.findByOrganizationIdOrderByName(admin.org().id()).stream().map(this::view).toList();
    }

    public View get(Principal admin, UUID id) {
        admin.requireAdmin();
        return view(stream(admin, id));
    }

    public Optional<View> findByName(Principal admin, String name) {
        admin.requireAdmin();
        return streams.findByOrganizationIdAndName(admin.org().id(), name).map(this::view);
    }

    @Transactional
    public View create(Principal admin, StreamInput in) {
        admin.requireAdmin();
        String name = required(in.name(), "The stream needs a name.");
        if (streams.findByOrganizationIdAndName(admin.org().id(), name).isPresent()) {
            throw CredrosterException.conflict("A stream named " + name + " already exists.");
        }
        StreamSettings settings = validate(in);
        Instant now = clock.instant();
        // Stored at the database's precision, so the cursor compares equal when it is read back.
        Instant start = (in.startFrom() == null ? now : in.startFrom()).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        if (start.isAfter(now) || start.isBefore(now.minus(MAX_BACKFILL))) {
            throw CredrosterException.invalid("A stream starts now, or up to 400 days back to send older entries.");
        }
        UUID id = UUID.randomUUID();
        String secretRef = null;
        if (blankToNull(in.headerValue()) != null) {
            secretRef = secretPath(admin, id);
            platform.put(secretRef, SecretValue.of(in.headerValue().trim()));
        }
        AuditStream saved = streams.save(new AuditStream(id, admin.org().id(), name, in.kind(), write(settings),
                secretRef, in.enabled(), start, null, null, null, null, admin.user().id(), now));
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.AUDIT_STREAM_CREATED).actor(admin.user().id())
                .target("audit_stream", id).with("name", name).with("kind", in.kind()).with("target", target(settings))
                .with("enabled", in.enabled()).detail(name + ": " + in.kind() + " to " + target(settings)));
        if (saved.enabled()) {
            forwarder.schedule(saved.id(), now);
        }
        return view(saved);
    }

    @Transactional
    public View update(Principal admin, UUID id, StreamInput in) {
        admin.requireAdmin();
        AuditStream current = stream(admin, id);
        String name = required(in.name(), "The stream needs a name.");
        if (!name.equals(current.name()) && streams.findByOrganizationIdAndName(admin.org().id(), name).isPresent()) {
            throw CredrosterException.conflict("A stream named " + name + " already exists.");
        }
        if (in.kind() != current.kind()) {
            throw CredrosterException.invalid("A stream's kind cannot change. Remove it and add a new one.");
        }
        StreamSettings settings = validate(in);
        String secretRef = current.secretRef();
        boolean secretChanged = false;
        if (in.headerValue() != null) {
            secretChanged = true;
            if (in.headerValue().isBlank()) {
                if (secretRef != null) {
                    platform.delete(secretRef);
                }
                secretRef = null;
            } else {
                secretRef = secretPath(admin, id);
                platform.put(secretRef, SecretValue.of(in.headerValue().trim()));
            }
        }
        AuditStream saved = streams.update(current.changed(name, write(settings), secretRef, in.enabled()));
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.AUDIT_STREAM_UPDATED).actor(admin.user().id())
                .target("audit_stream", id).with("name", name).with("kind", saved.kind())
                .with("target", target(settings)).with("enabled", saved.enabled()).with("secretChanged", secretChanged)
                .detail(name + ": " + saved.kind() + " to " + target(settings) + (saved.enabled() ? "" : " (disabled)")));
        if (saved.enabled()) {
            forwarder.schedule(saved.id(), clock.instant());
        }
        return view(saved);
    }

    @Transactional
    public void delete(Principal admin, UUID id) {
        admin.requireAdmin();
        AuditStream current = stream(admin, id);
        if (current.secretRef() != null) {
            platform.delete(current.secretRef());
        }
        streams.delete(current);
        StreamSettings settings = settings(current);
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.AUDIT_STREAM_DELETED).actor(admin.user().id())
                .target("audit_stream", id).with("name", current.name()).with("kind", current.kind())
                .with("target", target(settings)).detail(current.name()));
    }

    /** Records an {@code AUDIT_STREAM_TEST} entry and sends just that record to the stream now. */
    public TestResult test(Principal admin, UUID id) {
        admin.requireAdmin();
        AuditStream stream = stream(admin, id);
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.AUDIT_STREAM_TEST).actor(admin.user().id())
                .target("audit_stream", id).with("name", stream.name()).detail("test record for " + stream.name()));
        AuditRecord record = formatter.names(admin.org()).format(reader.page(admin.org().id(),
                new dev.credroster.audit.AuditQuery(null, null, java.util.Set.of(AuditAction.AUDIT_STREAM_TEST), null,
                        admin.user().id(), null, null, "audit_stream", id.toString()), null, 1, false).entries())
                .getFirst();
        try {
            forwarder.deliver(stream, List.of(record));
            return new TestResult(true, "The receiver accepted a test record (" + record.id() + ").");
        } catch (StreamSender.StreamException e) {
            return new TestResult(false, e.getMessage());
        }
    }

    // ---- helpers ----

    StreamSettings validate(StreamInput in) {
        if (in.kind() == null) {
            throw CredrosterException.invalid("Choose HTTP or syslog.");
        }
        List<String> actions = in.actions() == null ? List.of() : in.actions().stream()
                .map(a -> a.trim().toUpperCase(Locale.ROOT)).filter(a -> !a.isEmpty()).toList();
        for (String action : actions) {
            try {
                AuditAction.valueOf(action);
            } catch (IllegalArgumentException e) {
                throw CredrosterException.invalid("Unknown action " + action + ".");
            }
        }
        String minSeverity = blankToNull(in.minSeverity());
        if (minSeverity != null) {
            try {
                minSeverity = AuditSeverity.valueOf(minSeverity.toUpperCase(Locale.ROOT)).label();
            } catch (IllegalArgumentException e) {
                throw CredrosterException.invalid("The minimum severity must be info, notice or warning.");
            }
        }
        String caPem = blankToNull(in.caPem());
        if (caPem != null) {
            try {
                Tls.context(caPem);
            } catch (IllegalArgumentException e) {
                throw CredrosterException.invalid("CA certificate: " + e.getMessage() + ".");
            }
        }
        if (in.kind() == AuditStream.Kind.HTTP) {
            String url = required(in.url(), "An HTTP stream needs a URL.");
            try {
                guard.check(url);
            } catch (IllegalArgumentException e) {
                throw CredrosterException.invalid("URL: " + e.getMessage() + ".");
            }
            String header = blankToNull(in.headerName());
            if (header != null && !header.matches("[A-Za-z0-9-]{1,100}")) {
                throw CredrosterException.invalid("The header name may hold letters, digits and dashes.");
            }
            return new StreamSettings(url, header, blankToNull(in.preset()), in.gzip(), null, null, null, caPem,
                    actions, minSeverity);
        }
        String host = required(in.host(), "A syslog stream needs a host.");
        try {
            guard.checkHost(host);
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid("Host: " + e.getMessage() + ".");
        }
        if (in.port() == null || in.port() < 1 || in.port() > 65535) {
            throw CredrosterException.invalid("The port must be between 1 and 65535.");
        }
        StreamSettings.Transport transport;
        try {
            transport = StreamSettings.Transport.valueOf(String.valueOf(in.transport()).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid("The transport must be TLS, TCP or UDP.");
        }
        if (transport != StreamSettings.Transport.TLS && !guard.allowsPlaintextTo(host)) {
            throw CredrosterException.invalid("Unencrypted syslog (TCP or UDP) is allowed only to a host on the private-host "
                    + "allowlist. Use TLS.");
        }
        return new StreamSettings(null, null, blankToNull(in.preset()), false, host, in.port(), transport.name(),
                caPem, actions, minSeverity);
    }

    private View view(AuditStream s) {
        StreamSettings settings = settings(s);
        return new View(s, settings, s.secretRef() != null,
                reader.countAfter(s.organizationId(), s.cursorAt(), s.cursorId(), settings.actions()));
    }

    StreamSettings settings(AuditStream s) {
        try {
            return json.readValue(s.settings(), StreamSettings.class);
        } catch (IOException e) {
            throw new IllegalStateException("unreadable settings on audit stream " + s.id(), e);
        }
    }

    private String write(StreamSettings settings) {
        try {
            return json.writeValueAsString(settings);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String target(StreamSettings s) {
        return s.url() != null ? s.url() : s.host() + ":" + s.port() + " (" + s.transport() + ")";
    }

    private AuditStream stream(Principal admin, UUID id) {
        return streams.findByIdAndOrganizationId(id, admin.org().id())
                .orElseThrow(() -> CredrosterException.notFound("audit stream"));
    }

    private static String secretPath(Principal admin, UUID id) {
        return "orgs/" + admin.org().id() + "/config/audit-streams/" + id;
    }

    private static String required(@Nullable String value, String message) {
        String v = blankToNull(value);
        if (v == null) {
            throw CredrosterException.invalid(message);
        }
        return v;
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
