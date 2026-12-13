package dev.credroster.source;

import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.util.Map;
import java.util.Set;

/**
 * Gitea access tokens. The behaviour is shared with Forgejo (same API); see {@link GiteaFamilySource}. Gitea does not
 * verify scopes: listing a token's scopes needs the owner's password (basic auth), which Credroster never has, so its
 * credentials are always attested. The base URL setting is the instance's API root (for example
 * {@code https://gitea.example.com/api/v1}); empty means gitea.com.
 */
@Singleton
public class GiteaSource extends GiteaFamilySource {

    public static final String ID = "gitea";
    private static final String DEFAULT_API = "https://gitea.com/api/v1";

    public GiteaSource(SourceHttp http, ObjectMapper json) {
        super(http, json, ID, "Gitea", DEFAULT_API, Set.of(), Set.of(), Map.of());
    }
}
