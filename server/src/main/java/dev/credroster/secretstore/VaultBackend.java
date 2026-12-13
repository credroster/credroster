package dev.credroster.secretstore;

import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import jakarta.inject.Singleton;

import java.time.Clock;

/** HashiCorp Vault (including Vault Enterprise and HCP Vault, with namespaces), KV version 2. */
@Singleton
public class VaultBackend extends KvBackend {

    public VaultBackend(@Client HttpClient http, OutboundUrlGuard guard, Clock clock) {
        super(http, guard, clock);
    }

    @Override
    public String type() {
        return "vault";
    }

    @Override
    public String displayName() {
        return "HashiCorp Vault";
    }

    @Override
    protected boolean namespaces() {
        return true;
    }
}
