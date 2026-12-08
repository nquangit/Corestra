package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.manual.ManualLane;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiTheme;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.function.Function;

/** Toolbar chips, one per actor lane: click selects, ▾ edits, right-click duplicates/resets/removes; ＋ adds a lane. */
final class LaneBar extends JPanel {
    /** What the bar asks the workspace to do; the workspace calls {@link #setLanes} back after any change. */
    interface Actions {
        void select(String laneId);
        void edit(String laneId);
        void duplicate(String laneId);
        void reset(String laneId);
        void remove(String laneId);
        void add();
    }

    /** Fixed lane palette (light, dark); avoids the green/red/amber used for run states. */
    private static final int[][] PALETTE = {
            {0x2563EB, 0x60A5FA}, {0xD97706, 0xFBBF24}, {0x7C3AED, 0xA78BFA}, {0x0D9488, 0x2DD4BF},
            {0xDB2777, 0xF472B6}, {0x92400E, 0xD6A06B}, {0x475569, 0x94A3B8}, {0x4D7C0F, 0xA3E635}};

    static Color color(int index) {
        int[] c = PALETTE[Math.floorMod(index, PALETTE.length)];
        return UiTheme.pick(new Color(c[0]), new Color(c[1]));
    }

    private final Actions actions;
    private final JButton add = StyledButton.neutral("＋");
    private boolean editable = true;
    private int count;

    LaneBar(Actions actions) {
        super(new FlowLayout(FlowLayout.LEFT, 2, 0));
        this.actions = actions;
        setOpaque(false);
        add.setName("laneAdd");
        add.setToolTipText("Add an actor (lane) that runs the same requests with its own profiles and session");
        add.addActionListener(e -> actions.add());
    }

    /** Rebuilds the chips; {@code describe} gives the short text after the lane name. */
    void setLanes(List<ManualLane> lanes, String selectedId, Function<ManualLane, String> describe, Function<ManualLane, String> tooltip) {
        removeAll(); count = lanes.size();
        add(new JLabel("Actors"));
        for (int i = 0; i < lanes.size(); i++) {
            ManualLane lane = lanes.get(i);
            boolean selected = lane.id().equals(selectedId);
            JToggleButton chip = new JToggleButton(lane.name() + " · " + describe.apply(lane), new Dot(color(i)), selected);
            chip.setName("laneChip");
            chip.setFont(chip.getFont().deriveFont(selected ? Font.BOLD : Font.PLAIN));
            chip.setToolTipText(lane.name() + " — " + tooltip.apply(lane) + ". Click to select; ▾ to edit; right-click for more.");
            chip.setMargin(new Insets(2, 6, 2, 6));
            chip.addActionListener(e -> { chip.setSelected(selected); actions.select(lane.id()); });
            JPopupMenu menu = new JPopupMenu();
            menu.add(item("Duplicate lane", lanes.size() < ManualLane.MAX_LANES, () -> actions.duplicate(lane.id())));
            menu.add(item("Reset this lane", true, () -> actions.reset(lane.id())));
            menu.addSeparator();
            menu.add(item("Remove lane", lanes.size() > 1, () -> actions.remove(lane.id())));
            chip.setComponentPopupMenu(menu);
            JButton edit = StyledButton.neutral("▾");
            edit.setName("laneEdit"); edit.setMargin(new Insets(2, 3, 2, 3));
            edit.setToolTipText("Edit " + lane.name() + ": name, Auth / Data Profile and session");
            edit.addActionListener(e -> actions.edit(lane.id()));
            add(chip); add(edit); add(Box.createHorizontalStrut(4));
        }
        add(add);
        applyEditable();
        revalidate(); repaint();
    }

    /** Locks every chip control during a run. */
    void setEditable(boolean value) { editable = value; applyEditable(); }

    private void applyEditable() {
        for (Component c : getComponents()) if (c instanceof AbstractButton b) b.setEnabled(editable);
        add.setEnabled(editable && count > 0 && count < ManualLane.MAX_LANES);
    }

    private JMenuItem item(String label, boolean enabled, Runnable action) {
        JMenuItem item = new JMenuItem(label); item.setEnabled(enabled); item.addActionListener(e -> action.run()); return item;
    }

    /** Lane color dot used on chips and the response lane switch. */
    static final class Dot implements Icon {
        private final Color color;
        Dot(Color color) { this.color = color; }
        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color); g2.fillOval(x, y, 9, 9); g2.dispose();
        }
        @Override public int getIconWidth() { return 9; }
        @Override public int getIconHeight() { return 9; }
    }
}
