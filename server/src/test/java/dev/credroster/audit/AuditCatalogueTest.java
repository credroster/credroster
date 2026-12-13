package dev.credroster.audit;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The action catalogue in docs/guide/tasks/audit.md lists exactly the actions the code records, with their fields. */
class AuditCatalogueTest {

    @Test
    void theDocumentedCatalogueMatchesTheCode() throws IOException {
        String doc = Files.readString(Path.of("..", "docs", "guide", "tasks", "audit.md"));
        Pattern row = Pattern.compile("^\\| `([A-Z_]+)` \\| [^|]+ \\| ([a-z]+) \\| ([^|]*) \\|$", Pattern.MULTILINE);
        Matcher m = row.matcher(doc);
        Set<String> documented = new LinkedHashSet<>();
        while (m.find()) {
            AuditAction action = AuditAction.valueOf(m.group(1));
            documented.add(action.name());
            Set<String> fields = Arrays.stream(m.group(3).split(","))
                    .map(f -> f.trim().replace("`", "")).filter(f -> !f.isEmpty() && !f.equals("—"))
                    .collect(Collectors.toSet());
            assertEquals(action.fields(), fields, "documented fields of " + action);
            String severity = action.dependsOnData() ? "depends" : action.severity(java.util.Map.of()).label();
            assertEquals(severity, m.group(2), "documented severity of " + action);
        }
        assertEquals(Arrays.stream(AuditAction.values()).map(Enum::name).collect(Collectors.toSet()), documented);
    }
}
