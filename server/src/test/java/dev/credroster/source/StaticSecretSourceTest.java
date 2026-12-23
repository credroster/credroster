package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StaticSecretSourceTest {

    private static final StaticSecretSource SOURCE = new StaticSecretSource();
    private static final SourceSettings NONE = SourceSettings.empty("static");

    private static CredentialSpec spec(String instructions) {
        return new CredentialSpec(UUID.randomUUID(), UUID.randomUUID(), "DB password", "db-password", "static",
                null, instructions, "", true, null, Instant.EPOCH, true, null);
    }

    @Test
    void anyValueIsLiveAndAttested() {
        Inspection i = SOURCE.inspect(SecretValue.of("hunter2"), NONE);
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.empty(), i.grantedScopes());
        assertEquals(Optional.empty(), i.expiresAt());
        assertEquals(Optional.empty(), i.sourceSubject());
        assertEquals(Verdict.UNVERIFIABLE, VerdictEvaluator.evaluate(Set.of(), i));
    }

    @Test
    void itHasNoCapabilitiesSoSpecsHaveNoScopesAndNothingIsRevoked() {
        assertTrue(SOURCE.descriptor().capabilities().isEmpty());
        assertTrue(SOURCE.checkSpec(spec(null), NONE).valid());
        assertFalse(SOURCE.canRevoke(NONE));
        assertEquals(RevokeResult.Status.UNSUPPORTED, SOURCE.revoke(SecretValue.of("x"), NONE).status());
    }

    @Test
    void theGuideSaysTheValueIsNotChecked() {
        List<GuideStep> steps = SOURCE.guide(spec("Use the reporting user's password."), NONE);
        assertEquals("Use the reporting user's password.", ((GuideStep.Instructions) steps.get(0)).text());
        assertTrue(((GuideStep.Instructions) steps.get(1)).text().contains("cannot check it"));
    }
}
