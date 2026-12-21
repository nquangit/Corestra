package dev.nquangit.corestra.ui.project;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProjectPanelExportFileTest {
    @Test
    void exportReplacesTheFileWholeAndLeavesNoTempFile(@TempDir Path dir) throws Exception {
        Path target = dir.resolve("project.json");
        Files.writeString(target, "old content that is longer than the new one", StandardCharsets.UTF_8);

        ProjectPanel.writeAtomically(target, "{\"new\":true}");

        assertEquals("{\"new\":true}", Files.readString(target, StandardCharsets.UTF_8));
        try (var files = Files.list(dir)) {
            assertEquals(1, files.count());
        }
    }
}
