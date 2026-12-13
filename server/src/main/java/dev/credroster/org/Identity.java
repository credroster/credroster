package dev.credroster.org;

import io.micronaut.security.authentication.Authentication;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** Who the identity provider says someone is. The email is the key that ties accounts to organization users. */
public record Identity(String email, String name) {

    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    /**
     * The identity the token asserts, or empty when it carries none Credroster will trust. The email drives organization
     * admission and admin, so when {@code requireVerifiedEmail} is set (the default) only the {@code email} claim is
     * used, and only when {@code email_verified} is true: an identity provider that lets a user assert an unverified or
     * self-chosen email (through {@code email} with {@code email_verified=false}, or through {@code preferred_username})
     * must not be able to have that email trusted. When it is unset, the older behaviour applies — the first of
     * {@code email}, {@code preferred_username} or the authentication name that looks like an email, with no
     * verification — for identity providers that genuinely cannot send {@code email_verified}.
     */
    public static Optional<Identity> from(Authentication authentication, boolean requireVerifiedEmail) {
        Map<String, Object> claims = authentication.getAttributes();
        if (requireVerifiedEmail) {
            Object email = claims.get("email");
            if (email != null && isEmail(email.toString()) && isVerified(claims.get("email_verified"))) {
                return Optional.of(identity(claims, email.toString()));
            }
            return Optional.empty();
        }
        for (Object candidate : new Object[]{claims.get("email"), claims.get("preferred_username"),
                authentication.getName()}) {
            if (candidate != null && isEmail(candidate.toString())) {
                return Optional.of(identity(claims, candidate.toString()));
            }
        }
        return Optional.empty();
    }

    private static Identity identity(Map<String, Object> claims, String email) {
        Object name = claims.get("name");
        return new Identity(normalize(email), name == null || name.toString().isBlank() ? normalize(email)
                : name.toString().trim());
    }

    /** The OIDC {@code email_verified} claim, true as a boolean or as the string {@code "true"}. */
    static boolean isVerified(Object claim) {
        if (claim instanceof Boolean verified) {
            return verified;
        }
        return claim != null && "true".equalsIgnoreCase(claim.toString().trim());
    }

    /**
     * The groups and roles the identity provider gave this person, from the {@code groups} claim, the {@code roles}
     * (what Micronaut maps as roles) and Keycloak's {@code realm_access.roles}. A top-level group path such as
     * {@code /credroster-admins} counts as the bare name too; a nested one such as {@code /team-x/credroster-admins} counts
     * only as its full path, so whoever can create a subgroup somewhere in the tree cannot make admins.
     */
    public static Set<String> groups(Authentication authentication) {
        Set<String> groups = new LinkedHashSet<>();
        authentication.getRoles().forEach(r -> add(groups, r));
        Map<String, Object> claims = authentication.getAttributes();
        addAll(groups, claims.get("groups"));
        if (claims.get("realm_access") instanceof Map<?, ?> realm) {
            addAll(groups, realm.get("roles"));
        }
        return groups;
    }

    private static void addAll(Set<String> into, Object claim) {
        if (claim instanceof Collection<?> values) {
            values.forEach(v -> add(into, v));
        } else if (claim != null) {
            add(into, claim);
        }
    }

    private static void add(Set<String> into, Object value) {
        String group = value == null ? "" : value.toString().trim();
        if (group.isEmpty()) {
            return;
        }
        into.add(group);
        into.add(topLevelName(group));
    }

    /**
     * A top-level group path without its leading slash ({@code /credroster-admins} is {@code credroster-admins}); anything
     * else as it is. Used for the token's groups and for the configured admin groups alike.
     */
    public static String topLevelName(String group) {
        String g = group.trim();
        return g.length() > 1 && g.charAt(0) == '/' && g.indexOf('/', 1) < 0 ? g.substring(1) : g;
    }

    public static boolean isEmail(String value) {
        return value != null && EMAIL.matcher(value.trim()).matches();
    }

    public static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
