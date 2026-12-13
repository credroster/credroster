package dev.credroster.source;

/** One step of a guided flow. The frontend decides how to render it. */
public sealed interface GuideStep {

    record Instructions(String text) implements GuideStep {
    }

    record DeepLink(String label, String url) implements GuideStep {
    }

    /** The user is sent to the source and the callback delivers the credential, so nothing is pasted. */
    record OAuthRedirect(String url) implements GuideStep {
    }
}
