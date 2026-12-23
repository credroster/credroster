package dev.credroster.source;

import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

/** OpenBao tokens. See {@link VaultFamilySource}. */
@Singleton
public class OpenBaoSource extends VaultFamilySource {

    public static final String ID = "openbao";

    public OpenBaoSource(SourceHttp http, ObjectMapper json) {
        super(http, json, ID, "OpenBao", "OpenBao", "bao");
    }
}
