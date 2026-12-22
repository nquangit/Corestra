package dev.nquangit.corestra.ui.component;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.AbstractBorder;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;
import javax.swing.text.PlainDocument;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A list of short values shown as chips instead of a comma-separated string. The model is a {@code List<String>}.
 *
 * <ul>
 *   <li><b>Toggle</b> ({@link #toggle}): a fixed option set, each chip on/off (HTTP methods, tool names).
 *       Space/Enter or a click toggles. Stored values that are not options stay as extra "on" chips.</li>
 *   <li><b>Free</b> ({@link #free}): type + Enter (or a separator) adds a chip, Backspace in the empty input
 *       removes the last one, ✕ or Delete on a focused chip removes it, pasting "a, b c" adds several.
 *       Optional suggestions popup (Up/Down/Enter) and per-chip validator (invalid chips use the bad tone).</li>
 * </ul>
 *
 * <pre>{@code
 * ChipField methods = ChipField.toggle(List.of("GET", "HEAD", "OPTIONS", "POST")).casing(ChipValues.Case.UPPER);
 * methods.setValues(policy.methods());
 * methods.addChangeListener(values -> save(values));
 * }</pre>
 *
 * <p>{@link #setValues} does not notify listeners; every user edit does (commit on change).</p>
 */
public final class ChipField extends JPanel {
    private final List<String> options;
    private final JTextField input;
    private final List<Consumer<List<String>>> listeners = new ArrayList<>();
    private List<String> values = List.of();
    private ChipValues.Case casing = ChipValues.Case.KEEP;
    private boolean splitOnWhitespace = true;
    private Supplier<List<String>> suggestions;
    private Function<String, String> validator;
    private Function<String, String> labels = Function.identity();
    private JPopupMenu popup;
    private JList<String> suggestionList;

    private ChipField(List<String> options, String placeholder) {
        super(new WrapLayout(WrapLayout.LEFT, 4, 2));
        this.options = options;
        if (options == null) {
            input = new JTextField(10);
            input.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
            input.setOpaque(false);
            input.setToolTipText(Tooltips.text(placeholder));
            input.getAccessibleContext().setAccessibleDescription(placeholder);
            installInput();
            setBorder(new BoxBorder());
            setOpaque(true);
        } else {
            input = null;
            setOpaque(false);
        }
        rebuild();
    }

    /** A toggle field over a fixed option set. */
    public static ChipField toggle(List<String> options) {
        return new ChipField(List.copyOf(options), null);
    }

    /** A free-entry field; {@code hint} is the input's tooltip (e.g. "Type an origin, then Enter"). */
    public static ChipField free(String hint) {
        return new ChipField(null, hint);
    }

    /** Case policy for values (default {@link ChipValues.Case#KEEP}). */
    public ChipField casing(ChipValues.Case casing) {
        this.casing = Objects.requireNonNull(casing, "casing");
        values = normalized(values);
        rebuild();
        return this;
    }

    /** Whether whitespace separates chips while typing/pasting (default {@code true}); commas always do. */
    public ChipField splitOnWhitespace(boolean split) {
        this.splitOnWhitespace = split;
        return this;
    }

    /** Free mode: values offered while typing (already-added ones are hidden). */
    public ChipField suggestions(Supplier<List<String>> suggestions) {
        this.suggestions = suggestions;
        return this;
    }

    /** Per-chip check: returns an error message for invalid values, {@code null} when valid. */
    public ChipField validator(Function<String, String> validator) {
        this.validator = validator;
        rebuild();
        return this;
    }

    /** Text shown on each chip (default: the value itself); values and listeners are unchanged. */
    public ChipField labels(Function<String, String> labels) {
        this.labels = Objects.requireNonNull(labels, "labels");
        rebuild();
        return this;
    }

    /** "PROXY" or "proxy" → "Proxy", for chips over upper-case tool names. */
    public static String titleCase(String value) {
        return value.isEmpty() ? value : value.substring(0, 1).toUpperCase(Locale.ROOT) + value.substring(1).toLowerCase(Locale.ROOT);
    }

    /** The current values (immutable). */
    public List<String> getValues() {
        return values;
    }

    /** Replaces the values without notifying listeners. */
    public void setValues(List<String> newValues) {
        values = normalized(newValues == null ? List.of() : newValues);
        rebuild();
    }

    /** Called with the full value list after every user edit. */
    public void addChangeListener(Consumer<List<String>> listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** {@code true} when no chip is marked invalid by the validator. */
    public boolean isAllValid() {
        return validator == null || values.stream().allMatch(v -> validator.apply(v) == null);
    }

    /** The text input of a free field ({@code null} in toggle mode), e.g. to set a placeholder or columns. */
    public JTextField input() {
        return input;
    }

    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        for (Component c : getComponents()) c.setEnabled(enabled);
        repaint();
    }

    /**
     * Wrapped size against the space actually available. Unlike {@link WrapLayout} alone, a FlowLayout parent's
     * width is used, so a field laid out narrow once can grow back to one row.
     */
    @Override
    public Dimension getPreferredSize() {
        if (isPreferredSizeSet()) return super.getPreferredSize();
        Container parent = getParent();
        int avail = getWidth();
        if (parent != null && parent.getWidth() > 0 && (avail == 0 || parent.getLayout() instanceof java.awt.FlowLayout)) {
            Insets pi = parent.getInsets();
            avail = parent.getWidth() - pi.left - pi.right;
        }
        if (avail <= 0) return super.getPreferredSize();
        WrapLayout layout = (WrapLayout) getLayout();
        Insets in = getInsets();
        int max = avail - in.left - in.right - layout.getHgap() * 2;
        int width = 0;
        int height = 0;
        int rowWidth = 0;
        int rowHeight = 0;
        for (Component c : getComponents()) {
            if (!c.isVisible()) continue;
            Dimension d = c.getPreferredSize();
            if (rowWidth > 0 && rowWidth + layout.getHgap() + d.width > max) {
                width = Math.max(width, rowWidth);
                height += (height > 0 ? layout.getVgap() : 0) + rowHeight;
                rowWidth = 0;
                rowHeight = 0;
            }
            rowWidth += (rowWidth > 0 ? layout.getHgap() : 0) + d.width;
            rowHeight = Math.max(rowHeight, d.height);
        }
        width = Math.max(width, rowWidth);
        height += (height > 0 ? layout.getVgap() : 0) + rowHeight;
        return new Dimension(width + in.left + in.right + layout.getHgap() * 2,
                height + in.top + in.bottom + layout.getVgap() * 2);
    }

    /** The height follows the width, which is known only now: a row too many for this height asks for a second layout. */
    @Override
    public void setBounds(int x, int y, int width, int height) {
        boolean resized = width != getWidth();
        super.setBounds(x, y, width, height);
        if (resized && width > 0 && getPreferredSize().height > height) javax.swing.SwingUtilities.invokeLater(this::revalidate);
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (isOpaque()) {
            g.setColor(isEnabled() ? KitColors.window() : KitColors.bar());
            g.fillRect(0, 0, getWidth(), getHeight());
        }
    }

    private List<String> normalized(List<String> raw) {
        return options == null ? ChipValues.normalize(raw, casing) : ChipValues.ordered(options, raw, casing);
    }

    private void edit(List<String> next) {
        List<String> n = normalized(next);
        if (n.equals(values)) return;
        values = n;
        rebuild();
        for (Consumer<List<String>> l : List.copyOf(listeners)) l.accept(values);
    }

    private void rebuild() {
        boolean inputHadFocus = input != null && input.isFocusOwner();
        String focusedChip = null;
        for (Component c : getComponents()) if (c instanceof Chip chip && chip.isFocusOwner()) focusedChip = chip.value;
        removeAll();
        if (options != null) {
            List<String> shown = new ArrayList<>(ChipValues.normalize(options, casing));
            for (String v : values) if (!shown.contains(v)) shown.add(v);
            for (String v : shown) add(new Chip(v, values.contains(v)));
        } else {
            for (String v : values) add(new Chip(v, false));
            add(input);
        }
        for (Component c : getComponents()) c.setEnabled(isEnabled());
        revalidate();
        repaint();
        if (inputHadFocus) input.requestFocusInWindow();
        for (Component c : getComponents()) {
            if (c instanceof Chip chip && chip.value.equals(focusedChip)) chip.requestFocusInWindow();
        }
    }

    // ── Free-mode input ────────────────────────────────────────────────────

    private void installInput() {
        PlainDocument doc = new PlainDocument();
        doc.setDocumentFilter(new DocumentFilter() {
            @Override
            public void insertString(FilterBypass fb, int offset, String text, AttributeSet attr) throws BadLocationException {
                replace(fb, offset, 0, text, attr);
            }

            @Override
            public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs) throws BadLocationException {
                String current = fb.getDocument().getText(0, fb.getDocument().getLength());
                String next = current.substring(0, offset) + (text == null ? "" : text) + current.substring(offset + length);
                int cut = lastSeparator(next);
                if (text == null || cut < 0) {
                    fb.replace(offset, length, text, attrs);
                    SwingUtilities.invokeLater(ChipField.this::showSuggestions);
                    return;
                }
                // Typed or pasted a separator: everything before the last one becomes chips.
                fb.remove(0, fb.getDocument().getLength());
                fb.insertString(0, next.substring(cut + 1), attrs);
                List<String> added = ChipValues.add(values, next.substring(0, cut + 1), casing, splitOnWhitespace);
                SwingUtilities.invokeLater(() -> edit(added));
            }
        });
        input.setDocument(doc);
        bindInput(KeyEvent.VK_ENTER, "corestra.chip.commit", () -> {
            if (popupVisible() && suggestionList.getSelectedValue() != null) pick(suggestionList.getSelectedValue());
            else commitInput();
        }, () -> true);
        bindInput(KeyEvent.VK_BACK_SPACE, "corestra.chip.removeLast", () -> {
            if (!values.isEmpty()) edit(values.subList(0, values.size() - 1));
        }, () -> input.getText().isEmpty() && input.getCaretPosition() == 0 && !values.isEmpty());
        bindInput(KeyEvent.VK_DOWN, "corestra.chip.next", () -> moveSuggestion(1), () -> true);
        bindInput(KeyEvent.VK_UP, "corestra.chip.previous", () -> moveSuggestion(-1), this::popupVisible);
        bindInput(KeyEvent.VK_ESCAPE, "corestra.chip.hide", () -> popup.setVisible(false), this::popupVisible);
        input.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                repaint();
            }

            @Override
            public void focusLost(FocusEvent e) {
                if (popup != null) popup.setVisible(false);
                commitInput();
                repaint();
            }
        });
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (isEnabled()) input.requestFocusInWindow();
            }
        });
        setCursor(Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR));
    }

    private int lastSeparator(String text) {
        for (int i = text.length() - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == ',' || c == ';' || c == '\n' || c == '\r' || splitOnWhitespace && Character.isWhitespace(c)) return i;
        }
        return -1;
    }

    private void bindInput(int key, String id, Runnable action, Supplier<Boolean> when) {
        input.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), id);
        input.getActionMap().put(id, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }

            /** Disabled = the key falls through (e.g. Backspace edits text, Esc closes a drawer). */
            @Override
            public boolean isEnabled() {
                return when.get();
            }
        });
    }

    private void commitInput() {
        String text = input.getText();
        if (text.isBlank()) return;
        input.setText("");
        edit(ChipValues.add(values, text, casing, splitOnWhitespace));
    }

    // ── Suggestions ────────────────────────────────────────────────────────

    private List<String> matchingSuggestions() {
        if (suggestions == null) return List.of();
        String typed = input.getText().strip().toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String s : ChipValues.normalize(Objects.requireNonNullElse(suggestions.get(), List.of()), casing)) {
            if (!values.contains(s) && s.toLowerCase(Locale.ROOT).contains(typed)) out.add(s);
            if (out.size() == 10) break;
        }
        return out;
    }

    private void showSuggestions() {
        if (suggestions == null || !input.isShowing() || !input.isFocusOwner()) return;
        List<String> matches = matchingSuggestions();
        if (matches.isEmpty() || input.getText().isEmpty()) {
            if (popup != null) popup.setVisible(false);
            return;
        }
        openPopup(matches);
    }

    private void openPopup(List<String> matches) {
        if (popup == null) {
            suggestionList = new JList<>(new DefaultListModel<>());
            suggestionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            suggestionList.setFocusable(false);
            suggestionList.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    int i = suggestionList.locationToIndex(e.getPoint());
                    if (i >= 0) pick(suggestionList.getModel().getElementAt(i));
                }
            });
            popup = new JPopupMenu();
            popup.setFocusable(false);
            popup.setBorder(BorderFactory.createLineBorder(KitColors.line()));
            JScrollPane scroll = new JScrollPane(suggestionList);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            popup.add(scroll);
        }
        DefaultListModel<String> model = (DefaultListModel<String>) suggestionList.getModel();
        model.clear();
        matches.forEach(model::addElement);
        suggestionList.setVisibleRowCount(Math.min(10, matches.size()));
        suggestionList.setSelectedIndex(0);
        popup.pack();
        if (!popup.isVisible()) popup.show(input, 0, input.getHeight());
        else popup.revalidate();
    }

    private boolean popupVisible() {
        return popup != null && popup.isVisible();
    }

    private void moveSuggestion(int delta) {
        if (!popupVisible()) {
            List<String> matches = matchingSuggestions();
            if (!matches.isEmpty()) openPopup(matches);
            return;
        }
        int size = suggestionList.getModel().getSize();
        if (size == 0) return;
        int next = Math.floorMod(suggestionList.getSelectedIndex() + delta, size);
        suggestionList.setSelectedIndex(next);
        suggestionList.ensureIndexIsVisible(next);
    }

    private void pick(String value) {
        popup.setVisible(false);
        input.setText("");
        List<String> next = new ArrayList<>(values);
        next.add(value);
        edit(next);
        input.requestFocusInWindow();
    }

    // ── Chips ──────────────────────────────────────────────────────────────

    /** One chip: toggle (on/off) or removable (✕). Painted fully here so Burp theming cannot restyle it. */
    private final class Chip extends JToggleButton {
        private static final int ARC = 22;
        private final String value;
        private final String error;

        Chip(String value, boolean on) {
            super(labels.apply(value), on);
            this.value = value;
            this.error = validator == null ? null : validator.apply(value);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setRolloverEnabled(true);
            setMargin(new Insets(0, 0, 0, 0));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            if (options != null) {
                setToolTipText(Tooltips.text(error != null ? error : (on ? "On" : "Off") + " — click or Space to toggle"));
                getAccessibleContext().setAccessibleName(getText());
                addActionListener(e -> {
                    List<String> next = new ArrayList<>(values);
                    if (isSelected()) next.add(value);
                    else next.remove(value);
                    edit(next);
                });
            } else {
                setToolTipText(Tooltips.text(error != null ? error : value + " — ✕ or Delete removes"));
                getAccessibleContext().setAccessibleName(value + (error != null ? " (invalid)" : ""));
                getAccessibleContext().setAccessibleDescription("Press Delete to remove");
                setModel(new ToggleButtonModel() {
                    @Override
                    public void setSelected(boolean b) {
                        // removable chips have no on/off state
                    }
                });
                addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseReleased(MouseEvent e) {
                        if (isEnabled() && SwingUtilities.isLeftMouseButton(e) && e.getX() >= getWidth() - xWidth()) removeChip();
                    }
                });
                for (int key : new int[]{KeyEvent.VK_DELETE, KeyEvent.VK_BACK_SPACE}) {
                    getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), "corestra.chip.remove");
                }
                getActionMap().put("corestra.chip.remove", new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        removeChip();
                    }
                });
            }
        }

        private void removeChip() {
            List<String> next = new ArrayList<>(values);
            next.remove(value);
            edit(next);
            input.requestFocusInWindow();
        }

        private int xWidth() {
            return options == null ? 16 : 0;
        }

        private Font chipFont() {
            Font f = UIManager.getFont("Label.font");
            if (f == null) f = getFont();
            f = f.deriveFont(Math.max(10f, f.getSize2D() - 1f));
            return options != null && isSelected() ? f.deriveFont(Font.BOLD) : f;
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(chipFont());
            return new Dimension(fm.stringWidth(getText()) + 18 + xWidth(), Math.max(22, fm.getHeight() + 6));
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth() - 1;
            int h = getHeight() - 1;
            boolean on = options != null && isSelected();
            Color fill = error != null ? KitColors.badBackground() : on ? KitColors.selection() : KitColors.window();
            Color border = error != null ? KitColors.bad() : on ? KitColors.selectionBar() : KitColors.line();
            Color text = error != null ? KitColors.bad() : KitColors.text();
            if (getModel().isRollover() && isEnabled() && error == null && !on) fill = KitColors.bar();
            if (!isEnabled()) {
                text = KitColors.muted();
                fill = KitColors.bar();
            }
            g2.setColor(fill);
            g2.fillRoundRect(0, 0, w, h, ARC, ARC);
            g2.setColor(border);
            g2.drawRoundRect(0, 0, w, h, ARC, ARC);
            g2.setFont(chipFont());
            FontMetrics fm = g2.getFontMetrics();
            int baseline = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            g2.setColor(text);
            g2.drawString(getText(), 9, baseline);
            if (options == null) {
                g2.setColor(KitColors.muted());
                int cx = getWidth() - 12;
                int cy = getHeight() / 2;
                g2.setStroke(new BasicStroke(1.4f));
                g2.drawLine(cx - 3, cy - 3, cx + 3, cy + 3);
                g2.drawLine(cx - 3, cy + 3, cx + 3, cy - 3);
            }
            if (isFocusOwner()) {
                g2.setColor(KitColors.focus());
                g2.setStroke(new BasicStroke(1.5f));
                g2.drawRoundRect(2, 2, w - 4, h - 4, ARC - 4, ARC - 4);
            }
            g2.dispose();
        }
    }

    /** Text-field-like border; focus colour while the input is focused. */
    private final class BoxBorder extends AbstractBorder {
        @Override
        public Insets getBorderInsets(Component c) {
            return new Insets(2, 3, 2, 3);
        }

        @Override
        public Insets getBorderInsets(Component c, Insets insets) {
            insets.set(2, 3, 2, 3);
            return insets;
        }

        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            boolean focused = input != null && input.isFocusOwner();
            boolean invalid = !isAllValid();
            g2.setColor(invalid ? KitColors.bad() : focused ? KitColors.focus() : KitColors.line());
            g2.drawRoundRect(x, y, w - 1, h - 1, 4, 4);
            g2.dispose();
        }
    }
}
