package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.ui.component.RowMore;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.table.TableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.font.TextAttribute;
import java.util.Map;

/**
 * Draws one rule row (extract/inject rule, or an If/Then rule) on one line: check box (enabled) · sentence ({@link RuleRowText#line}) · optional pill (last-run
 * value, {@code no match}, {@code missing x}). Rows from ⚙ Flow settings are italic with a {@code flow} pill under a muted
 * "⚙ From flow settings" sub-header; their check box says whether the rule applies to this step ({@code enabled}), and
 * they are struck through when skipped here or when a step rule replaces them ({@code overridden}).
 */
final class RuleRowRenderer implements TableCellRenderer {
    /** Clicks left of this x hit the check box. */
    static final int CHECK_WIDTH = 36;

    /**
     * One table row: a rule of the step ({@code shared} false), a Flow settings rule, or the sub-header ({@code rule} null).
     * {@code pill} may be null.
     */
    record Row(Object rule, String text, boolean enabled, boolean shared, boolean overridden, String pill, UiPalette.Tone tone) {
        /** A Flow settings rule shown in a step's list: checked when it applies to the step. */
        static Row shared(Object rule, String text, boolean applies, boolean overridden) {
            return new Row(rule, text, applies, true, overridden,
                    !applies ? "skipped here" : overridden ? "overridden" : "flow", UiPalette.Tone.MUTED);
        }

        static final Row SHARED_HEADER = new Row(null, "⚙ From flow settings", true, true, false, null, null);

        /** A row for an extract or inject rule, its text from {@link RuleRowText#line}. */
        static Row of(Object rule, boolean shared, boolean overridden, String pill, UiPalette.Tone tone) {
            if (rule instanceof ExtractRule extract) return new Row(rule, RuleRowText.line(extract), extract.enabled(), shared, overridden, pill, tone);
            if (rule instanceof InjectRule inject) return new Row(rule, RuleRowText.line(inject), inject.enabled(), shared, overridden, pill, tone);
            return new Row(rule, rule == null ? "" : rule.toString(), true, shared, overridden, pill, tone);
        }

        boolean header() { return rule == null; }
    }

    private final JPanel row = new JPanel(new BorderLayout(4, 0));
    private final JCheckBox box = new dev.nquangit.corestra.ui.component.SwitchBox();
    private final Component boxSpace = Box.createRigidArea(new Dimension(CHECK_WIDTH - 4, 1));
    private final JPanel boxColumn = new JPanel(new BorderLayout());
    private final JLabel text = new JLabel();
    private final StatusPill pill = new StatusPill("", UiPalette.Tone.MUTED);

    RuleRowRenderer() {
        boxColumn.setOpaque(false);
        box.setOpaque(false);
        boxColumn.setPreferredSize(new Dimension(CHECK_WIDTH - 4, 1));
        text.setMinimumSize(new Dimension(0, 0));
        row.add(boxColumn, BorderLayout.WEST);
        row.add(text, BorderLayout.CENTER);
        row.add(pill, BorderLayout.EAST);
    }

    /** One text line plus padding at the table's font. */
    int rowHeight(JTable table) {
        Font font = table.getFont();
        int line = font == null ? 16 : table.getFontMetrics(font).getHeight();
        return line + 8;
    }

    @Override
    public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int r, int c) {
        Row shown = value instanceof Row given ? given : Row.of(value, false, false, null, null);
        boolean enabled = shown.enabled();
        boxColumn.removeAll();
        boxColumn.add(shown.header() ? boxSpace : box, BorderLayout.CENTER);
        box.setSelected(enabled);
        text.setText(shown.text());
        Font font = table.getFont();
        if (shown.header()) {
            font = font.deriveFont(Font.BOLD, Math.max(9f, font.getSize2D() - 1f));
        } else if (shown.shared()) {
            font = font.deriveFont(Font.ITALIC);
            if (shown.overridden() || !enabled) font = font.deriveFont(Map.of(TextAttribute.STRIKETHROUGH, TextAttribute.STRIKETHROUGH_ON));
        }
        text.setFont(font);
        Color ink = selected ? table.getSelectionForeground() : table.getForeground();
        text.setForeground(enabled && !shown.header() && !shown.overridden() ? ink : selected ? ink : UiPalette.muted());
        pill.setVisible(shown.pill() != null);
        if (shown.pill() != null) {
            pill.setText(shown.pill());
            pill.setTone(shown.tone() == null ? UiPalette.Tone.MUTED : shown.tone());
        }
        row.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 6 + (RowMore.covers(table, r) ? RowMore.ROOM : 0))); // the pill stays readable beside "⋯"
        row.setBackground(selected && !shown.header() ? table.getSelectionBackground() : table.getBackground());
        return row;
    }
}
