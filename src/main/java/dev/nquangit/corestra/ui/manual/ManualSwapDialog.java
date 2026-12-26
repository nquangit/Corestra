package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.manual.ManualLaneRunner;
import dev.nquangit.corestra.manual.ManualLaneRunner.Action;
import dev.nquangit.corestra.manual.ManualLaneRunner.Decision;
import dev.nquangit.corestra.manual.ManualSwapModel;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPolish;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.ui.component.WrapLayout;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Breakpoint pause dialog: edit and swap the variables the next step uses between two lanes, swap their sessions,
 * edit the next request itself (Request tab, the same Left/Right pair side by side; Body tab = only its body), then
 * Continue / Skip step / Stop. With several actors, an actor unticked under "Keep running" ends at this breakpoint.
 * Values are shown raw and wrap. Built on {@link ManualSwapModel}; closing = Stop.
 */
public final class ManualSwapDialog extends JPanel {
    private static final Color CHANGED = UiTheme.pick(new Color(0xFFF6D6), new Color(0x5A4A1A));
    private static final Color EDITED = UiTheme.pick(new Color(0x9A5B00), new Color(0xF5CE68));
    private static final long STALE_MILLIS = 30_000;

    /** One actor's raw request editor: Burp's HTTP editor inside Burp, a text area otherwise. */
    public interface RequestEditor {
        JComponent component();
        void setText(String raw);
        String text();

        /** Plain monospaced text editor (tests, or when Burp's editor is unavailable). */
        static RequestEditor plain() {
            JTextArea area = new JTextArea();
            area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));
            JScrollPane scroll = new JScrollPane(area);
            return new RequestEditor() {
                @Override public JComponent component() { return scroll; }
                @Override public void setText(String raw) { area.setText(raw); area.setCaretPosition(0); }
                @Override public String text() { return area.getText(); }
            };
        }
    }

    /** Tab indexes of the dialog with a renderer. */
    static final int VARIABLES_TAB = 0, REQUEST_TAB = 1, BODY_TAB = 2;

    /** Which tab a breakpoint opens on (Manual Testing ⚙ Options, user preference). */
    public enum OpenTab {
        VARIABLES("Variables"), REQUEST("Request"), BODY("Body"), LAST_USED("Last used");
        private final String label;
        OpenTab(String label) { this.label = label; }
        @Override public String toString() { return label; }

        /** The stored choice; unknown or absent = Variables. */
        public static OpenTab parse(String name) {
            for (OpenTab tab : values()) if (tab.name().equals(name)) return tab;
            return VARIABLES;
        }

        /** The tab index to open: the fixed tab, or {@code lastUsed} (absent or out of range = Variables). */
        public int index(Integer lastUsed) {
            return switch (this) {
                case VARIABLES -> VARIABLES_TAB;
                case REQUEST -> REQUEST_TAB;
                case BODY -> BODY_TAB;
                case LAST_USED -> lastUsed == null || lastUsed < VARIABLES_TAB || lastUsed > BODY_TAB ? VARIABLES_TAB : lastUsed;
            };
        }
    }

    /** Body editors, the tab to open and a listener told the tab index whenever the user changes tab. */
    public record View(Supplier<RequestEditor> bodyEditors, int initialTab, java.util.function.IntConsumer tabChanged) {
        /** Plain body editors, Variables tab, nothing remembered. */
        public static final View DEFAULT = new View(RequestEditor::plain, VARIABLES_TAB, index -> { });
        public View { Objects.requireNonNull(bodyEditors); Objects.requireNonNull(tabChanged); }
    }

    private static final String REQUEST_HELP = "The request is prepared (variables, inject rules, session) without sending it. Not edited: it is"
            + " prepared again when sent, so TOTP codes and signatures stay fresh. Edited: Continue sends it exactly as shown;"
            + " variables, inject rules and session are not applied again (AWS SigV4 rules re-sign it). Host header edits do not"
            + " change where it connects. ↺ Re-render discards the edit.";
    private static final String BODY_HELP = "Only the body of each actor's request (empty when it has none). It is the same request as in"
            + " the Request tab: a body edit is a request edit, and Continue sends it exactly as shown, with Content-Length set to the"
            + " new body. ↺ Re-render discards the edit.";

    /** Prepares the paused step for one lane as {@code draft} leaves it, without sending. Called off the EDT. */
    @FunctionalInterface public interface Renderer { String render(Decision draft, String laneId) throws Exception; }

    /** As {@link Renderer}, for any pause (see {@link ManualLaneRunner#render}). */
    @FunctionalInterface public interface PauseRenderer { String render(ManualLaneRunner.Pause pause, Decision draft, String laneId) throws Exception; }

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
    /** One check box per paused actor (empty with a single actor); unticked = that actor stops here. */
    private final Map<String, JCheckBox> keepRunning = new LinkedHashMap<>();
    private final Renderer renderer;
    private final Supplier<RequestEditor> editors;
    private final JTabbedPane tabs = new JTabbedPane();
    private final JPanel requestArea = new JPanel(new BorderLayout());
    /** Request area + help, moved into the holder of the Request or Body tab when it is shown. */
    private final JPanel requestPanel = new JPanel(new BorderLayout(0, 6));
    private final Help requestHelp = new Help(REQUEST_HELP);
    private final JPanel requestHolder = new JPanel(new BorderLayout()), bodyHolder = new JPanel(new BorderLayout());
    private final View view;
    private final Map<String, Side> sides = new LinkedHashMap<>();
    private final Timer ages = new Timer(5_000, e -> sides.values().forEach(Side::showStatus));

    /** Content panel; {@code onDecision} receives the chosen action exactly once per button press. */
    public ManualSwapDialog(ManualSwapModel model, String title, Function<String, String> laneName, Function<String, Color> laneColor,
                            Consumer<Decision> onDecision) {
        this(model, title, laneName, laneColor, onDecision, null, RequestEditor::plain);
    }

    /** With a {@code renderer} (nullable = no Request tab) and the editor factory for the Request tab. */
    public ManualSwapDialog(ManualSwapModel model, String title, Function<String, String> laneName, Function<String, Color> laneColor,
                            Consumer<Decision> onDecision, Renderer renderer, Supplier<RequestEditor> editors) {
        this(model, title, laneName, laneColor, onDecision, renderer, editors, View.DEFAULT);
    }

    /** As above; {@code view} supplies the Body tab editors and the tab to open. */
    public ManualSwapDialog(ManualSwapModel model, String title, Function<String, String> laneName, Function<String, Color> laneColor,
                            Consumer<Decision> onDecision, Renderer renderer, Supplier<RequestEditor> editors, View view) {
        super(new BorderLayout(0, 8));
        this.view = Objects.requireNonNull(view);
        this.model = Objects.requireNonNull(model);
        this.laneName = laneName; this.laneColor = laneColor; this.onDecision = onDecision;
        this.renderer = renderer; this.editors = Objects.requireNonNull(editors);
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
        center.add(new Help(lanes.size() > 1
                ? "Values are sent exactly as shown. Edited or swapped cells are highlighted. Swap sessions exchanges the session"
                + " (Session Profile and its cookies/headers) of the two actors for the rest of this run; variables stay with their actor."
                : "Values are sent exactly as shown. Edit a value to change what the next step sends."), BorderLayout.SOUTH);
        if (renderer == null) add(center, BorderLayout.CENTER);
        else {
            tabs.addTab("Variables", center);
            requestPanel.add(requestArea, BorderLayout.CENTER);
            requestPanel.add(requestHelp, BorderLayout.SOUTH);
            requestArea.setPreferredSize(new Dimension(lanes.size() > 1 ? 1000 : 640, 400));
            requestHolder.add(requestPanel, BorderLayout.CENTER); // sizes the dialog before a tab is shown
            tabs.addTab("Request", requestHolder);
            tabs.setToolTipTextAt(REQUEST_TAB, "Edit the next request of each actor (Left/Right pair side by side)");
            tabs.addTab("Body", bodyHolder);
            tabs.setToolTipTextAt(BODY_TAB, "Edit only the body of each actor's next request (empty when it has none)");
            tabs.setSelectedIndex(Math.clamp(view.initialTab(), VARIABLES_TAB, BODY_TAB));
            tabs.addChangeListener(e -> { view.tabChanged().accept(tabs.getSelectedIndex()); showRequests(); });
            add(tabs, BorderLayout.CENTER);
        }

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
        JButton skip = button(StyledButton.neutral("Skip step"), Action.SKIP_STEP), go = button(StyledButton.primary("Continue"), Action.CONTINUE);
        right.add(skip); right.add(go);
        if (lanes.size() > 1) {
            JPanel actors = new JPanel(new WrapLayout(FlowLayout.LEFT, 8, 2));
            actors.add(new JLabel("Keep running"));
            for (String lane : lanes) {
                String name = laneName.apply(lane);
                JCheckBox box = new JCheckBox(ChooserPopup.clip(name, 40), true);
                if (laneColor.apply(lane) != null) box.setForeground(laneColor.apply(lane));
                box.setToolTipText(Tooltips.text("Untick: " + name + " stops here and sends nothing more in this run"));
                box.addActionListener(e -> {
                    boolean any = keepRunning.values().stream().anyMatch(JCheckBox::isSelected);
                    for (JButton next : List.of(skip, go)) {
                        next.setEnabled(any);
                        next.setToolTipText(any ? null : "Tick at least one actor under Keep running, or use Stop");
                    }
                });
                keepRunning.put(lane, box); actors.add(box);
            }
            footer.add(actors, BorderLayout.NORTH);
        }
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
        return show(parent, model, title, laneName, laneColor, opened, null, RequestEditor::plain);
    }

    /** As above, with the Request tab when {@code renderer} is set. */
    public static Decision show(Component parent, ManualSwapModel model, String title, Function<String, String> laneName,
                                Function<String, Color> laneColor, Consumer<JDialog> opened, Renderer renderer, Supplier<RequestEditor> editors) {
        return show(parent, model, title, laneName, laneColor, opened, renderer, editors, View.DEFAULT);
    }

    /** As above, with the Body tab editors and the tab to open from {@code view}. */
    public static Decision show(Component parent, ManualSwapModel model, String title, Function<String, String> laneName,
                                Function<String, Color> laneColor, Consumer<JDialog> opened, Renderer renderer, Supplier<RequestEditor> editors,
                                View view) {
        AtomicReference<Decision> answer = new AtomicReference<>(Decision.of(Action.STOP));
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, "Breakpoint", Dialog.ModalityType.APPLICATION_MODAL);
        ManualSwapDialog content = new ManualSwapDialog(model, title, laneName, laneColor, d -> { answer.set(d); dialog.dispose(); }, renderer, editors, view);
        UiPolish.apply(content);
        dialog.setContentPane(content);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter() { @Override public void windowClosing(WindowEvent e) { answer.set(Decision.of(Action.STOP)); } });
        dialog.setResizable(true);
        dialog.pack();
        Rectangle screen = (owner != null ? owner.getGraphicsConfiguration() : dialog.getGraphicsConfiguration()).getBounds();
        // Fit inside the Burp window (and the screen), so the buttons stay visible on a 1280x720 Burp.
        Rectangle area = owner != null && owner.isShowing() ? owner.getBounds().intersection(screen) : screen;
        if (area.isEmpty()) area = screen;
        dialog.setSize(Math.min(dialog.getWidth(), area.width - 40), Math.min(dialog.getHeight(), area.height - 60));
        dialog.setLocationRelativeTo(parent);
        dev.nquangit.corestra.ui.component.FormDialogs.rememberSize(dialog, "manual.breakpoint");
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
        return handler(parent, laneName, laneColor, onSwaps, null, RequestEditor::plain);
    }

    /** As above, with the Request tab when {@code renderer} is set; {@code editors} creates one editor per actor. */
    public static ManualLaneRunner.PauseHandler handler(Component parent, Function<String, String> laneName, Function<String, Color> laneColor,
                                                        Consumer<List<ManualSwapModel.SwapEvent>> onSwaps, PauseRenderer renderer,
                                                        Supplier<RequestEditor> editors) {
        return handler(parent, laneName, laneColor, onSwaps, renderer, editors, () -> View.DEFAULT);
    }

    /** As above; {@code views} is asked on each pause, so a preference changed between pauses applies to the next one. */
    public static ManualLaneRunner.PauseHandler handler(Component parent, Function<String, String> laneName, Function<String, Color> laneColor,
                                                        Consumer<List<ManualSwapModel.SwapEvent>> onSwaps, PauseRenderer renderer,
                                                        Supplier<RequestEditor> editors, Supplier<View> views) {
        return pause -> {
            ManualSwapModel model = new ManualSwapModel(pause);
            String title = "Paused before step " + (pause.nextIndex() + 1) + " · " + pause.nextStep().name();
            CompletableFuture<Decision> answer = new CompletableFuture<>();
            AtomicReference<JDialog> open = new AtomicReference<>();
            SwingUtilities.invokeLater(() -> {
                if (answer.isDone()) return;
                Renderer bound = renderer == null ? null : (draft, lane) -> renderer.render(pause, draft, lane);
                try { answer.complete(show(parent, model, title, laneName, laneColor, open::set, bound, editors, views.get())); }
                catch (RuntimeException e) { answer.completeExceptionally(e); }
            });
            try {
                Decision decision = answer.get();
                // A value given to an actor that stops here was never sent.
                var swaps = model.events().stream().filter(event -> !decision.stopped().contains(event.toLaneId())).toList();
                if (decision.action() != Action.STOP && !swaps.isEmpty()) onSwaps.accept(swaps);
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
        button.addActionListener(e -> onDecision.accept(decision(action)));
        return button;
    }

    /** The model's decision plus the actors to stop and, on Continue, every other actor's hand-edited request. */
    Decision decision(Action action) {
        Decision base = model.decision(action);
        if (action == Action.STOP) return base;
        Set<String> stopped = new HashSet<>();
        keepRunning.forEach((lane, box) -> { if (!box.isSelected()) stopped.add(lane); });
        Map<String, String> requests = new HashMap<>();
        if (action == Action.CONTINUE) sides.forEach((lane, side) -> { if (side.edited() && !stopped.contains(lane)) requests.put(lane, side.raw()); });
        return new Decision(base.action(), base.variables(), base.sessionFrom(), requests, stopped);
    }

    @Override public void addNotify() { super.addNotify(); if (renderer != null) ages.start(); }
    @Override public void removeNotify() { ages.stop(); super.removeNotify(); }

    /**
     * Request / Body tab: the current pair side by side (one editor with one actor), rendered when first shown or when the
     * draft changed. Leaving the Body tab writes body edits back into each actor's request.
     */
    void showRequests() {
        if (renderer == null) return;
        int tab = tabs.getSelectedIndex();
        sides.values().forEach(side -> side.showBody(tab == BODY_TAB));
        if (tab != REQUEST_TAB && tab != BODY_TAB) return;
        (tab == BODY_TAB ? bodyHolder : requestHolder).add(requestPanel, BorderLayout.CENTER);
        requestHelp.setFull(tab == BODY_TAB ? BODY_HELP : REQUEST_HELP);
        String a = left(), b = right();
        Side first = side(a);
        requestArea.removeAll();
        if (a.equals(b) || model.laneIds().size() < 2) requestArea.add(first.panel, BorderLayout.CENTER);
        else {
            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, first.panel, side(b).panel);
            split.setResizeWeight(0.5); split.setContinuousLayout(true); split.setBorder(null);
            requestArea.add(split, BorderLayout.CENTER);
        }
        requestPanel.revalidate(); requestPanel.repaint();
        for (String lane : a.equals(b) ? List.of(a) : List.of(a, b)) {
            Side side = side(lane);
            if (!side.rendering && (side.baseline == null || (!side.edited() && !model.decision(Action.CONTINUE).equals(side.draft)))) side.render();
            else side.showStatus();
        }
    }

    private Side side(String lane) {
        return sides.computeIfAbsent(lane, id -> { Side side = new Side(id); side.showBody(tabs.getSelectedIndex() == BODY_TAB); return side; });
    }

    /** Index just after the first blank line (CRLF CRLF or LF LF) of a raw request; -1 when there is none. */
    private static int bodyStart(String raw) {
        int crlf = raw.indexOf("\r\n\r\n"), lf = raw.indexOf("\n\n");
        if (crlf >= 0 && (lf < 0 || crlf < lf)) return crlf + 4;
        return lf < 0 ? -1 : lf + 2;
    }

    /** The body of a raw request: everything after the first blank line; empty when there is none. */
    static String bodyOf(String raw) {
        int at = bodyStart(raw);
        return at < 0 ? "" : raw.substring(at);
    }

    /** {@code raw} with its body replaced; a request without a blank line gets one before a non-empty body. */
    static String withBody(String raw, String body) {
        int at = bodyStart(raw);
        if (at >= 0) return raw.substring(0, at) + body;
        if (body.isEmpty()) return raw;
        String eol = raw.contains("\r\n") ? "\r\n" : "\n";
        return (raw.endsWith(eol) ? raw : raw + eol) + eol + body;
    }

    /** One actor's editor in the Request tab: header (actor, status, ↺ Re-render) over the editor. */
    private final class Side {
        final String lane;
        final RequestEditor editor = editors.get();
        final RequestEditor bodyEditor = view.bodyEditors().get();
        final CardLayout cards = new CardLayout();
        final JPanel content = new JPanel(cards);
        boolean bodyShown;
        final JLabel status = new JLabel(" ");
        final JPanel panel = new JPanel(new BorderLayout(0, 3));
        String baseline, error; Decision draft; long renderedAt; boolean rendering;

        Side(String lane) {
            this.lane = lane;
            JPanel head = new JPanel(new BorderLayout(8, 0));
            JLabel name = laneLabel(lane);
            JButton again = StyledButton.neutral("↺ Re-render");
            again.setToolTipText(Tooltips.text("Prepare " + laneName.apply(lane) + "'s request again from the current variables and session (discards hand edits)"));
            again.addActionListener(e -> render());
            status.setFont(status.getFont().deriveFont(status.getFont().getSize2D() - 1f));
            head.add(name, BorderLayout.WEST); head.add(status, BorderLayout.CENTER); head.add(again, BorderLayout.EAST);
            panel.add(head, BorderLayout.NORTH);
            content.add(editor.component(), "request");
            content.add(bodyEditor.component(), "body");
            content.setMinimumSize(new Dimension(120, 80)); // lets the dialog shrink to small Burp windows
            panel.add(content, BorderLayout.CENTER);
            panel.setMinimumSize(new Dimension(160, 120));
            panel.setName("requestSide");
        }

        /** The request Continue would send: the request editor, with the body editor's text while the Body tab shows it. */
        String raw() { return bodyShown ? withBody(editor.text(), bodyEditor.text()) : editor.text(); }

        boolean edited() { return baseline != null && !raw().equals(baseline); }

        /** Switches between the request and body editor; leaving the body editor writes its edit into the request. */
        void showBody(boolean body) {
            if (bodyShown == body) return;
            if (body) bodyEditor.setText(bodyOf(editor.text()));
            else { String raw = raw(); if (!raw.equals(editor.text())) editor.setText(raw); }
            bodyShown = body;
            cards.show(content, body ? "body" : "request");
        }

        void render() {
            rendering = true; error = null; showStatus();
            Decision now = model.decision(Action.CONTINUE);
            new SwingWorker<String, Void>() {
                @Override protected String doInBackground() throws Exception { return renderer.render(now, lane); }
                @Override protected void done() {
                    rendering = false;
                    try {
                        editor.setText(get()); baseline = editor.text(); draft = now; renderedAt = System.currentTimeMillis();
                        if (bodyShown) bodyEditor.setText(bodyOf(baseline));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt(); error = "cancelled";
                    } catch (java.util.concurrent.ExecutionException failed) {
                        String message = failed.getCause() == null ? null : failed.getCause().getMessage();
                        error = message == null || message.isBlank() ? "the request could not be prepared" : message;
                    }
                    showStatus();
                }
            }.execute();
        }

        /** The variables or sessions changed since this request was rendered (a hand edit is not re-rendered by itself). */
        boolean stale() { return draft != null && !model.decision(Action.CONTINUE).equals(draft); }

        void showStatus() {
            String time = renderedAt == 0 ? "" : LocalTime.ofInstant(java.time.Instant.ofEpochMilli(renderedAt), java.time.ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("HH:mm:ss"));
            boolean edited = edited();
            status.setForeground(edited || error != null ? EDITED : UIManager.getColor("Label.disabledForeground"));
            status.setText(rendering ? "Rendering…"
                    : error != null ? "Not rendered: " + error
                    : baseline == null ? "Not rendered yet"
                    : edited && stale() ? "● Edited · session/variables changed since this edit — ↺ Re-render?"
                    : edited ? "● Edited, sent as shown · rendered " + time
                            + (System.currentTimeMillis() - renderedAt > STALE_MILLIS ? " · TOTP codes / nonces may be stale" : "")
                    : "Rendered " + time + " · prepared again when sent");
            status.setToolTipText(Tooltips.text(status.getText()));
        }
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
            if (a.equals(b)) swapAll.setToolTipText(SAME_ACTOR);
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
        if (renderer != null) showRequests(); // pair or session changes refresh the Request tab while it is shown
        sides.values().forEach(Side::showStatus);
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

    private static final String SAME_ACTOR = "Both sides show the same actor: pick another one";

    private JButton op(String text, String tip, Runnable action, String a, String b) {
        JButton button = StyledButton.icon(text, a.equals(b) ? SAME_ACTOR : tip); // 24x24 hit area
        button.setEnabled(!a.equals(b));
        button.addActionListener(e -> { action.run(); refresh(); });
        return button;
    }

    /** One-line help (its first sentence) with a "?" toggle that shows the rest. */
    static final class Help extends JPanel {
        private final WrappedText text = new WrappedText("", 860) {
            @Override public Color getForeground() { return dev.nquangit.corestra.ui.component.UiPalette.muted(); }
        };
        private final JButton toggle = StyledButton.icon("?", "Show more help");
        private String full = "";
        private boolean open;

        Help(String full) {
            super(new BorderLayout(6, 0));
            add(text, BorderLayout.CENTER);
            JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            east.add(toggle);
            add(east, BorderLayout.EAST);
            toggle.addActionListener(e -> { open = !open; update(); });
            setFull(full);
        }

        void setFull(String full) { this.full = full; update(); }

        /** Up to and including the first ". " (the whole text when it has a single sentence). */
        static String firstSentence(String text) {
            int end = text.indexOf(". ");
            return end < 0 ? text : text.substring(0, end + 1);
        }

        private void update() {
            String first = firstSentence(full);
            toggle.setVisible(!first.equals(full));
            toggle.setToolTipText(Tooltips.text(open ? "Show less" : "Show more help"));
            text.setText(open ? full : first);
            revalidate(); repaint();
        }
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
        area.setToolTipText(Tooltips.text(value == null ? laneName.apply(lane) + " has no " + key + "; typing creates it" : null));
        Color normal = area.getBackground();
        Runnable paint = () -> { area.setBackground(model.changed(lane, key) ? CHANGED : normal); undo.setEnabled(model.dirty()); };
        paint.run();
        area.getDocument().addDocumentListener(new DocumentListener() {
            private void edited() { model.edit(lane, key, area.getText()); paint.run(); area.revalidate(); sides.values().forEach(Side::showStatus); }
            @Override public void insertUpdate(DocumentEvent e) { edited(); }
            @Override public void removeUpdate(DocumentEvent e) { edited(); }
            @Override public void changedUpdate(DocumentEvent e) { }
        });
        return area;
    }
}
