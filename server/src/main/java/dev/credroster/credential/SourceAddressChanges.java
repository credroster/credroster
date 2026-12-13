package dev.credroster.credential;

import dev.credroster.notification.Notifications;
import dev.credroster.org.OrganizationUserRepository;
import dev.credroster.source.SourceDestinationChanged;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecRepository;
import io.micronaut.context.event.ApplicationEventListener;
import jakarta.inject.Singleton;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * When an admin points a source somewhere else, tells the owners whose values Credroster now holds back, so they can
 * confirm the new address (or ask why it changed), and gives the admins a notice with the count.
 */
@Singleton
public class SourceAddressChanges implements ApplicationEventListener<SourceDestinationChanged> {

    private final CredentialSpecRepository specs;
    private final CredentialRepository credentials;
    private final OrganizationUserRepository users;
    private final Notifications notifications;

    public SourceAddressChanges(CredentialSpecRepository specs, CredentialRepository credentials,
                                OrganizationUserRepository users, Notifications notifications) {
        this.specs = specs;
        this.credentials = credentials;
        this.users = users;
        this.notifications = notifications;
    }

    @Override
    public void onApplicationEvent(SourceDestinationChanged event) {
        Map<UUID, CredentialSpec> bySpec = specs.findByOrganizationIdAndSource(event.organizationId(), event.source())
                .stream().collect(Collectors.toMap(CredentialSpec::id, Function.identity()));
        if (bySpec.isEmpty()) {
            return;
        }
        Map<UUID, List<String>> byOwner = new LinkedHashMap<>();
        Map<UUID, Boolean> person = new LinkedHashMap<>();
        for (Credential c : credentials.findBySpecIdInAndStateIn(bySpec.keySet(),
                EnumSet.of(CredentialState.PENDING, CredentialState.ACTIVE, CredentialState.DEGRADED))) {
            if (c.valueReference() == null || c.destination() == null || c.destination().equals(event.destination())) {
                continue;
            }
            boolean isPerson = person.computeIfAbsent(c.userId(),
                    id -> users.findById(id).map(u -> !u.isIdentity() && u.isActive()).orElse(false));
            if (isPerson) {
                byOwner.computeIfAbsent(c.userId(), k -> new ArrayList<>()).add(bySpec.get(c.specId()).name());
            }
        }
        if (!byOwner.isEmpty()) {
            notifications.sourceAddressChanged(event.organizationId(), event.displayName(), event.hosts(), byOwner);
        }
    }
}
