package dev.credroster.source;

public record RevokeResult(Status status, String message) {

    public enum Status {
        REVOKED,
        /** The source accepted the request but does not confirm it (GitHub); the next check shows whether it worked. */
        REQUESTED,
        UNSUPPORTED,
        FAILED
    }

    public static RevokeResult revoked() {
        return new RevokeResult(Status.REVOKED, "");
    }

    public static RevokeResult requested() {
        return new RevokeResult(Status.REQUESTED, "");
    }

    public static RevokeResult unsupported() {
        return new RevokeResult(Status.UNSUPPORTED, "source does not support revocation");
    }

    public static RevokeResult failed(String message) {
        return new RevokeResult(Status.FAILED, message);
    }
}
