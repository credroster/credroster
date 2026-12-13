package dev.credroster.review;

import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.Map;

/**
 * How a review ended, written at close.
 *
 * @param counts            items per status
 * @param unanswered        owners who answered none of their items
 * @param revokedWhileInUse credentials revoked at the deadline that applications had read in the day before it: the
 *                          first things to replace
 */
@Serdeable
public record ReviewSummary(Map<String, Long> counts, List<String> unanswered, List<RevokedInUse> revokedWhileInUse) {

    @Serdeable
    public record RevokedInUse(String owner, String spec, List<String> applications) {
    }
}
