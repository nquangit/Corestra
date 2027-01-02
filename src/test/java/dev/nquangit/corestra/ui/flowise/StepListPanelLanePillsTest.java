package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.manual.ManualRunProgress;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import java.awt.Color;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class StepListPanelLanePillsTest {
    private static List<ManualRunProgress.Status> done(int n) {
        List<ManualRunProgress.Status> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(new ManualRunProgress.Status(ManualRunProgress.State.COMPLETED, 1, 200, ""));
        return out;
    }
    private static List<String> names(int n) {
        List<String> out = new ArrayList<>(); for (int i = 0; i < n; i++) out.add("actor" + i); return out;
    }
    /** Every tooltip reachable by hovering the pills (incl. "+N"). */
    private static Set<String> hovered(JComponent pills) {
        Set<String> tips = new HashSet<>();
        for (int y = 0; y < pills.getHeight(); y += 3)
            for (int x = 0; x < pills.getWidth(); x += 3) {
                var e = new MouseEvent(pills, MouseEvent.MOUSE_MOVED, 0, 0, x, y, 0, false);
                String tip = pills.getToolTipText(e);
                if (tip != null && !tip.equals(pills.getToolTipText())) tips.add(tip);
            }
        return tips;
    }

    @Test void manyActorsWrapToTwoLinesAndOverflowFoldsIntoAPlusPillListingTheRest() {
        var pills = StepListPanel.lanePills(done(8), List.of(Color.BLUE), names(8), 0, false, null);
        int one = StepListPanel.lanePills(done(3), List.of(Color.BLUE), names(3), 0, false, null).getPreferredSize().height;
        assertTrue(pills.getPreferredSize().height > one * 3 / 2, "8 actors reserve two lines");
        assertTrue(pills.getPreferredSize().width < 60, "preferred width never forces the row wider");

        pills.setSize(120, pills.getPreferredSize().height); // far too narrow: some pills fold into "+N"
        String all = String.join(" | ", hovered(pills));
        for (int i = 0; i < 8; i++) assertTrue(all.contains("actor" + i + ": "), "actor" + i + " reachable in " + all);

        pills.setSize(1000, pills.getPreferredSize().height); // wide: every actor has its own pill
        assertEquals(8, hovered(pills).size());
    }

    @Test void actorsOfOneNameShowTheirCompanyAndOthersDoNot() {
        var labels = StepListPanel.pillNames(List.of("maker · ACME Corp", "maker · GLOBEX Ltd", "checker · GLOBEX Ltd"));
        assertEquals(List.of("maker ACME Corp", "maker GLOBEX Ltd", "checker"), labels.getFirst());
        assertTrue(labels.contains(List.of("maker ACME…", "maker GLOB…", "checker")), labels.toString());
        assertTrue(labels.contains(List.of("mak ACME", "mak GLOB", "checker")), labels.toString());
        assertFalse(labels.contains(List.of("ACME Corp", "GLOBEX Ltd", "checker")), "a company beside a name hides whose company that one has");
        assertTrue(StepListPanel.pillNames(List.of("maker · ACME Corp", "maker · GLOBEX Ltd")).contains(List.of("ACME Corp", "GLOBEX Ltd")), "one name: only the company differs");
        assertEquals(List.of("maker", "maker", "checker"), labels.getLast());
        assertEquals(List.of(List.of("maker", "checker")), StepListPanel.pillNames(List.of("maker · ACME Corp", "checker · GLOBEX Ltd")));
        assertEquals(List.of("maker", "maker ACME Corp"), StepListPanel.pillNames(List.of("maker", "maker · ACME Corp")).getFirst());
    }

    @Test void twoMakersAndTwoCheckersKeepTheFirstLettersOfBoth() {
        var labels = StepListPanel.pillNames(List.of("maker · ACME Corp", "maker · GLOBEX Ltd", "checker · ACME Corp", "checker · GLOBEX Ltd", "admin"));
        assertTrue(labels.contains(List.of("ma ACM", "ma GLO", "ch ACM", "ch GLO", "adm")), labels.toString());
        for (var shown : labels.subList(0, labels.size() - 1)) assertEquals(5, new HashSet<>(shown).size(), shown.toString());
        for (var shown : StepListPanel.pillNames(List.of("maker · ACME", "manager · ACME", "maker · GLOBEX", "manager · GLOBEX")))
            assertTrue(new HashSet<>(shown).size() == 4 || shown.equals(List.of("maker", "manager", "maker", "manager")), shown.toString());
    }

    @Test void aCompanyIsNeverCutUntilTwoReadTheSame() {
        for (var names : List.of(List.of("maker · ACME Bank", "maker · ACME Corp"), List.of("maker · Công ty TNHH ABC", "maker · Công ty TNHH XYZ"),
                List.of("maker · Northwind1", "maker · Northwind2"), List.of("maker · ACME", "maker")))
            for (var labels : StepListPanel.pillNames(names))
                assertTrue(labels.equals(List.of("maker", "maker")) || !labels.get(0).equals(labels.get(1)), labels.toString());
        var alike = StepListPanel.pillNames(List.of("maker · Công ty TNHH ABC", "maker · Công ty TNHH XYZ"));
        assertEquals(List.of("maker Công ty TNHH ABC", "maker Công ty TNHH XYZ"), alike.getFirst());
        assertTrue(alike.contains(List.of("maker …ABC", "maker …XYZ")), alike.toString());
    }
}
