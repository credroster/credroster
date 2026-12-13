package dev.credroster.secretstore;

import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import jakarta.inject.Singleton;

import java.time.Clock;

/**
 * An OpenBao, KV version 2: the platform store when the operator chooses it, or an organization's own store.
 */
@Singleton
public class OpenBaoBackend extends KvBackend {

    public OpenBaoBackend(@Client HttpClient http, OutboundUrlGuard guard, Clock clock) {
        super(http, guard, clock);
    }

    @Override
    public String type() {
        return "bao";
    }

    @Override
    public String displayName() {
        return "OpenBao";
    }

    @Override
    protected boolean namespaces() {
        return false;
    }
}
