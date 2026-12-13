package dev.credroster.offboarding;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

/**
 * What offboarding someone did. {@code affected} is the list of applications that read the person's credentials and
 * now need a new owner for them; it was taken before anything was revoked.
 */
@Serdeable
public record OffboardingReport(String userName, @Nullable String email, @Nullable String startedByName,
                                List<CredentialOutcome> credentials, List<TokenOutcome> tokens,
                                List<Affected> affected) {

    /**
     * @param result REVOKED, REQUESTED (asked, the source does not confirm), UNSUPPORTED (revoke it at the source
     *               yourself), FAILED, or ERROR (it could not be revoked in Credroster either)
     */
    @Serdeable
    public record CredentialOutcome(String credentialId, String specName, String source,
                                    @Nullable String sourceSubject, String result, @Nullable String note) {
    }

    @Serdeable
    public record TokenOutcome(String tokenId, String application, boolean revoked) {
    }

    @Serdeable
    public record Affected(String application, String specName, String specKey) {
    }

    /** Credentials Credroster could not revoke at the source: someone has to do it there. */
    public List<CredentialOutcome> needsManualRevocation() {
        return credentials.stream().filter(c -> !c.result().equals("REVOKED") && !c.result().equals("REQUESTED"))
                .toList();
    }
}
