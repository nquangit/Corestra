package dev.nquangit.corestra.ui.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.CorestraLog.Area;
import dev.nquangit.corestra.diagnostics.CorestraLog.Level;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class LogPanelTest {
    private static CorestraLog sampleLog() {
        CorestraLog log = new CorestraLog(100, Clock.fixed(Instant.parse("2026-12-10T08:15:30.125Z"), ZoneOffset.UTC));
        log.setRecordLevel(Level.DEBUG);
        log.log(Level.ERROR, Area.FLOWISE, "Login › Get token", "Status 500\nbody follows", "status       500", "F-1");
        log.log(Level.INFO, Area.SESSION, "alice", "re-login done", "", "L-4");
        log.log(Level.WARN, Area.SESSION, "alice", "re-auth failed", "", "L-4");
        log.log(Level.WARN, Area.SESSION, "alice", "re-auth failed", "", "L-4");
        log.log(Level.DEBUG, Area.AUTH, "", "token parsed", "", "");
        return log;
    }

    @Test
    void columnsFiltersDetailAndUnseenCount() throws Exception {
        CorestraLog log = sampleLog();
        AtomicLong unseen = new AtomicLong(-1);
        SwingUtilities.invokeAndWait(() -> {
            LogPanel panel = new LogPanel(log, level -> { }, ZoneOffset.UTC);
            try {
                panel.setUnseenListener(unseen::set);
                assertEquals(3, unseen.get()); // ERROR + WARN×2
                assertEquals(4, panel.table().getRowCount());
                assertEquals(7, panel.table().getColumnCount());
                assertEquals("08:15:30.125", panel.table().getValueAt(1, 0));
                assertEquals(Level.WARN, panel.table().getValueAt(1, 1));
                assertEquals("Session", panel.table().getValueAt(1, 2));
                assertEquals("L-4", panel.table().getValueAt(1, 5));
                assertEquals(2, panel.table().getValueAt(1, 6));
                assertEquals("Status 500 …", panel.table().getValueAt(3, 4));

                panel.showLevel().setSelected(Level.WARN);
                assertEquals(2, panel.table().getRowCount());
                panel.showLevel().setSelected(LogPanel.ALL_LEVELS);

                panel.setTraceFilter("L-4");
                assertEquals(2, panel.table().getRowCount());
                assertTrue(panel.traceChip().isVisible());
                panel.traceChip().doClick();
                assertFalse(panel.traceChip().isVisible());
                assertEquals(4, panel.table().getRowCount());

                panel.search().setText("status       500"); // details
                assertEquals(1, panel.table().getRowCount());
                panel.search().setText("f-1"); // trace
                assertEquals(1, panel.table().getRowCount());
                panel.table().setRowSelectionInterval(0, 0);
                assertEquals("08:15:30.125 ERROR Flowise · trace F-1\nStatus 500\nbody follows\nstatus       500",
                        panel.detail().getText());
                panel.search().setText("");

                panel.areaFilter().setSelectedItem(Area.AUTH);
                assertEquals(1, panel.table().getRowCount());
                panel.table().setRowSelectionInterval(0, 0);
                assertEquals("08:15:30.125 DEBUG Auth\ntoken parsed", panel.detail().getText());
                panel.areaFilter().setSelectedIndex(0);

                panel.table().setRowSelectionInterval(1, 1);
                List<String> labels = new ArrayList<>();
                for (var item : panel.rowActions().menu().getComponents())
                    if (item instanceof javax.swing.JMenuItem menuItem) labels.add(menuItem.getText());
                assertTrue(labels.contains("Show trace L-4"), labels.toString());
                assertTrue(labels.contains("Show only Session"), labels.toString());

                panel.markSeen();
                assertEquals(0, unseen.get());
                log.log(Level.INFO, Area.WATCH, "", "probe ran", "", "");
                panel.refresh();
                assertEquals(0, unseen.get()); // INFO never raises the badge
                log.add(Area.WATCH, "", "probe failed");
                panel.refresh();
                assertEquals(1, unseen.get());
                log.clear();
                panel.refresh();
                assertEquals(0, panel.table().getRowCount());
                assertEquals("0 entries", panel.countLabel().getText());
            } finally {
                panel.close();
            }
        });
    }

    @Test
    void whileHiddenATickOnlyCountsUnseenAndTheTableCatchesUpWhenShown() throws Exception {
        CorestraLog log = sampleLog();
        AtomicLong unseen = new AtomicLong(-1);
        SwingUtilities.invokeAndWait(() -> {
            LogPanel panel = new LogPanel(log, level -> { }, ZoneOffset.UTC);
            try {
                panel.setUnseenListener(unseen::set);
                assertEquals(4, panel.table().getRowCount());
                log.add(Area.WATCH, "", "probe failed");
                panel.tick(); // not showing (headless): no rebuild
                assertEquals(4, panel.table().getRowCount(), "hidden: table not rebuilt");
                assertEquals(4, unseen.get(), "the rail count still follows");
                panel.tick(false);
                assertEquals(4, panel.table().getRowCount());
                panel.tick(true);
                assertEquals(5, panel.table().getRowCount(), "shown: rebuilt once");
            } finally {
                panel.close();
            }
        });
    }

    @Test
    void searchMatchesAnyCaseAndFollowsNewEntries() throws Exception {
        CorestraLog log = sampleLog();
        SwingUtilities.invokeAndWait(() -> {
            LogPanel panel = new LogPanel(log, level -> { }, ZoneOffset.UTC);
            try {
                panel.search().setText("RE-AUTH");
                assertEquals(1, panel.table().getRowCount());
                log.log(Level.WARN, Area.AUTH, "bob", "Re-Auth retried", "", "");
                panel.refresh();
                assertEquals(2, panel.table().getRowCount(), "cached text never hides a new entry");
            } finally {
                panel.close();
            }
        });
    }

    @Test
    void recordLevelIsAppliedAndSaved() throws Exception {
        CorestraLog log = new CorestraLog();
        List<Level> saved = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            LogPanel panel = new LogPanel(log, saved::add, ZoneOffset.UTC);
            try {
                assertEquals(Level.INFO, panel.recordLevel().getSelected());
                panel.recordLevel().setSelected(Level.DEBUG);
                assertEquals(Level.DEBUG, log.recordLevel());
                assertEquals(List.of(Level.DEBUG), saved);
            } finally {
                panel.close();
            }
        });
    }

    @Test
    void copiesRowAndWholeTraceOldestFirst() throws Exception {
        CorestraLog log = sampleLog();
        AtomicReference<String> clipboard = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            LogPanel panel = new LogPanel(log, level -> { }, ZoneOffset.UTC);
            try {
                panel.setClipboard(clipboard::set);
                panel.table().setRowSelectionInterval(3, 3);
                panel.rowActions().menu(); // menu builds with a selection
                panel.copySelectedRow();
                assertEquals("08:15:30.125 ERROR Flowise [Login › Get token] Status 500\n    body follows\n    status       500",
                        clipboard.get());

                panel.copyTrace("L-4");
                assertEquals("08:15:30.125 INFO Session [alice] re-login done\n"
                        + "08:15:30.125 WARN Session [alice] re-auth failed (×2)", clipboard.get());

                panel.table().setRowSelectionInterval(1, 1);
                panel.showSelectedTrace();
                assertEquals("L-4", panel.traceFilter());
                panel.showSelectedArea();
                assertEquals(Area.SESSION, panel.areaFilter().getSelectedItem());
            } finally {
                panel.close();
            }
        });
    }
}
