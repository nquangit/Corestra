package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.result.AccessEvidence;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResultsPanelTest {
    @Test
    void selectedResultShowsRawEvidenceAndWrapsLongLines() throws Exception {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveResult(new AccessTestResult(
                "result-1", "case-1", RunStatus.COMPLETED, Verdict.REVIEW, "review",
                1L, 2L, "", "", List.of()));
        repository.saveEvidence(new AccessEvidence(
                "case-1", "result-1",
                "GET / HTTP/1.1\nAuthorization: Bearer raw-request-token",
                "GET / HTTP/1.1\nAuthorization: <redacted>",
                "HTTP/1.1 200 OK\n\nraw-response-token",
                "HTTP/1.1 200 OK\n\n<redacted>",
                2L));

        ResultsPanel panel = new ResultsPanel(new AccessUiController(repository));
        SwingUtilities.invokeAndWait(() -> find(panel, JTable.class).setRowSelectionInterval(0, 0));

        List<JTextArea> textAreas = findAll(panel, JTextArea.class);
        assertTrue(textAreas.stream().anyMatch(area -> area.getText().contains("raw-request-token")));
        assertTrue(textAreas.stream().anyMatch(area -> area.getText().contains("raw-response-token")));
        assertFalse(textAreas.stream().anyMatch(area -> area.getText().contains("<redacted>")));
        assertTrue(textAreas.stream().allMatch(JTextArea::getLineWrap));
        assertTrue(textAreas.stream().allMatch(JTextArea::getWrapStyleWord));
    }

    private static <T extends Component> T find(Container root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            if (child instanceof Container nested) {
                T found = find(nested, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <T extends Component> List<T> findAll(Container root, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) found.add(type.cast(child));
            if (child instanceof Container nested) found.addAll(findAll(nested, type));
        }
        return found;
    }
}
