package dev.nquangit.corestra;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Shared packages must not use feature packages (see CLAUDE.md "Layering"): neither by import nor by a fully-qualified
 * name in code (comments are ignored).
 */
class PackageLayeringTest {
    private static final Path ROOT = Path.of("src/main/java/dev/nquangit/corestra");
    private static final List<String> SHARED = List.of("http", "flow", "variable", "auth", "session");
    private static final Pattern FEATURE_REFERENCE = Pattern.compile(
            "\\bdev\\.nquangit\\.corestra\\.(access|manual|watch|intel|actions|ui)\\.");
    private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);
    /** shortcut: known violations, removed in wave 2 (file → feature package). */
    private static final Set<String> KNOWN = Set.of(
            "session/SessionManager.java -> access",
            "session/SessionManager.java -> ui",
            "flow/execution/StepExecutor.java -> manual");

    @Test
    void sharedPackagesDoNotUseFeatures() throws IOException {
        List<String> violations = new ArrayList<>();
        for (String reference : references()) if (!KNOWN.contains(reference)) violations.add(reference);
        assertTrue(violations.isEmpty(), String.join("\n", violations));
    }

    @Test
    void fullyQualifiedNamesAreCaughtAndCommentsIgnored() {
        assertEquals(Set.of("ui"), features("""
                import java.util.List;
                // see dev.nquangit.corestra.access.Foo
                /** {@link dev.nquangit.corestra.manual.Bar} */
                var x = dev.nquangit.corestra.ui.component.UniqueLabels.of(names);
                """));
        assertEquals(Set.of("access"), features("import static dev.nquangit.corestra.access.X.y;"));
    }

    private static Set<String> references() throws IOException {
        Set<String> out = new TreeSet<>();
        for (String pkg : SHARED) {
            try (Stream<Path> files = Files.walk(ROOT.resolve(pkg))) {
                for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    String name = ROOT.relativize(file).toString().replace('\\', '/');
                    for (String feature : features(Files.readString(file))) out.add(name + " -> " + feature);
                }
            }
        }
        return out;
    }

    private static Set<String> features(String source) {
        Set<String> out = new TreeSet<>();
        var matcher = FEATURE_REFERENCE.matcher(COMMENTS.matcher(source).replaceAll(" "));
        while (matcher.find()) out.add(matcher.group(1));
        return out;
    }
}
