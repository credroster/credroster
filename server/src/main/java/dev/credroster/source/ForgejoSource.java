package dev.credroster.source;

import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.util.Set;

/**
 * Forgejo access tokens. Forgejo shares Gitea's API, so most behaviour is shared; see {@link GiteaFamilySource}. Unlike
 * Gitea, a recent Forgejo lets a token list its own tokens, so Credroster reads the token's scopes and verifies them
 * against the spec; an older Forgejo that still refuses the listing falls back to attested. The base URL setting is the
 * instance's API root (for example {@code https://forgejo.example.com/api/v1}); empty means Codeberg, the flagship
 * public Forgejo instance.
 */
@Singleton
public class ForgejoSource extends GiteaFamilySource {

    public static final String ID = "forgejo";
    private static final String DEFAULT_API = "https://codeberg.org/api/v1";

    public ForgejoSource(SourceHttp http, ObjectMapper json) {
        super(http, json, ID, "Forgejo", DEFAULT_API, Set.of(Capability.INTROSPECT_SCOPES), ForgejoScopes.KNOWN,
                ForgejoScopes.GROUPS);
    }
}
