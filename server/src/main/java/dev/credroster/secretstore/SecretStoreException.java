package dev.credroster.secretstore;

/** A secret store could not be reached or rejected a call. Messages never contain secret values. */
public class SecretStoreException extends RuntimeException {

    public SecretStoreException(String message, Throwable cause) {
        super(message, cause);
    }

    public SecretStoreException(String message) {
        super(message);
    }
}
