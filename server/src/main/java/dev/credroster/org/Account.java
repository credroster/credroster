package dev.credroster.org;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/** Someone who signed in through the public login. Organization membership is separate (see {@link MembershipService}). */
@MappedEntity("account")
public record Account(@Id UUID id, String email, String name, Instant createdAt) {
}
