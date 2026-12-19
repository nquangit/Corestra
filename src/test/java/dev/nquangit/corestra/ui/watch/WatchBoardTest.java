package dev.nquangit.corestra.ui.watch;

import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.JPanel;
import dev.nquangit.corestra.ui.component.UiPalette;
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

    @Test
    void aDetailBuiltUnderAnotherLookAndFeelIsRefreshedBeforeItIsShown() {
        int[] updates = {0};
        JPanel detail = new JPanel() {
            @Override public void updateUI() {
                super.updateUI();
                updates[0]++;
            }
        };
        WatchBoard board = new WatchBoard(detail, NONE);
        int before = updates[0];
        board.refreshDetailLook();
        assertEquals(before, updates[0], "same look and feel: nothing to do");
        detail.putClientProperty("corestra.watch.detailLookAndFeel", new Object()); // as after a theme switch
        board.refreshDetailLook();
        assertEquals(before + 1, updates[0]);
    }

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

    /** Seen in Burp: "alice 9894…" — a 6-digit KHR balance did not fit a three-account tile. */
    @Test
    void tilesGrowToShowWholeValues() {
        WatchBoardModel.Line alice = new WatchBoardModel.Line("alice", true, "99940.00", "▼ -1000", UiPalette.Tone.BAD, "");
        WatchBoardModel.Line bob = new WatchBoardModel.Line("bob", false, "101010.00", "▲ +1000", UiPalette.Tone.OK, "");
        WatchBoard.TileView tile = new WatchBoard.TileView(new WatchBoardModel.Tile("balance_khr", List.of(alice, bob),
                List.of(List.of(), List.of()), null, true), false);
        java.awt.FontMetrics fm = tile.getFontMetrics(tile.getFont());
        int needed = fm.stringWidth("➜ alice 99940.00") + fm.stringWidth("▼ -1000") + WatchBoard.MINI_SPARK;
        assertTrue(tile.getPreferredSize().width > needed, tile.getPreferredSize() + " vs " + needed);
    }
}
