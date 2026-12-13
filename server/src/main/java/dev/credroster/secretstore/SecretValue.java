package dev.credroster.secretstore;

import java.util.Objects;

/** A secret in memory. It never appears in logs or {@code toString} output. */
public final class SecretValue {

    private final String value;

    private SecretValue(String value) {
        this.value = Objects.requireNonNull(value);
    }

    public static SecretValue of(String value) {
        return new SecretValue(value);
    }

    /** Deliberately named to make every use of the raw value easy to find. */
    public String reveal() {
        return value;
    }

    @Override
    public String toString() {
        return "SecretValue[redacted]";
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SecretValue other && value.equals(other.value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }
}
