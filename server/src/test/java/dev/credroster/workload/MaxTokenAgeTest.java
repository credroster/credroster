package dev.credroster.workload;

import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A policy's maximum token age, judged against the token's issue time and an explicit "now". */
class MaxTokenAgeTest {

    static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");

    static WorkloadTrust policy(Long maxAgeSeconds) {
        return new WorkloadTrust(UUID.randomUUID(), UUID.randomUUID(), "p", "https://i", "aud", "{}", UUID.randomUUID(),
                "", maxAgeSeconds, true, NOW);
    }

    static JWTClaimsSet issued(Duration ago) {
        return new JWTClaimsSet.Builder().issueTime(Date.from(NOW.minus(ago))).build();
    }

    @Test
    void noLimitAcceptsAnyTokenEvenWithoutAnIssueTime() {
        assertTrue(WorkloadIdentityService.youngEnough(policy(null), issued(Duration.ofHours(5)), NOW));
        assertTrue(WorkloadIdentityService.youngEnough(policy(null), new JWTClaimsSet.Builder().build(), NOW));
    }

    @Test
    void aLimitAcceptsTokensIssuedWithinItAndRefusesOlderOnes() {
        WorkloadTrust tenMinutes = policy(600L);
        assertTrue(WorkloadIdentityService.youngEnough(tenMinutes, issued(Duration.ofMinutes(5)), NOW));
        assertTrue(WorkloadIdentityService.youngEnough(tenMinutes, issued(Duration.ofMinutes(10)), NOW), "exactly at the limit");
        assertFalse(WorkloadIdentityService.youngEnough(tenMinutes, issued(Duration.ofMinutes(10).plusSeconds(1)), NOW));
        assertFalse(WorkloadIdentityService.youngEnough(tenMinutes, issued(Duration.ofHours(1)), NOW));
    }

    @Test
    void aLimitRefusesATokenWithoutAnIssueTimeBecauseItsAgeIsUnknown() {
        assertFalse(WorkloadIdentityService.youngEnough(policy(600L), new JWTClaimsSet.Builder().build(), NOW));
    }
}
