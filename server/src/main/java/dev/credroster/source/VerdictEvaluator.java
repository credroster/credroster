package dev.credroster.source;

import java.util.Set;

/** Turns source facts and a spec into a verdict. Pure: no I/O, so all policy lives in one testable place. */
public final class VerdictEvaluator {

    private VerdictEvaluator() {
    }

    /**
     * Least privilege means a credential must not exceed the spec, and it must also be usable, so verifiable
     * credentials must match the spec's scopes exactly.
     */
    public static Verdict evaluate(Set<String> specScopes, Inspection inspection) {
        return switch (inspection.liveness()) {
            case DEAD -> Verdict.DEAD;
            case UNKNOWN -> Verdict.UNKNOWN;
            case LIVE -> inspection.grantedScopes()
                    .map(granted -> granted.equals(specScopes) ? Verdict.VERIFIED : Verdict.VIOLATION)
                    .orElse(Verdict.UNVERIFIABLE);
        };
    }
}
