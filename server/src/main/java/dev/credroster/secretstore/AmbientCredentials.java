package dev.credroster.secretstore;

import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

/**
 * Whether secret stores may sign in as Credroster itself: the AWS credential chain, an Azure managed or workload
 * identity, the Google metadata server. Those identities belong to the deployment, not to an organization. On by
 * default; {@code credroster.secret-stores.ambient-credentials=false} turns them off.
 */
@Singleton
public class AmbientCredentials {

    private final boolean allowed;

    @jakarta.inject.Inject
    public AmbientCredentials(@Value("${credroster.secret-stores.ambient-credentials:}") String explicit) {
        this(explicit.isBlank() || Boolean.parseBoolean(explicit.trim()));
    }

    public AmbientCredentials(boolean allowed) {
        this.allowed = allowed;
    }

    public boolean allowed() {
        return allowed;
    }

    /** Refuses unless the deployment allows signing in as itself. {@code what} names the method for the message. */
    public void require(String what) {
        if (!allowed) {
            throw new SecretStoreException(what + " is turned off on this Credroster. Use credentials of your own, or "
                    + "ask the operator to set credroster.secret-stores.ambient-credentials=true.");
        }
    }
}
