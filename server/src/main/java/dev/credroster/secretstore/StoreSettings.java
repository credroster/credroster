package dev.credroster.secretstore;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.util.UUID;

/** An organization's backend settings as JSON (see {@link SecretStoreBackend}). */
@MappedEntity("secret_store_settings")
public record StoreSettings(@Id UUID organizationId, String settings) {
}
