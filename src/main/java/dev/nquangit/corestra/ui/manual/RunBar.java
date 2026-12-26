package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTextField;
import javax.swing.plaf.basic.BasicGraphicsUtils;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Manual Testing's page bar, one line: run buttons, actors, a chip per setting that is not at its default, status,
 * view switch and "⋯". Short of room, actors go compact first, then settings that do not fit move into a "+N" chip that
 * names them; the status keeps {@link #STATUS_MIN}.
 */
final class RunBar extends JPanel {
    /** A setting that changes what is sent and is not at its default; {@code open} gets the chip its choice opens at. */
    record Setting(String text, String tooltip, Consumer<Component> open) { }

    static final int HEIGHT = 36, STATUS_MIN = 170;
    private static final int GAP = 8, WIDE_GAP = 16;

    private final JComponent run, status, end;
    private final LaneBar lanes;
    private final List<Setting> settings = new ArrayList<>();
    private final List<JButton> chips = new ArrayList<>();
    private final StyledButton more = StyledButton.chip("");
    private boolean editable = true;

    RunBar(JComponent run, LaneBar lanes, JComponent status, JComponent end) {
        this.run = run;
        this.lanes = lanes;
        this.status = status;
        this.end = end;
        setName("manualBar");
        setLayout(new OneLine());
        more.setName("manualMoreSettings");
        more.addActionListener(e -> hiddenMenu().show(more, 0, more.getHeight()));
        for (JComponent part : List.of(run, lanes, status, end, more)) add(part);
        more.setVisible(false);
    }

    /** Shows one chip per setting; unchanged settings keep their chips. */
    void setSettings(List<Setting> next) {
        boolean same = next.size() == settings.size();
        for (int i = 0; same && i < next.size(); i++)
            same = next.get(i).text().equals(settings.get(i).text()) && next.get(i).tooltip().equals(settings.get(i).tooltip());
        settings.clear();
        settings.addAll(next);
        if (same) return;
        chips.forEach(this::remove);
        chips.clear();
        for (int i = 0; i < next.size(); i++) {
            int index = i;
            JButton chip = StyledButton.chip(next.get(i).text());
            chip.setName("manualSetting");
            chip.addActionListener(e -> settings.get(index).open().accept(chip));
            chips.add(chip);
            lockChip(i);
            add(chip);
        }
        revalidate();
        repaint();
    }

    /** Locks the setting chips during a run; they stay readable. */
    void setEditable(boolean value) {
        editable = value;
        for (int i = 0; i < chips.size(); i++) lockChip(i);
        more.setEnabled(value);
    }

    private void lockChip(int i) {
        chips.get(i).setEnabled(editable);
        chips.get(i).setToolTipText(Tooltips.text(settings.get(i).tooltip() + (editable ? "" : "\nLocked while a run is active.")));
    }

    private JPopupMenu hiddenMenu() {
        JPopupMenu menu = new JPopupMenu();
        for (int i = 0; i < chips.size(); i++) {
            if (chips.get(i).isVisible()) continue;
            Setting setting = settings.get(i);
            JMenuItem item = new JMenuItem(setting.text());
            item.setToolTipText(Tooltips.text(setting.tooltip()));
            item.addActionListener(e -> setting.open().accept(more));
            menu.add(item);
        }
        return menu;
    }

    @Override protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        g.setColor(UiPalette.hairline());
        g.fillRect(0, getHeight() - 1, getWidth(), 1);
    }

    private final class OneLine implements LayoutManager {
        @Override public void addLayoutComponent(String name, Component comp) { }
        @Override public void removeLayoutComponent(Component comp) { }
        @Override public Dimension preferredLayoutSize(Container parent) { return new Dimension(run.getPreferredSize().width + end.getPreferredSize().width, HEIGHT); }
        @Override public Dimension minimumLayoutSize(Container parent) { return new Dimension(0, HEIGHT); }

        @Override public void layoutContainer(Container parent) {
            Insets in = parent.getInsets();
            int x = in.left + 4, right = parent.getWidth() - in.right - 6 - end.getPreferredSize().width;
            place(end, right, end.getPreferredSize().width);
            x = place(run, x, run.getPreferredSize().width) + GAP;
            int room = Math.max(0, right - WIDE_GAP - x - WIDE_GAP - Math.max(STATUS_MIN, status.getMinimumSize().width));
            int forChips = room - Math.min(lanes.compactWidth(), room / 2);
            int total = 0;
            for (JButton chip : chips) total += chip.getPreferredSize().width + GAP;
            boolean all = total <= forChips;
            more.setText("+" + chips.size()); // the widest it gets
            int left = all ? forChips : forChips - more.getPreferredSize().width - GAP, used = 0, hidden = 0;
            StringBuilder names = new StringBuilder("Also set, click to change:");
            for (int i = 0; i < chips.size(); i++) {
                int width = chips.get(i).getPreferredSize().width + GAP;
                boolean shown = hidden == 0 && used + width <= left;
                chips.get(i).setVisible(shown);
                if (shown) used += width;
                else { hidden++; names.append('\n').append(settings.get(i).text()); }
            }
            more.setVisible(hidden > 0);
            if (hidden > 0) {
                more.setText("+" + hidden);
                more.setToolTipText(Tooltips.text(names.toString()));
                used += more.getPreferredSize().width + GAP;
            }
            x = place(lanes, x, lanes.usedWidth(room - used)) + GAP;
            for (JButton chip : chips) if (chip.isVisible()) x = place(chip, x, chip.getPreferredSize().width) + GAP;
            if (hidden > 0) x = place(more, x, more.getPreferredSize().width) + GAP;
            x += WIDE_GAP - GAP;
            place(status, x, Math.max(0, right - WIDE_GAP - x));
        }

        private int place(Component c, int x, int width) {
            int height = Math.min(HEIGHT - 2, c.getPreferredSize().height);
            c.setBounds(x, (HEIGHT - 1 - height) / 2, width, height);
            return x + width;
        }
    }

    /** One selectable line in the bar's free width; a cut text ends in "…" and is whole in the tooltip. */
    static final class Status extends JTextField {
        private boolean bad;

        Status(String text) {
            super(text);
            setEditable(false);
            setOpaque(false);
            setBorder(null);
            setMinimumSize(new Dimension(STATUS_MIN, 0));
            setToolTipText(Tooltips.text(text));
        }

        void show(String text, boolean bad) {
            this.bad = bad;
            setText(text);
            setCaretPosition(0);
            setToolTipText(Tooltips.text(text));
            repaint();
        }

        @Override public java.awt.Color getForeground() { return bad ? UiPalette.Tone.BAD.foreground() : UiPalette.text(); }

        @Override protected void paintComponent(Graphics g) {
            var metrics = getFontMetrics(getFont());
            if (isFocusOwner() || metrics.stringWidth(getText()) <= getWidth()) { super.paintComponent(g); return; }
            Graphics copy = g.create();
            copy.setFont(getFont());
            copy.setColor(getForeground());
            BasicGraphicsUtils.drawString(this, (java.awt.Graphics2D) copy, BasicGraphicsUtils.getClippedString(this, metrics, getText(), getWidth()),
                    0, (getHeight() - metrics.getHeight()) / 2f + metrics.getAscent());
            copy.dispose();
        }
    }
}
