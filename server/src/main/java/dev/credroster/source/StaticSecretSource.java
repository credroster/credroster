package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import jakarta.inject.Singleton;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Secrets that no service can check: a database password, a signing key, a webhook secret. Credroster stores and
 * serves the value but never sends it anywhere, so every value counts as working and is attested by the person who adds
 * it. Nothing reports an expiry or an account, and nothing can revoke it: rotate and revoke it where it is used.
 *
 * <p>Use a source that checks the value whenever one exists; this one gives up the checks that make Credroster useful.
 * There are no settings.
 */
@Singleton
public class StaticSecretSource implements CredentialSource {

    public static final String ID = "static";

    private static final SourceDescriptor DESCRIPTOR = new SourceDescriptor(ID, "Static secret (not checked)",
            CredentialKind.API_KEY, Set.of(), Set.of());

    @Override
    public SourceDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public SpecCheck checkSpec(CredentialSpec spec, SourceSettings settings) {
        return SpecCheck.ok();
    }

    @Override
    public List<GuideStep> guide(CredentialSpec spec, SourceSettings settings) {
        List<GuideStep> steps = new ArrayList<>();
        if (spec.instructions() != null && !spec.instructions().isBlank()) {
            steps.add(new GuideStep.Instructions(spec.instructions()));
        }
        steps.add(new GuideStep.Instructions("Paste the secret below. Credroster cannot check it, so it is stored as "
                + "you give it: make sure it is the right value and that it works."));
        return steps;
    }

    /** Makes no call: the value is taken as working. */
    @Override
    public Inspection inspect(SecretValue value, SourceSettings settings) {
        return new Inspection(Liveness.LIVE, Optional.empty(), Optional.empty(), Optional.empty(),
                "a static secret is not checked");
    }
}
