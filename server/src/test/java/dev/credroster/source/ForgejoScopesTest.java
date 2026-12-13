package dev.credroster.source;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The scope normalization that makes an exact match possible: it must produce the same canonical set Forgejo stores and
 * reports, so a spec's declared scopes and a token's reported scopes compare equal exactly when they agree.
 */
class ForgejoScopesTest {

    private static Set<String> normalize(String... scopes) {
        return ForgejoScopes.normalize(List.of(scopes));
    }

    @Test
    void writeIncludesReadSoThePairCollapses() {
        assertEquals(Set.of("write:user"), normalize("write:user", "read:user"));
        assertEquals(Set.of("read:user"), normalize("read:user"));
        assertEquals(Set.of("write:user"), normalize("write:user"));
    }

    @Test
    void repositoryIncludesCommitStatus() {
        assertEquals(Set.of("write:repository"), normalize("write:repository", "write:commitstatus",
                "read:commitstatus", "read:repository"));
        assertEquals(Set.of("read:repository"), normalize("read:repository", "read:commitstatus"));
        // Commit status can still stand on its own.
        assertEquals(Set.of("write:commitstatus"), normalize("write:commitstatus", "read:commitstatus"));
    }

    @Test
    void everyWriteCollapsesToAll() {
        assertEquals(Set.of("all"), normalize("write:activitypub", "write:admin", "write:misc", "write:notification",
                "write:organization", "write:package", "write:issue", "write:repository", "write:user"));
        // Commit status is covered by repository, so adding it changes nothing.
        assertEquals(Set.of("all"), normalize("write:activitypub", "write:admin", "write:misc", "write:notification",
                "write:organization", "write:package", "write:issue", "write:repository", "write:user",
                "write:commitstatus"));
    }

    @Test
    void allStaysLiteralAndAbsorbsAnythingItCovers() {
        assertEquals(Set.of("all"), normalize("all"));
        assertEquals(Set.of("all"), normalize("all", "read:user", "write:issue"));
    }

    @Test
    void publicOnlyIsKeptAsASeparateFlag() {
        assertEquals(Set.of("public-only"), normalize("public-only"));
        assertEquals(Set.of("public-only", "all"), normalize("public-only", "all"));
        assertEquals(Set.of("public-only", "write:repository"), normalize("public-only", "write:repository",
                "read:repository"));
    }

    @Test
    void noTokenScopeOnlySurvivesAlone() {
        assertEquals(Set.of("no-token-scope"), normalize("no-token-scope"));
        assertEquals(Set.of("read:user"), normalize("no-token-scope", "read:user"));
    }

    @Test
    void emptyAndUnknownAreDropped() {
        assertEquals(Set.of(), normalize());
        assertEquals(Set.of(), normalize("", "   "));
        assertEquals(Set.of("read:user"), normalize("not-a-scope", "read:user"));
    }
}
