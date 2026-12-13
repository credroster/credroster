package dev.credroster.adminapi;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

/**
 * Request and response bodies of the versioned admin API ({@code /api/v1/admin}). These are the <b>stable public
 * contract</b> for automation (Terraform), kept deliberately separate from the browser API's {@code ApiDtos} so the
 * web app's private API stays free to change. They are keyed by natural key (a spec's {@code key}), not by server id.
 */
public final class V1Dtos {

    private V1Dtos() {
    }

    /** A credential spec as the versioned API returns it. */
    @Serdeable
    public record SpecView(String id, String key, String name, String source, @Nullable String description,
                           @Nullable String instructions, List<String> scopes, boolean allowUnverified,
                           boolean revokeReplaced, boolean archived) {
    }

    /**
     * The desired state of a spec, sent to {@code PUT /specs/{key}}. {@code name} is required; {@code source} is
     * required when creating and fixed once set. Omitted optional fields take their defaults ({@code allowUnverified}
     * false, {@code revokeReplaced} true).
     */
    @Serdeable
    public record SpecUpsert(@Nullable String name, @Nullable String source, @Nullable String description,
                             @Nullable String instructions, @Nullable List<String> scopes,
                             @Nullable Boolean allowUnverified, @Nullable Boolean revokeReplaced) {
    }
}
