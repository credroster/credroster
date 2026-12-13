package dev.credroster.support;

import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import io.micronaut.core.type.Argument;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Calls the browser API as a signed-in test user in a given organization. */
public abstract class ApiTestSupport {

    public static final String ORG_HEADER = TestOrganizationResolver.HEADER;

    @Inject protected OrganizationService orgs;
    @Inject protected TestOrganizations testOrgs;
    @Inject @Client("/") protected HttpClient http;

    protected String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 8);
    }

    /** An organization whose creator is its admin. */
    protected Organization organization(String adminEmail) {
        return testOrgs.withAdmin(adminEmail);
    }

    protected MutableHttpRequest<?> get(String path, String user, String orgCode) {
        return as(HttpRequest.GET(path), user, orgCode, false);
    }

    protected MutableHttpRequest<?> post(String path, Object body, String user, String orgCode) {
        return as(HttpRequest.POST(path, body), user, orgCode, true);
    }

    protected MutableHttpRequest<?> put(String path, Object body, String user, String orgCode) {
        return as(HttpRequest.PUT(path, body), user, orgCode, true);
    }

    private MutableHttpRequest<?> as(MutableHttpRequest<?> request, String user, String orgCode, boolean mutating) {
        if (user != null) {
            request = request.header(TestAuthenticationFetcher.HEADER, user);
        }
        if (orgCode != null) {
            request = request.header(ORG_HEADER, orgCode);
        }
        return mutating ? request.header("X-Requested-With", "credroster") : request;
    }

    @SuppressWarnings("unchecked")
    protected Map<String, Object> json(MutableHttpRequest<?> request) {
        return http.toBlocking().retrieve(request, Map.class);
    }

    @SuppressWarnings("unchecked")
    protected List<Map<String, Object>> jsonList(MutableHttpRequest<?> request) {
        return (List<Map<String, Object>>) (List<?>) http.toBlocking().retrieve(request, Argument.listOf(Map.class));
    }

    /** The entries of the Audit page's first page (newest first). */
    @SuppressWarnings("unchecked")
    protected List<Map<String, Object>> auditEntries(MutableHttpRequest<?> request) {
        return (List<Map<String, Object>>) json(request).get("entries");
    }

    protected HttpResponse<String> raw(MutableHttpRequest<?> request) {
        try {
            return http.toBlocking().exchange(request, String.class);
        } catch (HttpClientResponseException e) {
            @SuppressWarnings("unchecked")
            HttpResponse<String> response = (HttpResponse<String>) (HttpResponse<?>) e.getResponse();
            return response;
        }
    }

    protected HttpStatus status(MutableHttpRequest<?> request) {
        return raw(request).getStatus();
    }

    @SuppressWarnings("unchecked")
    protected static Map<String, Object> section(Map<String, Object> settings, String name) {
        return (Map<String, Object>) settings.get(name);
    }
}
