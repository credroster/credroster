package dev.credroster.notification;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.Principal;
import dev.credroster.org.UserType;
import dev.credroster.secretstore.PlatformSecrets;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Pageable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;

import java.time.Clock;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * What admins manage on Site settings → Notifications (the email server, the email channels, recent emails) and the admin
 * notices shown as a banner. Every method requires an admin, except {@link #openNoticeCount}, which the page layout
 * calls for anyone and which counts only for admins.
 */
@Singleton
public class NotificationService {

    public record SettingsInput(boolean ownerEmails, @Nullable String smtpHost, @Nullable Integer smtpPort,
                                @Nullable SmtpSecurity smtpSecurity, @Nullable String smtpUsername,
                                @Nullable String smtpPassword, @Nullable String fromAddress,
                                @Nullable String fromName) {
    }

    public record ChannelInput(String name, String address, Collection<NotificationEvent> events, boolean enabled) {
    }

    public record TestResult(boolean ok, String message) {
    }

    private final NotificationSettingsRepository settings;
    private final NotificationChannelRepository channels;
    private final AdminNoticeRepository notices;
    private final NotificationDeliveryRepository deliveries;
    private final OrganizationService organizations;
    private final PlatformSecrets platform;
    private final MailSender mail;
    private final OutboundUrlGuard guard;
    private final AuditService audit;
    private final Clock clock;

    public NotificationService(NotificationSettingsRepository settings, NotificationChannelRepository channels,
                               AdminNoticeRepository notices, NotificationDeliveryRepository deliveries,
                               OrganizationService organizations, PlatformSecrets platform, MailSender mail,
                               OutboundUrlGuard guard, AuditService audit, Clock clock) {
        this.settings = settings;
        this.channels = channels;
        this.notices = notices;
        this.deliveries = deliveries;
        this.organizations = organizations;
        this.platform = platform;
        this.mail = mail;
        this.guard = guard;
        this.audit = audit;
        this.clock = clock;
    }

    // ---- email settings ----

    public NotificationSettings settings(Principal admin) {
        admin.requireAdmin();
        return current(admin.org());
    }

    /** Active people Credroster cannot email because it has no address for them. */
    public long peopleWithoutEmail(Principal admin) {
        admin.requireAdmin();
        return organizations.allUsers(admin.org().id()).stream()
                .filter(u -> u.type() == UserType.PERSON && u.isActive())
                .filter(u -> u.email() == null || u.email().isBlank()).count();
    }

    /** Whether private hosts and unencrypted SMTP are allowed on this server. */
    public boolean allowsUnencrypted() {
        return guard.allowsPrivateHosts();
    }

    @Transactional
    public NotificationSettings save(Principal admin, SettingsInput in) {
        admin.requireAdmin();
        Organization org = admin.org();
        NotificationSettings before = current(org);
        String host = blankToNull(in.smtpHost());
        String username = blankToNull(in.smtpUsername());
        String password = blankToNull(in.smtpPassword());
        String from = blankToNull(in.fromAddress());
        String fromName = blankToNull(in.fromName());
        Integer port = in.smtpPort();
        SmtpSecurity security = in.smtpSecurity();
        String passwordRef = before.smtpPasswordRef();

        if (host == null) {
            // No server: email is off. Whatever else was entered is dropped, and the stored password deleted.
            port = null;
            security = null;
            username = null;
            from = null;
            fromName = null;
            deletePassword(passwordRef);
            passwordRef = null;
        } else {
            try {
                guard.checkHost(host);
            } catch (IllegalArgumentException e) {
                throw CredrosterException.invalid("SMTP server: " + e.getMessage() + ".");
            }
            if (port == null || port < 1 || port > 65535) {
                throw CredrosterException.invalid("The SMTP port must be between 1 and 65535.");
            }
            if (security == null) {
                throw CredrosterException.invalid("Choose how the connection to the SMTP server is protected.");
            }
            if (security == SmtpSecurity.NONE && !guard.allowsPlaintextTo(host)) {
                throw CredrosterException.invalid("Unencrypted SMTP is allowed only to a host on the private-host "
                        + "allowlist. Use STARTTLS or TLS.");
            }
            if (from == null) {
                throw CredrosterException.invalid("Emails need a from address.");
            }
            from = address(from, "The from address");
            if (username == null) {
                deletePassword(passwordRef);
                passwordRef = null;
            } else if (password != null) {
                passwordRef = "orgs/" + org.id() + "/config/smtp-password";
                platform.put(passwordRef, SecretValue.of(password));
            }
        }
        NotificationSettings saved = new NotificationSettings(org.id(), in.ownerEmails(), host, port, security,
                username, passwordRef, from, fromName, clock.instant());
        saved = settings.existsById(org.id()) ? settings.update(saved) : settings.save(saved);
        audit.record(AuditEvent.of(org.id(), AuditAction.NOTIFICATION_SETTINGS_UPDATED).actor(admin.user().id())
                .target("organization", org.id()).with("emailConfigured", saved.emailConfigured())
                .with("host", host).with("port", port).with("security", security)
                .with("ownerEmails", in.ownerEmails()).with("passwordChanged", password != null)
                .detail("email " + (saved.emailConfigured() ? "on via " + host + ":" + port + " ("
                        + security + ")" : "off") + ", owner emails " + (in.ownerEmails() ? "on" : "off")
                        + (password != null ? ", password changed" : "")));
        return saved;
    }

    /** Sends a test email now and says what the server answered. */
    public TestResult sendTest(Principal admin, @Nullable String to) {
        admin.requireAdmin();
        NotificationSettings config = current(admin.org());
        if (!config.emailConfigured()) {
            throw CredrosterException.invalid("Set up the email server first.");
        }
        String recipient = blankToNull(to) != null ? address(to, "The address") : admin.user().email();
        if (recipient == null) {
            throw CredrosterException.invalid("Enter an address to send the test email to.");
        }
        String password = config.smtpPasswordRef() == null ? null
                : platform.get(config.smtpPasswordRef()).map(SecretValue::reveal).orElse(null);
        try {
            mail.send(config, password, new MailSender.Mail(config.fromAddress(), config.fromName(), recipient,
                    Notifier.subject(admin.org(), "Test email"),
                    "This is a test email from Credroster, sent by " + admin.user().name()
                            + " from Site settings → Notifications.\n\nIf you can read it, email works.\n"));
            return new TestResult(true, "Sent to " + recipient + ".");
        } catch (MailSender.MailException e) {
            return new TestResult(false, e.getMessage());
        }
    }

    // ---- channels ----

    public List<NotificationChannel> channels(Principal admin) {
        admin.requireAdmin();
        return channels.findByOrganizationIdOrderByName(admin.org().id());
    }

    @Transactional
    public NotificationChannel createChannel(Principal admin, ChannelInput in) {
        admin.requireAdmin();
        String name = required(in.name(), "The channel needs a name.");
        if (channels.existsByOrganizationIdAndName(admin.org().id(), name)) {
            throw CredrosterException.conflict("A channel named " + name + " already exists.");
        }
        NotificationChannel saved = channels.save(new NotificationChannel(UUID.randomUUID(), admin.org().id(), name,
                NotificationChannel.EMAIL, address(in.address(), "The address"), events(in.events()), in.enabled(),
                admin.user().id(), clock.instant()));
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.NOTIFICATION_CHANNEL_CREATED)
                .actor(admin.user().id()).target("notification_channel", saved.id()).with("name", name)
                .with("address", saved.address()).with("events", saved.eventSet().stream().map(Enum::name).toList())
                .with("enabled", saved.enabled()).detail(name + " <" + saved.address() + ">: " + saved.events()));
        return saved;
    }

    @Transactional
    public NotificationChannel updateChannel(Principal admin, UUID id, ChannelInput in) {
        admin.requireAdmin();
        NotificationChannel current = channel(admin, id);
        String name = required(in.name(), "The channel needs a name.");
        if (!name.equals(current.name()) && channels.existsByOrganizationIdAndName(admin.org().id(), name)) {
            throw CredrosterException.conflict("A channel named " + name + " already exists.");
        }
        NotificationChannel saved = channels.update(new NotificationChannel(current.id(), current.organizationId(),
                name, current.kind(), address(in.address(), "The address"), events(in.events()), in.enabled(),
                current.createdBy(), current.createdAt()));
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.NOTIFICATION_CHANNEL_UPDATED)
                .actor(admin.user().id()).target("notification_channel", id).with("name", name)
                .with("address", saved.address()).with("events", saved.eventSet().stream().map(Enum::name).toList())
                .with("enabled", saved.enabled())
                .detail(name + " <" + saved.address() + ">: " + saved.events() + (saved.enabled() ? "" : " (disabled)")));
        return saved;
    }

    @Transactional
    public void deleteChannel(Principal admin, UUID id) {
        admin.requireAdmin();
        NotificationChannel current = channel(admin, id);
        channels.delete(current);
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.NOTIFICATION_CHANNEL_DELETED)
                .actor(admin.user().id()).target("notification_channel", id).with("name", current.name())
                .with("address", current.address()).detail(current.name() + " <" + current.address() + ">"));
    }

    // ---- notices and deliveries ----

    public List<AdminNotice> openNotices(Principal admin) {
        admin.requireAdmin();
        return notices.findByOrganizationIdAndResolvedAtIsNullOrderByCreatedAtDesc(admin.org().id());
    }

    /** How many notices an admin has to look at; 0 for anyone else. */
    public long openNoticeCount(Principal principal) {
        return principal.admin() ? notices.countByOrganizationIdAndResolvedAtIsNull(principal.org().id()) : 0;
    }

    /** Dismisses a notice for every admin, recording who did. */
    @Transactional
    public AdminNotice dismiss(Principal admin, UUID id) {
        admin.requireAdmin();
        AdminNotice notice = notices.findByIdAndOrganizationId(id, admin.org().id())
                .orElseThrow(() -> CredrosterException.notFound("notice"));
        if (!notice.open()) {
            return notice;
        }
        AdminNotice saved = notices.update(notice.resolved(clock.instant(), admin.user().id()));
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.ADMIN_NOTICE_DISMISSED).actor(admin.user().id())
                .target("admin_notice", id).with("event", notice.event()).with("title", notice.title())
                .detail(notice.event() + ": " + notice.title()));
        return saved;
    }

    public List<NotificationDelivery> recentDeliveries(Principal admin, int limit) {
        admin.requireAdmin();
        return deliveries.findByOrganizationIdOrderByCreatedAtDesc(admin.org().id(),
                Pageable.from(0, Math.max(1, Math.min(limit, 200))));
    }

    // ---- helpers ----

    private NotificationSettings current(Organization org) {
        return settings.findById(org.id()).orElseGet(() -> NotificationSettings.empty(org.id(), clock.instant()));
    }

    private NotificationChannel channel(Principal admin, UUID id) {
        return channels.findByIdAndOrganizationId(id, admin.org().id())
                .orElseThrow(() -> CredrosterException.notFound("notification channel"));
    }

    private void deletePassword(@Nullable String ref) {
        if (ref != null) {
            platform.delete(ref);
        }
    }

    private static String events(Collection<NotificationEvent> events) {
        if (events == null || events.isEmpty()) {
            throw CredrosterException.invalid("Choose at least one event for the channel.");
        }
        Set<NotificationEvent> chosen = EnumSet.copyOf(events);
        if (chosen.stream().anyMatch(e -> !e.subscribable())) {
            throw CredrosterException.invalid("A channel cannot subscribe to that event.");
        }
        return NotificationChannel.joinEvents(chosen);
    }

    /** One plain address ("security@example.com"), lowercased; no display names or lists. */
    static String address(String value, String what) {
        String trimmed = value == null ? "" : value.trim();
        try {
            InternetAddress parsed = new InternetAddress(trimmed, true);
            if (parsed.getPersonal() != null || !trimmed.equals(parsed.getAddress()) || !trimmed.contains("@")) {
                throw new AddressException();
            }
            return trimmed.toLowerCase(Locale.ROOT);
        } catch (AddressException e) {
            throw CredrosterException.invalid(what + " is not a valid email address.");
        }
    }

    private static String required(@Nullable String value, String message) {
        String trimmed = blankToNull(value);
        if (trimmed == null) {
            throw CredrosterException.invalid(message);
        }
        return trimmed;
    }

    private static String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
