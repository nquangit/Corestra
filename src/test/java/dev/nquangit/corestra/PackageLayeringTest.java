package dev.nquangit.corestra;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shared packages must not import feature packages (see CLAUDE.md "Layering"). */
class PackageLayeringTest {
    private static final Path ROOT = Path.of("src/main/java/dev/nquangit/corestra");
    private static final List<String> SHARED = List.of("http", "flow", "variable", "auth", "session");
    private static final Pattern FEATURE_IMPORT = Pattern.compile(
            "^import (static )?dev\\.nquangit\\.corestra\\.(access|manual|watch|intel|actions|ui)\\.", Pattern.MULTILINE);

    @Test
    void sharedPackagesDoNotImportFeatures() throws IOException {
        List<String> violations = new ArrayList<>();
        for (String pkg : SHARED) {
            try (Stream<Path> files = Files.walk(ROOT.resolve(pkg))) {
                for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    var matcher = FEATURE_IMPORT.matcher(Files.readString(file));
                    while (matcher.find()) violations.add(ROOT.relativize(file) + " imports " + matcher.group(2));
                }
            }
        }
        assertTrue(violations.isEmpty(), String.join("\n", violations));
    }
}
