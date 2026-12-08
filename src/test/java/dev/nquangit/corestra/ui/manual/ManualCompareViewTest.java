package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.manual.ManualMark;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ManualCompareViewTest {
    @Test
    void comparesTwoLanesKeepsMarksAndSendsSelectedStepToComparer() {
        FlowStep step = new FlowStep("s1", "Order", true, "", new StoredRequestTemplate("GET", "https", "x.test", 443, "/", List.of(), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        byte[] a = "HTTP/1.1 200 OK\r\n\r\nA".getBytes(StandardCharsets.ISO_8859_1);
        byte[] b = "HTTP/1.1 200 OK\r\n\r\nBB".getBytes(StandardCharsets.ISO_8859_1);
        List<byte[][]> sent = new ArrayList<>();
        Map<String, ManualMark> marks = new HashMap<>();
        ManualCompareView view = new ManualCompareView((x, y) -> sent.add(new byte[][]{x, y}));

        view.setData(List.of(step), List.of(new ManualCompareView.LaneData("a", "Alice", Map.of("s1", a)),
                new ManualCompareView.LaneData("b", "Bob", Map.of("s1", b))), marks);

        assertEquals(1, view.rows().size());
        assertEquals(1, view.rows().getFirst().deltaLength());
        javax.swing.JTable table = findTable(view);
        table.setValueAt(ManualMark.Kind.VULNERABLE, 0, 7);
        table.setValueAt("Bob sees Alice", 0, 8);
        assertEquals(new ManualMark(ManualMark.Kind.VULNERABLE, "Bob sees Alice"), marks.get("s1"));
        assertEquals("different", table.getValueAt(0, 6));

        table.setRowSelectionInterval(0, 0);
        view.diffSelected();
        assertEquals(1, sent.size());
        assertArrayEquals(a, sent.getFirst()[0]);
        assertArrayEquals(b, sent.getFirst()[1]);
    }

    private static javax.swing.JTable findTable(java.awt.Container root) {
        for (java.awt.Component c : root.getComponents()) {
            if (c instanceof javax.swing.JTable t) return t;
            if (c instanceof java.awt.Container k) { var t = findTable(k); if (t != null) return t; }
        }
        return null;
    }
}
