package dev.credroster.exchange;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.util.UUID;

@MappedEntity("exchange_token_spec")
public record ExchangeTokenSpec(@Id UUID id, UUID exchangeTokenId, UUID specId) {
}
