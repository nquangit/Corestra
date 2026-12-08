package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.manual.ManualLaneRunner;
import dev.nquangit.corestra.manual.ManualLaneRunner.Action;
import dev.nquangit.corestra.manual.ManualLaneRunner.Decision;
import dev.nquangit.corestra.manual.ManualSwapModel;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPolish;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Breakpoint pause dialog: edit and swap the variables the next step uses between two lanes, swap their sessions,
 * then Continue / Skip step / Stop. Values are shown raw and wrap. Built on {@link ManualSwapModel}; closing = Stop.
 */
public final class ManualSwapDialog extends JPanel {
    private static final Color CHANGED = UiTheme.pick(new Color(0xFFF6D6), new Color(0x5A4A1A));

    private final ManualSwapModel model;
    private final Function<String, String> laneName;
    private final Function<String, Color> laneColor;
    private final Consumer<Decision> onDecision;
    private final JCheckBox onlyUsed = new JCheckBox("Only variables this step uses", true);
    private final JCheckBox includeAuth = new JCheckBox("Include auth.*", false);
    private final JComboBox<String> leftLane = new JComboBox<>();
    private final JComboBox<String> rightLane = new JComboBox<>();
    private final JPanel grid = new Rows();
    private final JLabel sessions = new JLabel(" ");
    private final JButton undo = StyledButton.neutral("Undo changes");

    /** Content panel; {@code onDecision} receives the chosen action exactly once per button press. */
    public ManualSwapDialog(ManualSwapModel model, String title, Function<String, String> laneName, Function<String, Color> laneColor,
                            Consumer<Decision> onDecision) {
        super(new BorderLayout(0, 8));
        this.model = Objects.requireNonNull(model);
        this.laneName = laneName; this.laneColor = laneColor; this.onDecision = onDecision;
        setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        List<String> lanes = model.laneIds();

        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        JLabel heading = new JLabel(title);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD));
        header.add(heading); header.add(onlyUsed); header.add(includeAuth);
        if (lanes.size() >= 3) {
            lanes.forEach(id -> { leftLane.addItem(id); rightLane.addItem(id); });
            ListCellRenderer<Object> names = new DefaultListCellRenderer() {
                @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                    return super.getListCellRendererComponent(list, value == null ? "" : laneName.apply((String) value), index, selected, focus);
                }
            };
            leftLane.setRenderer(names); rightLane.setRenderer(names);
            rightLane.setSelectedIndex(1);
            header.add(new JLabel("Left")); header.add(leftLane); header.add(new JLabel("Right")); header.add(rightLane);
            leftLane.addActionListener(e -> refresh()); rightLane.addActionListener(e -> refresh());
        }
        onlyUsed.addActionListener(e -> refresh()); includeAuth.addActionListener(e -> refresh());
        add(header, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(grid);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.setPreferredSize(new Dimension(lanes.size() > 1 ? 900 : 640, 360));
        JPanel center = new JPanel(new BorderLayout(0, 6));
        center.add(scroll, BorderLayout.CENTER);
        center.add(new WrappedText(lanes.size() > 1
                ? "Values are sent exactly as shown. Edited or swapped cells are highlighted. Swap sessions exchanges the session"
                + " (Session Profile and its cookies/headers) of the two actors for the rest of this run; variables stay with their actor."
                : "Values are sent exactly as shown. Edit a value to change what the next step sends.", 860), BorderLayout.SOUTH);
        add(center, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout());
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        undo.addActionListener(e -> { model.undo(); refresh(); });
        left.add(undo);
        if (lanes.size() > 1) {
            JButton swapSessions = StyledButton.neutral("⇄ Swap sessions");
            swapSessions.addActionListener(e -> { if (!left().equals(right())) { model.swapSessions(left(), right()); refresh(); } });
            left.add(swapSessions);
        }
        left.add(sessions);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.add(button(StyledButton.danger("Stop"), Action.STOP));
        right.add(button(StyledButton.neutral("Skip step"), Action.SKIP_STEP));
        right.add(button(StyledButton.primary("Continue"), Action.CONTINUE));
        footer.add(left, BorderLayout.WEST); footer.add(right, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);
        refresh();
    }

    /**
     * Shows the modal dialog and returns the decision; closing the window is Stop. Call on the EDT.
     * {@code opened} receives the dialog before it blocks, so a cancelled run can dispose it.
     */
    public static Decision show(Component parent, ManualSwapModel model, String title, Function<String, String> laneName,
                                Function<String, Color> laneColor, Consumer<JDialog> opened) {
        AtomicReference<Decision> answer = new AtomicReference<>(Decision.of(Action.STOP));
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, "Breakpoint", Dialog.ModalityType.APPLICATION_MODAL);
        ManualSwapDialog content = new ManualSwapDialog(model, title, laneName, laneColor, d -> { answer.set(d); dialog.dispose(); });
        UiPolish.apply(content);
        dialog.setContentPane(content);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter() { @Override public void windowClosing(WindowEvent e) { answer.set(Decision.of(Action.STOP)); } });
        dialog.setResizable(true);
        dialog.pack();
        Rectangle screen = (owner != null ? owner.getGraphicsConfiguration() : dialog.getGraphicsConfiguration()).getBounds();
        dialog.setSize(Math.min(dialog.getWidth(), screen.width - 40), Math.min(dialog.getHeight(), screen.height - 80));
        dialog.setLocationRelativeTo(parent);
        if (opened != null) opened.accept(dialog);
        dialog.setVisible(true);
        return answer.get();
    }

    /**
     * Pause handler for {@link ManualLaneRunner#runWithBreakpoints}: opens the dialog on the EDT and blocks the run
     * thread until answered. Interrupting the run thread closes the dialog and stops the run. Swap events of every
     * Continue / Skip answer go to {@code onSwaps} (on the run thread).
     */
    public static ManualLaneRunner.PauseHandler handler(Component parent, Function<String, String> laneName, Function<String, Color> laneColor,
                                                        Consumer<List<ManualSwapModel.SwapEvent>> onSwaps) {
        return pause -> {
            ManualSwapModel model = new ManualSwapModel(pause);
            String title = "Paused before step " + (pause.nextIndex() + 1) + " · " + pause.nextStep().name();
            CompletableFuture<Decision> answer = new CompletableFuture<>();
            AtomicReference<JDialog> open = new AtomicReference<>();
            SwingUtilities.invokeLater(() -> {
                if (answer.isDone()) return;
                try { answer.complete(show(parent, model, title, laneName, laneColor, open::set)); }
                catch (RuntimeException e) { answer.completeExceptionally(e); }
            });
            try {
                Decision decision = answer.get();
                if (decision.action() != Action.STOP && !model.events().isEmpty()) onSwaps.accept(model.events());
                return decision;
            } catch (InterruptedException e) {
                answer.cancel(false);
                SwingUtilities.invokeLater(() -> { JDialog d = open.get(); if (d != null) d.dispose(); });
                throw e;
            } catch (ExecutionException e) {
                throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
            }
        };
    }

    private JButton button(JButton button, Action action) {
        button.addActionListener(e -> onDecision.accept(model.decision(action)));
        return button;
    }

    private String left() { return model.laneIds().size() >= 3 ? (String) leftLane.getSelectedItem() : model.laneIds().getFirst(); }
    private String right() { return model.laneIds().size() >= 3 ? (String) rightLane.getSelectedItem() : model.laneIds().get(Math.min(1, model.laneIds().size() - 1)); }

    /** Rebuilds the rows from the model. */
    void refresh() {
        grid.removeAll();
        boolean pair = model.laneIds().size() > 1;
        String a = left(), b = right();
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(2, 4, 2, 4); c.anchor = GridBagConstraints.NORTHWEST; c.gridy = 0;
        add(c, 0, 0, new JLabel("Variable"));
        add(c, 1, 1, laneLabel(a));
        if (pair) {
            JButton swapAll = StyledButton.neutral("⇄ Swap all");
            swapAll.setEnabled(!a.equals(b));
            swapAll.addActionListener(e -> { model.swapAll(rows(), a, b); refresh(); });
            c.anchor = GridBagConstraints.CENTER; add(c, 2, 0, swapAll); c.anchor = GridBagConstraints.NORTHWEST;
            add(c, 3, 1, laneLabel(b));
        }
        List<String> rows = rows();
        for (String key : rows) {
            c.gridy++;
            add(c, 0, 0, new JLabel(key));
            add(c, 1, 1, cell(a, key));
            if (pair) {
                JPanel ops = new JPanel(new FlowLayout(FlowLayout.CENTER, 2, 0));
                ops.add(op("→", "Copy " + laneName.apply(a) + "'s value to " + laneName.apply(b), () -> model.copy(key, a, b), a, b));
                ops.add(op("⇄", "Swap this value", () -> model.swap(key, a, b), a, b));
                ops.add(op("←", "Copy " + laneName.apply(b) + "'s value to " + laneName.apply(a), () -> model.copy(key, b, a), a, b));
                add(c, 2, 0, ops);
                add(c, 3, 1, cell(b, key));
            }
        }
        if (rows.isEmpty()) { c.gridy++; c.gridwidth = 4; add(c, 0, 0, new JLabel("This step uses no variables. Untick the filter to see all.")); c.gridwidth = 1; }
        c.gridy++; c.weighty = 1; add(c, 0, 0, new JPanel());
        c.weighty = 0;
        undo.setEnabled(model.dirty());
        StringBuilder swapped = new StringBuilder();
        for (String lane : model.laneIds()) if (!model.sessionOf(lane).equals(lane))
            swapped.append(swapped.isEmpty() ? "" : "; ").append(laneName.apply(lane)).append(" uses ").append(laneName.apply(model.sessionOf(lane))).append("'s session");
        sessions.setText(swapped.isEmpty() ? " " : swapped.toString());
        grid.revalidate(); grid.repaint();
    }

    List<String> rows() { return model.rows(onlyUsed.isSelected(), includeAuth.isSelected()); }

    private void add(GridBagConstraints c, int x, double weight, JComponent component) {
        c.gridx = x; c.weightx = weight; c.fill = weight > 0 ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
        grid.add(component, c);
    }

    private JLabel laneLabel(String lane) {
        JLabel label = new JLabel("● " + laneName.apply(lane));
        Color color = laneColor.apply(lane);
        if (color != null) label.setForeground(color);
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        return label;
    }

    private JButton op(String text, String tip, Runnable action, String a, String b) {
        JButton button = new JButton(text);
        button.setToolTipText(tip);
        button.setMargin(new Insets(1, 6, 1, 6));
        button.setEnabled(!a.equals(b));
        button.addActionListener(e -> { action.run(); refresh(); });
        return button;
    }

    /** Row grid that follows the viewport width, so long values wrap instead of scrolling sideways. */
    private static final class Rows extends JPanel implements Scrollable {
        Rows() { super(new GridBagLayout()); }
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 16; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return Math.max(16, r.height - 16); }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private JTextArea cell(String lane, String key) {
        String value = model.value(lane, key);
        // WrappedText measures its height at the laid-out width, so long tokens wrap inside the cell.
        JTextArea area = new WrappedText(value == null ? "" : value, 260);
        area.setEditable(true); area.setOpaque(true); area.setWrapStyleWord(false);
        area.setBackground(UIManager.getColor("TextArea.background")); area.setForeground(UIManager.getColor("TextArea.foreground"));
        area.setCaretColor(UIManager.getColor("TextArea.caretForeground"));
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));
        area.setBorder(BorderFactory.createCompoundBorder(UIManager.getBorder("TextField.border"), BorderFactory.createEmptyBorder(1, 2, 1, 2)));
        area.setToolTipText(value == null ? laneName.apply(lane) + " has no " + key + "; typing creates it" : null);
        Color normal = area.getBackground();
        Runnable paint = () -> { area.setBackground(model.changed(lane, key) ? CHANGED : normal); undo.setEnabled(model.dirty()); };
        paint.run();
        area.getDocument().addDocumentListener(new DocumentListener() {
            private void edited() { model.edit(lane, key, area.getText()); paint.run(); area.revalidate(); }
            @Override public void insertUpdate(DocumentEvent e) { edited(); }
            @Override public void removeUpdate(DocumentEvent e) { edited(); }
            @Override public void changedUpdate(DocumentEvent e) { }
        });
        return area;
    }
}
