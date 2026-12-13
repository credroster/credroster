package dev.credroster.audit.stream;

import dev.credroster.audit.AuditRecord;
import io.micronaut.core.annotation.Nullable;

import java.util.List;

/** Delivers a batch of records to one stream's destination, or throws with a reason safe to show an admin. */
interface StreamSender {

    void send(StreamSettings settings, @Nullable String headerValue, List<AuditRecord> records, List<String> lines)
            throws StreamException;

    class StreamException extends Exception {
        StreamException(String message) {
            super(message);
        }

        StreamException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
