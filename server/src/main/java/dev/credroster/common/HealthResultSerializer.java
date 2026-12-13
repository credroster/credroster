package dev.credroster.common;

import io.micronaut.core.type.Argument;
import io.micronaut.management.health.indicator.HealthResult;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import jakarta.inject.Singleton;

import java.io.IOException;

/**
 * Writes {@code /health} without empty fields. Credroster sends nulls everywhere else (serialization inclusion ALWAYS),
 * so an anonymous probe, which sees the status only, got {@code {"name":null,"status":"UP","details":null}}.
 */
@Singleton
public final class HealthResultSerializer implements Serializer<HealthResult> {

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends HealthResult> type,
                          HealthResult value) throws IOException {
        Encoder object = encoder.encodeObject(type);
        if (value.getName() != null) {
            object.encodeKey("name");
            object.encodeString(value.getName());
        }
        object.encodeKey("status");
        object.encodeString(value.getStatus().getName());
        Object details = value.getDetails();
        if (details != null) {
            object.encodeKey("details");
            @SuppressWarnings("unchecked")
            Argument<Object> detailsType = (Argument<Object>) Argument.of(details.getClass());
            context.findSerializer(detailsType).createSpecific(context, detailsType)
                    .serialize(object, context, detailsType, details);
        }
        object.finishStructure();
    }
}
