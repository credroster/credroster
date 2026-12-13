package dev.credroster.adminapi;

import dev.credroster.common.CredrosterException;
import dev.credroster.notification.NotificationChannel;
import dev.credroster.notification.NotificationEvent;
import dev.credroster.notification.NotificationService;
import dev.credroster.notification.NotificationSettings;
import dev.credroster.notification.SmtpSecurity;
import dev.credroster.org.Principal;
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

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Notification settings and email channels over the versioned admin API, so Terraform can manage them. A thin facade
 * over {@link NotificationService}, the same service Site settings → Notifications uses.
 *
 * <ul>
 *   <li>{@code /notification-settings} is one object per organization: {@code PUT} replaces it, {@code DELETE} resets it
 *       (email off, owner emails on). The SMTP password is accepted and never returned; a {@code PUT} without one keeps
 *       the stored password.</li>
 *   <li>{@code /notification-channels/{name}} are keyed by their natural {@code name}: {@code PUT} creates or updates,
 *       {@code DELETE} is idempotent.</li>
 * </ul>
 */
@Tag(name = "Admin API (v1)")
@OpenAPIGroup("admin-v1")
@Controller("/api/v1/admin")
@Secured(AdminApiKeyService.ROLE)
@ExecuteOn(TaskExecutors.BLOCKING)
@Produces(MediaType.APPLICATION_JSON)
public class V1NotificationsController {

    /** An organization's email settings. {@code smtpPasswordSet} says whether a password is stored; it is never returned. */
    @Serdeable
    public record SettingsView(boolean ownerEmails, boolean emailConfigured, @Nullable String smtpHost,
                               @Nullable Integer smtpPort, @Nullable String smtpSecurity,
                               @Nullable String smtpUsername, boolean smtpPasswordSet, @Nullable String fromAddress,
                               @Nullable String fromName) {
    }

    /**
     * The whole settings object. {@code ownerEmails} defaults to true. {@code smtpPassword} is write-only: omit it (or
     * send null) to keep the stored one. Without {@code smtpHost}, email is off and the other fields are ignored.
     */
    @Serdeable
    public record SettingsUpsert(@Nullable Boolean ownerEmails, @Nullable String smtpHost, @Nullable Integer smtpPort,
                                 @Nullable String smtpSecurity, @Nullable String smtpUsername,
                                 @Nullable String smtpPassword, @Nullable String fromAddress,
                                 @Nullable String fromName) {
    }

    /** An email channel: an address and the events it receives. */
    @Serdeable
    public record ChannelView(String id, String name, String address, List<String> events, boolean enabled) {
    }

    /** {@code enabled} defaults to true. */
    @Serdeable
    public record ChannelUpsert(String address, List<String> events, @Nullable Boolean enabled) {
    }

    /** An event a channel can subscribe to. */
    @Serdeable
    public record EventView(String name, String description) {
    }

    private final AdminApiPrincipals principals;
    private final NotificationService notifications;

    public V1NotificationsController(AdminApiPrincipals principals, NotificationService notifications) {
        this.principals = principals;
        this.notifications = notifications;
    }

    // ---- settings ----

    @Get("/notification-settings")
    public SettingsView settings(Authentication authentication) {
        return toView(notifications.settings(principals.resolve(authentication)));
    }

    @Put("/notification-settings")
    public SettingsView putSettings(Authentication authentication, @Body SettingsUpsert body) {
        Principal admin = principals.resolve(authentication);
        return toView(notifications.save(admin, new NotificationService.SettingsInput(
                body.ownerEmails() == null || body.ownerEmails(), body.smtpHost(), body.smtpPort(),
                security(body.smtpSecurity()), body.smtpUsername(), body.smtpPassword(), body.fromAddress(),
                body.fromName())));
    }

    /** Resets the settings: email off, owner emails on, the stored password deleted. Idempotent. */
    @Delete("/notification-settings")
    public HttpResponse<?> resetSettings(Authentication authentication) {
        Principal admin = principals.resolve(authentication);
        notifications.save(admin, new NotificationService.SettingsInput(true, null, null, null, null, null, null,
                null));
        return HttpResponse.noContent();
    }

    // ---- channels ----

    @Get("/notification-events")
    public List<EventView> events(Authentication authentication) {
        principals.resolve(authentication);
        return Arrays.stream(NotificationEvent.values()).filter(NotificationEvent::subscribable)
                .map(e -> new EventView(e.name(), e.description())).toList();
    }

    @Get("/notification-channels")
    public List<ChannelView> channels(Authentication authentication) {
        return notifications.channels(principals.resolve(authentication)).stream()
                .map(V1NotificationsController::toView).toList();
    }

    @Get("/notification-channels/{name}")
    public ChannelView channel(Authentication authentication, @PathVariable String name) {
        return find(principals.resolve(authentication), name).map(V1NotificationsController::toView)
                .orElseThrow(() -> CredrosterException.notFound("notification channel"));
    }

    /** Creates the channel if the name is new, or replaces its address, events and switch. */
    @Put("/notification-channels/{name}")
    public ChannelView putChannel(Authentication authentication, @PathVariable String name,
                                  @Body ChannelUpsert body) {
        Principal admin = principals.resolve(authentication);
        List<NotificationEvent> events = body.events() == null ? List.of() : body.events().stream()
                .map(V1NotificationsController::event).toList();
        NotificationService.ChannelInput input = new NotificationService.ChannelInput(name, body.address(), events,
                body.enabled() == null || body.enabled());
        Optional<NotificationChannel> existing = find(admin, name);
        NotificationChannel saved = existing.isPresent()
                ? notifications.updateChannel(admin, existing.get().id(), input)
                : notifications.createChannel(admin, input);
        return toView(saved);
    }

    /** Idempotent: deleting a name that does not exist is a no-op. */
    @Delete("/notification-channels/{name}")
    public HttpResponse<?> deleteChannel(Authentication authentication, @PathVariable String name) {
        Principal admin = principals.resolve(authentication);
        find(admin, name).ifPresent(channel -> notifications.deleteChannel(admin, channel.id()));
        return HttpResponse.noContent();
    }

    // ---- helpers ----

    private Optional<NotificationChannel> find(Principal admin, String name) {
        return notifications.channels(admin).stream().filter(c -> c.name().equals(name)).findFirst();
    }

    static SettingsView toView(NotificationSettings s) {
        return new SettingsView(s.ownerEmails(), s.emailConfigured(), s.smtpHost(), s.smtpPort(),
                s.smtpSecurity() == null ? null : s.smtpSecurity().name(), s.smtpUsername(),
                s.smtpPasswordRef() != null, s.fromAddress(), s.fromName());
    }

    static ChannelView toView(NotificationChannel c) {
        return new ChannelView(c.id().toString(), c.name(), c.address(),
                c.eventSet().stream().map(Enum::name).toList(), c.enabled());
    }

    private static NotificationEvent event(String value) {
        try {
            return NotificationEvent.valueOf(value);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw CredrosterException.invalid("Unknown event " + value + ".");
        }
    }

    private static SmtpSecurity security(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return SmtpSecurity.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid("smtpSecurity must be STARTTLS, TLS or NONE.");
        }
    }
}
