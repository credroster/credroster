package dev.credroster.credential;

import dev.credroster.org.OrganizationUser;
import dev.credroster.org.OrganizationUserRepository;
import dev.credroster.source.SourceConfigService;
import dev.credroster.source.SourceDestination;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecRepository;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.runtime.server.event.ServerStartupEvent;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;
import java.util.UUID;

/**
 * Decides whether Credroster may send a credential's value to its source (finding 2026-12-03/02).
 *
 * <p>Each credential is pinned to its source's destination ({@link SourceDestination}) when its value is added. If an
 * admin, or an admin API key, then points the source somewhere else, a <b>person's</b> value is no longer sent: no
 * checks, no revocation calls, until the person confirms the new address. Applications still read it as before. An
 * <b>identity's</b> value follows the source, since admins can reveal identity values anyway.
 */
@Singleton
public class DestinationPins implements ApplicationEventListener<ServerStartupEvent> {

    private static final Logger LOG = LoggerFactory.getLogger(DestinationPins.class);

    /** The reason shown on a credential while Credroster holds its value back. */
    public static final String HELD = "not checked: its source's address changed since the value was added. "
            + "Its owner must confirm the new address before Credroster sends the value there.";

    private final CredentialRepository credentials;
    private final CredentialSpecRepository specs;
    private final OrganizationUserRepository users;
    private final SourceConfigService sourceConfig;

    public DestinationPins(CredentialRepository credentials, CredentialSpecRepository specs,
                           OrganizationUserRepository users, SourceConfigService sourceConfig) {
        this.credentials = credentials;
        this.specs = specs;
        this.users = users;
        this.sourceConfig = sourceConfig;
    }

    /** The current destination of a source in an organization. */
    public String current(UUID organizationId, String source) {
        return SourceDestination.fingerprint(sourceConfig.get(organizationId, source));
    }

    /** Whether the credential's value is held back: a person's value whose source now points somewhere else. */
    public boolean held(Credential credential, CredentialSpec spec) {
        if (credential.destination() == null || credential.destination().equals(current(credential.organizationId(),
                spec.source()))) {
            return false;
        }
        return !isIdentity(credential.userId());
    }

    /**
     * The credential to go on with when Credroster may send its value to the source now, or empty when the value must be
     * held back. An identity's credential is re-pinned to the new destination (and saved).
     */
    public Optional<Credential> mayContact(Credential credential, CredentialSpec spec) {
        String now = current(credential.organizationId(), spec.source());
        if (credential.destination() == null || credential.destination().equals(now)) {
            return Optional.of(credential);
        }
        if (isIdentity(credential.userId())) {
            credentials.updateDestination(credential.id(), now);
            return Optional.of(credential.withDestination(now));
        }
        return Optional.empty();
    }

    /** Pins the credential to its source's current destination: its owner agreed to send the value there. */
    public Credential confirm(Credential credential, CredentialSpec spec) {
        String now = current(credential.organizationId(), spec.source());
        credentials.updateDestination(credential.id(), now);
        return credential.withDestination(now);
    }

    /** Pins credentials from before destinations were recorded to their source's current settings. */
    @Override
    public void onApplicationEvent(ServerStartupEvent event) {
        int pinned = 0;
        for (Credential c : credentials.findByDestinationIsNull()) {
            Optional<CredentialSpec> spec = specs.findById(c.specId());
            if (spec.isPresent()) {
                credentials.updateDestination(c.id(), current(c.organizationId(), spec.get().source()));
                pinned++;
            }
        }
        if (pinned > 0) {
            LOG.info("pinned {} credentials to their source's current address", pinned);
        }
    }

    private boolean isIdentity(UUID userId) {
        return users.findById(userId).map(OrganizationUser::isIdentity).orElse(false);
    }
}
