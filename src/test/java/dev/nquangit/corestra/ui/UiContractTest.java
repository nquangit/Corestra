package dev.nquangit.corestra.ui;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the UI kit replaced must not come back in the screens (comments are ignored). A ceiling only goes down: lower it
 * when you remove a use, never raise it.
 */
class UiContractTest {
    private static final Path UI = Path.of("src/main/java/dev/nquangit/corestra/ui");
    private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);

    @Test
    void questionsNameWhatTheirButtonsDo() throws IOException {
        // MessageDialogs.confirm(parent, message, title, "Delete 3 rows", "Keep")
        assertEquals(Map.of(), uses("showConfirmDialog\\(|JOptionPane\\.show\\w+\\("));
    }

    @Test
    void sectionsHaveNoTitledBorder() throws IOException {
        assertEquals(Map.of(), uses("createTitledBorder\\(|new TitledBorder\\(")); // Section, or a plain heading
    }

    @Test
    void plainButtonsAndHandMadeColoursOnlyGetFewer() throws IOException {
        ceiling(12, "new JButton\\(", "StyledButton");
        ceiling(100, "new (?:java\\.awt\\.)?Color\\(", "UiPalette");
    }

    private static void ceiling(int most, String pattern, String instead) throws IOException {
        Map<String, Integer> uses = uses(pattern);
        int now = uses.values().stream().mapToInt(Integer::intValue).sum();
        assertTrue(now <= most, now + " uses, at most " + most + ": use " + instead + " instead.\n" + uses);
    }

    /** Uses per file outside the kit itself. */
    private static Map<String, Integer> uses(String pattern) throws IOException {
        Pattern wanted = Pattern.compile("\\b(?:" + pattern + ")");
        Map<String, Integer> out = new TreeMap<>();
        List<Path> files;
        try (Stream<Path> all = Files.walk(UI)) {
            files = all.filter(file -> file.toString().endsWith(".java") && !file.startsWith(UI.resolve("component"))).toList();
        }
        assertTrue(files.size() > 50, "run from the project folder");
        for (Path file : files) {
            int count = (int) wanted.matcher(COMMENTS.matcher(Files.readString(file)).replaceAll(" ")).results().count();
            if (count > 0) out.put(UI.relativize(file).toString().replace('\\', '/'), count);
        }
        return out;
    }
}
