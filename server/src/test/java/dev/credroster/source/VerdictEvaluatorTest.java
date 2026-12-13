package dev.credroster.source;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VerdictEvaluatorTest {

    private static final Set<String> SPEC = Set.of("repo:status", "read:packages");

    private static Inspection live(Set<String> scopes) {
        return Inspection.live(Optional.ofNullable(scopes), Optional.empty(), Optional.empty());
    }

    @Test
    void exactMatchIsVerified() {
        assertEquals(Verdict.VERIFIED, VerdictEvaluator.evaluate(SPEC, live(Set.of("read:packages", "repo:status"))));
    }

    @Test
    void extraScopeIsAViolation() {
        assertEquals(Verdict.VIOLATION,
                VerdictEvaluator.evaluate(SPEC, live(Set.of("repo:status", "read:packages", "repo"))));
    }

    @Test
    void missingScopeIsAViolation() {
        assertEquals(Verdict.VIOLATION, VerdictEvaluator.evaluate(SPEC, live(Set.of("repo:status"))));
    }

    @Test
    void unknownScopesAreUnverifiable() {
        assertEquals(Verdict.UNVERIFIABLE, VerdictEvaluator.evaluate(SPEC, live(null)));
    }

    @Test
    void deadAndUnknownLivenessPassThrough() {
        assertEquals(Verdict.DEAD, VerdictEvaluator.evaluate(SPEC, Inspection.dead("no")));
        assertEquals(Verdict.UNKNOWN, VerdictEvaluator.evaluate(SPEC, Inspection.unknown("down")));
    }
}
