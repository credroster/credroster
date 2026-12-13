package dev.credroster.source;

import java.util.List;

public record SpecCheck(List<String> problems) {

    public static SpecCheck ok() {
        return new SpecCheck(List.of());
    }

    public static SpecCheck problems(List<String> problems) {
        return new SpecCheck(problems);
    }

    public boolean valid() {
        return problems.isEmpty();
    }
}
