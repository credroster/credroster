package dev.credroster.web.api;

import dev.credroster.common.CredrosterException;
import dev.credroster.notification.AdminNotice;
import dev.credroster.notification.NotificationChannel;
import dev.credroster.notification.NotificationDelivery;
import dev.credroster.notification.NotificationEvent;
import dev.credroster.notification.NotificationService;
import dev.credroster.notification.NotificationSettings;
import dev.credroster.notification.SmtpSecurity;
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
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Site settings → Notifications (email server, channels, recent emails) and the admin notices. Admins only. */
@Controller("/api/admin")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class NotificationsApiController {

    @Serdeable
    public record NotificationSettingsDto(boolean ownerEmails, boolean emailConfigured, @Nullable String smtpHost,
                                          @Nullable Integer smtpPort, @Nullable String smtpSecurity,
                                          @Nullable String smtpUsername, boolean smtpPasswordSet,
                                          @Nullable String fromAddress, @Nullable String fromName,
                                          long peopleWithoutEmail, boolean unencryptedAllowed) {
    }

    @Serdeable
    public record SaveNotificationSettingsRequest(boolean ownerEmails, @Nullable String smtpHost,
                                                  @Nullable Integer smtpPort, @Nullable String smtpSecurity,
                                                  @Nullable String smtpUsername, @Nullable String smtpPassword,
                                                  @Nullable String fromAddress, @Nullable String fromName) {
    }

    @Serdeable
    public record TestEmailRequest(@Nullable String to) {
    }

    @Serdeable
    public record TestResultDto(boolean ok, String message) {
    }

    @Serdeable
    public record ChannelDto(String id, String name, String address, List<String> events, boolean enabled,
                             Instant createdAt, @Nullable Instant lastSentAt, @Nullable String lastError) {
    }

    @Serdeable
    public record SaveChannelRequest(String name, String address, List<String> events, boolean enabled) {
    }

    @Serdeable
    public record EventDto(String name, String description) {
    }

    @Serdeable
    public record DeliveryDto(String id, String recipient, @Nullable String channel, String event, String subject,
                              String status, int attempts, @Nullable String lastError, Instant createdAt,
                              @Nullable Instant sentAt) {
    }

    @Serdeable
    public record NoticeDto(String id, String event, String title, String summary, @Nullable String link,
                            Instant createdAt) {
    }

    private final ApiSupport api;
    private final NotificationService notifications;

    public NotificationsApiController(ApiSupport api, NotificationService notifications) {
        this.api = api;
        this.notifications = notifications;
    }

    // ---- email settings ----

    @Get("/settings/notifications")
    public NotificationSettingsDto settings(HttpRequest<?> request, Authentication authentication) {
        Principal admin = admin(request, authentication);
        return toDto(admin, notifications.settings(admin));
    }

    @Put("/settings/notifications")
    public NotificationSettingsDto saveSettings(HttpRequest<?> request, Authentication authentication,
                                                @Body SaveNotificationSettingsRequest body) {
        Principal admin = admin(request, authentication);
        NotificationSettings saved = notifications.save(admin, new NotificationService.SettingsInput(
                body.ownerEmails(), body.smtpHost(), body.smtpPort(), security(body.smtpSecurity()),
                body.smtpUsername(), body.smtpPassword(), body.fromAddress(), body.fromName()));
        return toDto(admin, saved);
    }

    @Post("/settings/notifications/test")
    public TestResultDto sendTest(HttpRequest<?> request, Authentication authentication,
                                  @Body TestEmailRequest body) {
        NotificationService.TestResult result = notifications.sendTest(admin(request, authentication), body.to());
        return new TestResultDto(result.ok(), result.message());
    }

    // ---- channels ----

    @Get("/notification-events")
    public List<EventDto> events(HttpRequest<?> request, Authentication authentication) {
        admin(request, authentication);
        return Arrays.stream(NotificationEvent.values()).filter(NotificationEvent::subscribable)
                .map(e -> new EventDto(e.name(), e.description())).toList();
    }

    @Get("/notification-channels")
    public List<ChannelDto> channels(HttpRequest<?> request, Authentication authentication) {
        Principal admin = admin(request, authentication);
        List<NotificationDelivery> recent = notifications.recentDeliveries(admin, 200);
        return notifications.channels(admin).stream().map(c -> toDto(c, recent)).toList();
    }

    @Post("/notification-channels")
    public HttpResponse<ChannelDto> createChannel(HttpRequest<?> request, Authentication authentication,
                                                  @Body SaveChannelRequest body) {
        NotificationChannel saved = notifications.createChannel(admin(request, authentication), input(body));
        return HttpResponse.created(toDto(saved, List.of()));
    }

    @Put("/notification-channels/{id}")
    public ChannelDto updateChannel(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                                    @Body SaveChannelRequest body) {
        return toDto(notifications.updateChannel(admin(request, authentication), id, input(body)), List.of());
    }

    @Delete("/notification-channels/{id}")
    public HttpResponse<?> deleteChannel(HttpRequest<?> request, Authentication authentication,
                                         @PathVariable UUID id) {
        notifications.deleteChannel(admin(request, authentication), id);
        return HttpResponse.noContent();
    }

    // ---- recent emails ----

    @Get("/notification-deliveries")
    public List<DeliveryDto> deliveries(HttpRequest<?> request, Authentication authentication,
                                        @QueryValue(defaultValue = "100") int limit) {
        Principal admin = admin(request, authentication);
        Map<UUID, String> names = notifications.channels(admin).stream()
                .collect(Collectors.toMap(NotificationChannel::id, NotificationChannel::name));
        return notifications.recentDeliveries(admin, limit).stream().map(d -> new DeliveryDto(d.id().toString(),
                d.recipient(), d.channelId() == null ? null : names.get(d.channelId()), d.event().name(), d.subject(),
                d.status().name(), d.attempts(), d.lastError(), d.createdAt(), d.sentAt())).toList();
    }

    // ---- notices ----

    @Get("/notices")
    public List<NoticeDto> notices(HttpRequest<?> request, Authentication authentication) {
        return notifications.openNotices(admin(request, authentication)).stream().map(this::toDto).toList();
    }

    @Post("/notices/{id}/dismiss")
    public NoticeDto dismiss(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        return toDto(notifications.dismiss(admin(request, authentication), id));
    }

    // ---- helpers ----

    private Principal admin(HttpRequest<?> request, Authentication authentication) {
        Principal principal = api.principal(request, authentication);
        principal.requireAdmin();
        return principal;
    }

    private NotificationSettingsDto toDto(Principal admin, NotificationSettings s) {
        return new NotificationSettingsDto(s.ownerEmails(), s.emailConfigured(), s.smtpHost(), s.smtpPort(),
                s.smtpSecurity() == null ? null : s.smtpSecurity().name(), s.smtpUsername(),
                s.smtpPasswordRef() != null, s.fromAddress(), s.fromName(), notifications.peopleWithoutEmail(admin),
                notifications.allowsUnencrypted());
    }

    private static ChannelDto toDto(NotificationChannel c, List<NotificationDelivery> recent) {
        NotificationDelivery last = recent.stream().filter(d -> c.id().equals(d.channelId())
                && d.status() != NotificationDelivery.Status.PENDING).findFirst().orElse(null);
        return new ChannelDto(c.id().toString(), c.name(), c.address(),
                c.eventSet().stream().map(Enum::name).toList(), c.enabled(), c.createdAt(),
                last == null ? null : last.sentAt(),
                last != null && last.status() == NotificationDelivery.Status.FAILED ? last.lastError() : null);
    }

    private NoticeDto toDto(AdminNotice n) {
        return new NoticeDto(n.id().toString(), n.event().name(), n.title(), n.summary(), n.link(), n.createdAt());
    }

    private static NotificationService.ChannelInput input(SaveChannelRequest body) {
        List<NotificationEvent> events = body.events() == null ? List.of() : body.events().stream().map(e -> {
            try {
                return NotificationEvent.valueOf(e);
            } catch (IllegalArgumentException unknown) {
                throw CredrosterException.invalid("Unknown event " + e + ".");
            }
        }).toList();
        return new NotificationService.ChannelInput(body.name(), body.address(), events, body.enabled());
    }

    private static SmtpSecurity security(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return SmtpSecurity.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid("Security must be STARTTLS, TLS or NONE.");
        }
    }
}
