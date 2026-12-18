package dev.credroster.team;

import dev.credroster.org.Identity;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.security.authentication.Authentication;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * What makes a team: the claim to read (the group claims when {@code claim} is null) and the prefix a value must start
 * with (every value when blank). Values are compared as admin groups are: a top-level path loses its slash
 * ({@code /team-payments} is {@code team-payments}), a nested one keeps its full path, so whoever can create a subgroup
 * somewhere cannot make or join a team by naming it like one.
 */
public record TeamRule(boolean enabled, @Nullable String claim, @Nullable String prefix) {

    public static final TeamRule OFF = new TeamRule(false, null, null);
    static final int MAX_KEY = 40;
    private static final Pattern NOT_KEY = Pattern.compile("[^a-z0-9]+");

    static TeamRule of(TeamSettings settings) {
        return new TeamRule(settings.enabled(), blankToNull(settings.claim()), blankToNull(settings.prefix()));
    }

    /** The values in a sign-in's claims that make teams, sorted and without repeats. */
    public List<String> values(Authentication authentication) {
        if (!enabled) {
            return List.of();
        }
        Collection<?> raw = claim == null ? Identity.groups(authentication) : asList(authentication.getAttributes()
                .get(claim));
        return filter(raw);
    }

    /** Of these values, the ones that make teams now (the rule may have changed since they were collected). */
    public List<String> filter(Collection<?> raw) {
        if (!enabled) {
            return List.of();
        }
        TreeSet<String> values = new TreeSet<>();
        for (Object v : raw) {
            String value = normalize(v);
            if (value != null && matches(value)) {
                values.add(value);
            }
        }
        return List.copyOf(values);
    }

    /** Whether a normalized value makes a team. */
    public boolean matches(String value) {
        return enabled && !value.isBlank() && (prefix == null || value.startsWith(prefix))
                && (prefix == null || value.length() > prefix.length());
    }

    /** A value as the rule compares it: trimmed, with a top-level path's slash removed. Null for nothing. */
    public static @Nullable String normalize(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.toString().trim();
        return trimmed.isEmpty() ? null : Identity.topLevelName(trimmed);
    }

    /** The key a new team for this value gets, before making it unique: the value without the prefix, as a slug. */
    String keyFor(String value) {
        String rest = prefix != null && value.startsWith(prefix) && value.length() > prefix.length()
                ? value.substring(prefix.length()) : value;
        String key = NOT_KEY.matcher(rest.toLowerCase(Locale.ROOT)).replaceAll("-").replaceAll("^-+|-+$", "");
        if (key.length() > MAX_KEY) {
            key = key.substring(0, MAX_KEY).replaceAll("-+$", "");
        }
        return key.isEmpty() ? "team" : key;
    }

    private static Collection<?> asList(@Nullable Object claimValue) {
        if (claimValue instanceof Collection<?> values) {
            return values;
        }
        List<Object> one = new ArrayList<>();
        if (claimValue != null) {
            one.add(claimValue);
        }
        return one;
    }

    private static @Nullable String blankToNull(@Nullable String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
