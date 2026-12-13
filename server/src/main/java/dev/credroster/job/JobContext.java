package dev.credroster.job;

import java.util.UUID;

/** What a handler receives. {@code attempt} starts at 1. */
public record JobContext(UUID id, String payload, int attempt) {
}
