package dev.nquangit.corestra.ui.watch;

import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.Component;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WatchBoardTest {
    private static final WatchBoard.Actions NONE = new WatchBoard.Actions() {
        @Override public boolean focus(String watchId) { return true; }

        @Override public void checkNow(String watchId) { }

        @Override public void autoRefresh(String watchId, long millis) { }

        @Override public long autoRefresh(String watchId) { return 0; }
    };

    /** Seen in Burp: watches existed but none was enabled, and the board was blank with no hint. */
    @Test
    void noEnabledWatchSaysHowToGetOne() {
        WatchBoard board = new WatchBoard(new JPanel(), NONE);
        board.setRows(List.of(), null);
        board.setRows(List.of(), null);
        assertEquals(1, board.getComponentCount(), "one hint, not one per refresh");
        Component hint = board.getComponent(0);
        assertTrue(hint instanceof JLabel label && label.getText().contains("Enabled"));
    }
}
