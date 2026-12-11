package dev.nquangit.corestra.ui.errors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.CorestraLog.Area;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class ErrorLogPanelTest {
    @Test
    void filtersShowsDetailAndCountsUnseen() throws Exception {
        CorestraLog log = new CorestraLog(100, Clock.fixed(Instant.parse("2026-12-10T08:15:30.125Z"), ZoneOffset.UTC));
        log.add(Area.FLOWISE, "Login › Get token", "Status 500\nbody follows");
        log.add(Area.SESSION, "Admin", "re-auth failed");
        log.add(Area.SESSION, "Admin", "re-auth failed");
        AtomicLong unseen = new AtomicLong(-1);
        SwingUtilities.invokeAndWait(() -> {
            ErrorLogPanel panel = new ErrorLogPanel(log, ZoneOffset.UTC);
            try {
                panel.setUnseenListener(unseen::set);
                assertEquals(3, unseen.get());
                assertEquals(2, panel.table().getRowCount());
                assertEquals("08:15:30.125", panel.table().getValueAt(0, 0));
                assertEquals(2, panel.table().getValueAt(0, 4));
                assertEquals("Status 500 …", panel.table().getValueAt(1, 3));

                panel.areaFilter().setSelectedItem(Area.FLOWISE);
                assertEquals(1, panel.table().getRowCount());
                panel.table().setRowSelectionInterval(0, 0);
                String detail = panel.detail().getText();
                assertTrue(detail.contains("2026-12-10 08:15:30.125"), detail);
                assertTrue(detail.contains("Source: Login › Get token"), detail);
                assertTrue(detail.endsWith("Status 500\nbody follows"), detail);

                panel.areaFilter().setSelectedIndex(0);
                panel.search().setText("re-auth");
                assertEquals(1, panel.table().getRowCount());

                panel.markSeen();
                assertEquals(0, unseen.get());
                log.add(Area.WATCH, "", "probe failed");
                panel.refresh();
                assertEquals(1, unseen.get());
                log.clear();
                panel.refresh();
                assertEquals(0, panel.table().getRowCount());
            } finally {
                panel.close();
            }
        });
    }
}
