package dev.credroster.source;

import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

/** HashiCorp Vault tokens. See {@link VaultFamilySource}. */
@Singleton
public class VaultSource extends VaultFamilySource {

    public static final String ID = "vault";

    public VaultSource(SourceHttp http, ObjectMapper json) {
        super(http, json, ID, "Vault", "HashiCorp Vault", "vault");
    }
}
