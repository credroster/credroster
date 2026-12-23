package dev.credroster.web.api;

import dev.credroster.source.CloudflareSource;
import dev.credroster.source.GitHubSource;
import dev.credroster.source.StaticSecretSource;
import dev.credroster.web.api.ApiDtos.ScopesDto;
import io.micronaut.serde.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceScopesTest {

    @Test
    void freeFormScopesComeWithSuggestions() {
        ScopesDto cloudflare = AdminApiController.scopes(new CloudflareSource(null, ObjectMapper.getDefault()));
        assertTrue(cloudflare.checked());
        assertTrue(cloudflare.groups().isEmpty());
        assertEquals(List.of("User", "Account", "Zone"),
                cloudflare.suggestions().stream().map(ApiDtos.SuggestionGroupDto::label).toList());
    }

    @Test
    void pickedAndUncheckedScopesHaveNoSuggestions() {
        ScopesDto github = AdminApiController.scopes(new GitHubSource(null, ObjectMapper.getDefault()));
        assertFalse(github.groups().isEmpty());
        assertTrue(github.suggestions().isEmpty());
        ScopesDto none = AdminApiController.scopes(new StaticSecretSource());
        assertFalse(none.checked());
        assertTrue(none.suggestions().isEmpty());
    }
}
