package dev.credroster.source;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The Gitea/Forgejo access-token scope vocabulary and its normalization, replicated from Gitea's
 * {@code models/auth/access_token_scope.go} so Credroster can compare a spec's declared scopes to the scopes a token
 * reports. The rules that matter for an exact match:
 *
 * <ul>
 *   <li>Scopes are {@code read:<category>} / {@code write:<category>} over ten categories, plus the specials
 *       {@code all} and {@code public-only} (and {@code no-token-scope}, which only stands on its own).</li>
 *   <li>{@code write:X} includes {@code read:X}, so the pair collapses to {@code write:X}.</li>
 *   <li>{@code write:repository} also includes {@code read:repository}, {@code write:commitstatus} and
 *       {@code read:commitstatus}; {@code read:repository} includes {@code read:commitstatus}.</li>
 *   <li>Granting every write collapses to the literal {@code all}; {@code public-only} is a separate flag.</li>
 * </ul>
 *
 * <p>These produce the canonical set Gitea stores and returns, so {@link #normalize} applied to a spec's scopes and to a
 * token's reported scopes yields sets that are equal exactly when the token matches the spec.
 */
final class ForgejoScopes {

    private ForgejoScopes() {
    }

    static final String ALL = "all";
    static final String PUBLIC_ONLY = "public-only";
    static final String NO_TOKEN = "no-token-scope";

    /** In the order Gitea lists them; the nine that {@code all} covers come first, {@code commitstatus} last. */
    private static final List<String> CATEGORIES = List.of("activitypub", "admin", "misc", "notification",
            "organization", "package", "issue", "repository", "user", "commitstatus");

    /** The write scopes {@code all} stands for (every category except the repository-nested {@code commitstatus}). */
    private static final Set<String> NINE_WRITES = CATEGORIES.stream().filter(c -> !c.equals("commitstatus"))
            .map(c -> "write:" + c).collect(LinkedHashSet::new, Set::add, Set::addAll);

    /** Scopes a spec may pick, grouped so the picker nests {@code read:X} under {@code write:X}. */
    static final Map<String, List<String>> GROUPS;

    /** Every scope a spec may declare (the groups' scopes plus {@code all} and {@code public-only}). */
    static final Set<String> KNOWN;

    /** Scopes that are valid input, including {@code no-token-scope}, which is accepted but not offered in the picker. */
    static final Set<String> VALID;

    static {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String c : CATEGORIES) {
            groups.put("write:" + c, List.of("read:" + c));
        }
        GROUPS = Map.copyOf(groups);
        Set<String> known = new LinkedHashSet<>();
        for (String c : CATEGORIES) {
            known.add("write:" + c);
            known.add("read:" + c);
        }
        known.add(ALL);
        known.add(PUBLIC_ONLY);
        KNOWN = Set.copyOf(known);
        Set<String> valid = new LinkedHashSet<>(known);
        valid.add(NO_TOKEN);
        VALID = Set.copyOf(valid);
    }

    /**
     * Reduces a set of scopes to the canonical form Gitea stores and returns: write absorbs read, repository absorbs
     * commitstatus, every write collapses to {@code all}, and {@code public-only} is kept as a flag. Unknown tokens are
     * dropped (a token from a newer server could name a scope this build does not know; it cannot match a spec anyway).
     */
    static Set<String> normalize(Collection<String> scopes) {
        Set<String> in = new LinkedHashSet<>();
        for (String s : scopes) {
            if (s != null && !s.isBlank()) {
                in.add(s.trim());
            }
        }
        boolean publicOnly = in.contains(PUBLIC_ONLY);
        Set<String> atoms = new LinkedHashSet<>();
        for (String s : in) {
            if (s.equals(ALL)) {
                NINE_WRITES.forEach(w -> atoms.addAll(atomsOf(w)));
            } else if (s.equals(PUBLIC_ONLY) || s.equals(NO_TOKEN)) {
                continue;
            } else if (KNOWN.contains(s)) {
                atoms.addAll(atomsOf(s));
            }
        }
        Set<String> out = new LinkedHashSet<>();
        if (publicOnly) {
            out.add(PUBLIC_ONLY);
        }
        Set<String> covered = new LinkedHashSet<>();
        for (String scope : emissionOrder()) {
            Set<String> a = atomsOf(scope);
            if (atoms.containsAll(a) && !covered.containsAll(a)) {
                out.add(scope);
                covered.addAll(a);
            }
        }
        if (out.containsAll(NINE_WRITES)) {
            out.removeAll(NINE_WRITES);
            out.add(ALL);
        }
        if (out.isEmpty() && in.contains(NO_TOKEN)) {
            out.add(NO_TOKEN);
        }
        return out;
    }

    /** The write-before-read order Gitea emits in, so {@code write:X} is chosen over {@code read:X}. */
    private static List<String> emissionOrder() {
        List<String> order = new java.util.ArrayList<>();
        for (String c : CATEGORIES) {
            order.add("write:" + c);
            order.add("read:" + c);
        }
        return order;
    }

    /** The leaf permissions a scope grants, following Gitea's bitmap implications. */
    private static Set<String> atomsOf(String scope) {
        int colon = scope.indexOf(':');
        String category = scope.substring(colon + 1);
        boolean write = scope.startsWith("write:");
        Set<String> atoms = new LinkedHashSet<>();
        atoms.add("read:" + category);
        if (write) {
            atoms.add("write:" + category);
        }
        if (category.equals("repository")) {
            atoms.add("read:commitstatus");
            if (write) {
                atoms.add("write:commitstatus");
            }
        }
        return atoms;
    }

    /** The canonical set as a sorted, comma-joined string, for messages. */
    static String describe(Set<String> scopes) {
        return String.join(", ", new TreeSet<>(scopes));
    }
}
