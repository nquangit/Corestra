package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.auth.LiveResendPolicy;
import dev.nquangit.corestra.ui.component.PathPatterns.Kind;
import dev.nquangit.corestra.ui.component.PathPatterns.Row;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Editor of what the Session Handler does after a <em>live</em> failure-rule match, shared by the Auth Provider
 * drawer and standalone Session profiles: re-login mode, the methods resent after re-login (chips) and the paths that
 * never re-login or resend (one pattern per row, stored as one regex via {@link PathPatterns}).
 *
 * <p>The mode maps onto existing fields only: {@link Mode#OFF} = the caller's retry policy is {@code NO_RETRY};
 * {@link Mode#RELOGIN} = retry on, no method resent; {@link Mode#RESEND} = retry on, the chips are resent.
 * {@link #policy()} throws {@link IllegalArgumentException} for an invalid pattern so callers report it through
 * their own validation.</p>
 */
public final class LiveTrafficPanel extends JPanel implements javax.swing.Scrollable {
    /** Re-login behaviour on a live failure-rule match. */
    public enum Mode { OFF, RELOGIN, RESEND }

    /** Methods always offered as chips; other stored methods are added after them. */
    public static final List<String> STANDARD_METHODS = List.of("GET", "HEAD", "OPTIONS", "POST", "PUT", "PATCH", "DELETE");

    private final Runnable onChange;
    private final List<Consumer<Mode>> modeListeners = new ArrayList<>();
    private final SegmentedControl<Mode> mode = new SegmentedControl<Mode>()
            .addSegment(Mode.OFF, "Off", "Failure matches leave the response untouched")
            .addSegment(Mode.RELOGIN, "Re-login only", "Re-login, but never resend the failed request")
            .addSegment(Mode.RESEND, "Re-login + resend", "Re-login, then resend the failed request once if its method is allowed");
    private final JLabel modeNote = muted("Once per session generation · failed or useless logins back off (30 s to 5 min).");
    private final SegmentedControl<LiveResendPolicy.NotReady> notReady = new SegmentedControl<LiveResendPolicy.NotReady>()
            .addSegment(LiveResendPolicy.NotReady.BLOCK, "Corestra response",
                    "Burp gets a 503 from Corestra naming the session and the reason; nothing reaches the target (default)")
            .addSegment(LiveResendPolicy.NotReady.DROP, "Drop", "The request is dropped; nothing reaches the target")
            .addSegment(LiveResendPolicy.NotReady.SEND, "Send anyway",
                    "The request goes out with whatever identity it carries (captured or stale), with a WARN in Log");
    private final JCheckBox stripIdentity = new SwitchBox("Strip captured identity before injecting this user's session");
    private final JComponent stripSection;
    private final JPanel chipsHolder = new JPanel(new BorderLayout());
    private final JLabel methodsNote = muted(" ");
    private final List<JButton> quickButtons = new ArrayList<>();
    private final JPanel patternList = new JPanel();
    private final List<PatternLine> lines = new ArrayList<>();
    private final JButton addPattern = StyledButton.ghost("+ Add pattern");
    private final JButton resetPatterns = StyledButton.ghost("Reset to defaults");
    private final JTextField testPath = new JTextField(28);
    private final JLabel testResult = muted(" ");
    private ChipField methods = ChipField.toggle(STANDARD_METHODS).casing(ChipValues.Case.UPPER);
    private List<String> options = STANDARD_METHODS;
    private List<String> lastMethods = LiveResendPolicy.DEFAULT_METHODS;
    private boolean anyMethod;
    private boolean editable = true;
    private boolean loading;
    private Runnable onTyping = () -> { };

    /** {@code onChange} runs after every user edit (pattern text on Enter / focus loss; see {@link #addTypingListener}). */
    public LiveTrafficPanel(Runnable onChange) {
        super(new BorderLayout());
        this.onChange = Objects.requireNonNull(onChange, "onChange");
        setOpaque(false);
        mode.addChangeListener(this::modePicked);

        JPanel modeRow = flow();
        modeRow.add(mode);
        modeRow.add(Box.createHorizontalStrut(8));
        modeRow.add(modeNote);

        JPanel quick = flow();
        quick.add(muted("Quick:"));
        quick.add(quick("Safe methods (default)", "GET, HEAD, OPTIONS", () -> setMethods(LiveResendPolicy.DEFAULT_METHODS, false)));
        quick.add(quick("All", "Every method (*)", () -> setMethods(List.of(), true)));
        quick.add(quick("Never", "Re-login without resending", () -> setMethods(List.of(), false)));
        quick.add(methodsNote);
        JPanel methodsPanel = new JPanel(new BorderLayout(0, 2));
        methodsPanel.setOpaque(false);
        chipsHolder.setOpaque(false);
        methodsPanel.add(chipsHolder, BorderLayout.NORTH);
        methodsPanel.add(quick, BorderLayout.CENTER);

        patternList.setLayout(new BoxLayout(patternList, BoxLayout.Y_AXIS));
        patternList.setOpaque(false);
        addPattern.addActionListener(e -> structural(rows -> rows.add(new Row(true, "", Kind.CONTAINS)), true));
        resetPatterns.addActionListener(e -> structural(rows -> {
            rows.clear();
            rows.addAll(PathPatterns.DEFAULT_ROWS);
        }, false));
        resetPatterns.setToolTipText("Logout / logoff / signout / signoff (regex) and revoke (contains)");
        JPanel patternButtons = flow();
        patternButtons.add(addPattern);
        patternButtons.add(resetPatterns);
        JPanel tester = flow();
        JLabel testLabel = new JLabel("Test path");
        testLabel.setLabelFor(testPath);
        testPath.setToolTipText("Type a path with query, e.g. /api/logout?all=1, to see which pattern matches");
        testPath.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { updateTest(); }
            @Override public void removeUpdate(DocumentEvent e) { updateTest(); }
            @Override public void changedUpdate(DocumentEvent e) { updateTest(); }
        });
        tester.add(testLabel);
        tester.add(testPath);
        tester.add(testResult);
        JPanel patterns = new JPanel(new BorderLayout(0, 2));
        patterns.setOpaque(false);
        patterns.add(patternList, BorderLayout.NORTH);
        patterns.add(patternButtons, BorderLayout.CENTER);
        patterns.add(tester, BorderLayout.SOUTH);

        notReady.addChangeListener(value -> { if (!loading) onChange.run(); });
        stripIdentity.setOpaque(false);
        stripIdentity.addActionListener(e -> { if (!loading) onChange.run(); });
        JPanel stripRow = flow();
        stripRow.add(stripIdentity);
        stripSection = Section.of("Captured identity",
                "On: cookies and headers the request was captured with (this provider's names and the usual session"
                        + " names) are removed before this user's session is injected, so a request captured as Alice and"
                        + " sent as Bob does not keep Alice's cookies. Off: only the names the rules set are replaced.",
                stripRow);
        JPanel notReadyRow = flow();
        notReadyRow.add(notReady);
        add(Section.stack(
                Section.of("When the session is not ready",
                        "Login failing or paused, or a value the injection rules need is missing. Default: a Corestra"
                                + " response, so the captured or stale identity is never sent.", notReadyRow),
                stripSection,
                Section.of("Re-login on live failure",
                        "When a response the Session Handler handles matches a Failure rule.", modeRow),
                Section.of("Resend after re-login",
                        "Only these methods are replayed. Replaying a POST can change state twice.", methodsPanel),
                Section.of("Never re-login or resend for these paths",
                        "One pattern per row, matched against path + query. Logout-like requests would end the fresh"
                                + " session. Live traffic only: Access Testing runs ignore this.", patterns)),
                BorderLayout.NORTH);
        load(true, LiveResendPolicy.defaults());
    }

    /** Shows a policy; {@code reloginOn = false} selects Off. Does not notify. */
    public void load(boolean reloginOn, LiveResendPolicy policy) {
        LiveResendPolicy shown = policy == null ? LiveResendPolicy.defaults() : policy;
        loading = true;
        try {
            anyMethod = shown.methods().contains(LiveResendPolicy.ANY_METHOD);
            List<String> stored = shown.methods().stream().filter(m -> !m.equals(LiveResendPolicy.ANY_METHOD)).toList();
            LinkedHashSet<String> known = new LinkedHashSet<>(STANDARD_METHODS);
            known.addAll(stored);
            rebuildChips(List.copyOf(known), anyMethod ? List.copyOf(known) : stored);
            lastMethods = stored.isEmpty() ? LiveResendPolicy.DEFAULT_METHODS : stored;
            mode.setSelected(!reloginOn ? Mode.OFF : shown.methods().isEmpty() ? Mode.RELOGIN : Mode.RESEND);
            rebuildPatterns(PathPatterns.split(shown.ignorePathRegex()));
            notReady.setSelected(shown.notReady());
            stripIdentity.setSelected(shown.stripCapturedIdentity());
        } finally {
            loading = false;
        }
        refreshState();
    }

    /** The selected mode. */
    public Mode mode() {
        return mode.getSelected();
    }

    /** Selects a mode without notifying (e.g. the caller's retry policy changed elsewhere). */
    public void setMode(Mode value) {
        loading = true;
        try {
            mode.setSelected(value);
        } finally {
            loading = false;
        }
        refreshState();
    }

    /**
     * Follows the caller's retry policy changed elsewhere, without notifying: off = Off; on keeps Re-login only /
     * Re-login + resend, or derives it from the chips when the mode was Off.
     */
    public void setReloginOn(boolean on) {
        if (!on) {
            setMode(Mode.OFF);
        } else if (mode() == Mode.OFF) {
            setMode(methods.getValues().isEmpty() && !anyMethod ? Mode.RELOGIN : Mode.RESEND);
        }
    }

    /** Also runs {@code listener} at every key typed into a path pattern. */
    public void addTypingListener(Runnable listener) {
        onTyping = Objects.requireNonNull(listener, "listener");
    }

    /** Called when the user picks another mode (before {@code onChange}). */
    public void addModeListener(Consumer<Mode> listener) {
        modeListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Replaces the muted note next to the mode (e.g. what Off also changes). */
    public void setModeNote(String text) {
        modeNote.setText(text == null || text.isBlank() ? " " : text);
    }

    /**
     * The policy being edited: Re-login only stores no method; Off and Re-login + resend store the chips.
     *
     * @throws IllegalArgumentException for an invalid pattern
     */
    public LiveResendPolicy policy() {
        List<Row> rows = patternRows();
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            String error = row.enabled() ? PathPatterns.error(row) : null;
            if (error != null) throw new IllegalArgumentException("Path pattern " + (i + 1) + " is invalid: " + error);
        }
        List<String> stored = mode() == Mode.RELOGIN ? List.of()
                : anyMethod ? List.of(LiveResendPolicy.ANY_METHOD) : methods.getValues();
        return new LiveResendPolicy(stored, PathPatterns.join(rows), notReady.getSelected(),
                stripSection.isVisible() && stripIdentity.isSelected());
    }

    /** Shows the "Captured identity" option (Auth Providers; a standalone profile has no user to strip for). */
    public void setStripIdentityShown(boolean shown) {
        stripSection.setVisible(shown);
    }

    /** The not-ready control (tests, focus). */
    public SegmentedControl<LiveResendPolicy.NotReady> notReadyControl() {
        return notReady;
    }

    /** The "Strip captured identity" box (tests, focus). */
    public JCheckBox stripIdentityBox() {
        return stripIdentity;
    }

    /** The pattern rows as shown, including text still being typed. */
    public List<Row> patternRows() {
        return lines.stream().map(PatternLine::row).toList();
    }

    /** Replaces the pattern rows without notifying. */
    public void setPatterns(List<Row> rows) {
        rebuildPatterns(rows == null ? List.of() : rows);
        refreshState();
    }

    /** The "Reset to defaults" button of the pattern list. */
    public JButton resetPatternsButton() {
        return resetPatterns;
    }

    /** The method chips (tests, focus). */
    public ChipField methodsField() {
        return methods;
    }

    /** The mode control (tests, focus). */
    public SegmentedControl<Mode> modeControl() {
        return mode;
    }

    /** The "Test path" input. */
    public JTextField testPathField() {
        return testPath;
    }

    /** The "Test path" result line. */
    public String testResult() {
        return testResult.getText();
    }

    /** Read-only (e.g. while Authentication is locked) or editable. */
    public void setEditable(boolean value) {
        editable = value;
        refreshState();
    }

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(java.awt.Rectangle visible, int orientation, int direction) {
        return 16;
    }

    @Override
    public int getScrollableBlockIncrement(java.awt.Rectangle visible, int orientation, int direction) {
        return Math.max(16, visible.height - 32);
    }

    /** Fills the scroll pane's width (text wraps) and scrolls vertically. */
    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return getParent() != null && getParent().getHeight() > getPreferredSize().height;
    }

    private void modePicked(Mode picked) {
        if (loading) return;
        if (picked == Mode.RELOGIN) {
            if (!methods.getValues().isEmpty()) lastMethods = methods.getValues();
        } else if (picked == Mode.RESEND && methods.getValues().isEmpty() && !anyMethod) {
            setChipValues(lastMethods);
        }
        refreshState();
        for (Consumer<Mode> listener : List.copyOf(modeListeners)) listener.accept(picked);
        onChange.run();
    }

    private void setMethods(List<String> values, boolean all) {
        anyMethod = all;
        setChipValues(all ? options : values);
        if (!values.isEmpty() || all) lastMethods = all ? LiveResendPolicy.DEFAULT_METHODS : values;
        syncModeWithMethods();
        refreshState();
        onChange.run();
    }

    private void chipsEdited(List<String> values) {
        anyMethod = anyMethod && values.size() == options.size();
        if (!values.isEmpty()) lastMethods = values;
        syncModeWithMethods();
        refreshState();
        onChange.run();
    }

    /** No method left = Re-login only, methods picked = Re-login + resend (Off stays Off). */
    private void syncModeWithMethods() {
        if (mode() == Mode.OFF) return;
        boolean none = methods.getValues().isEmpty() && !anyMethod;
        Mode next = none ? Mode.RELOGIN : Mode.RESEND;
        if (next != mode()) {
            loading = true;
            try {
                mode.setSelected(next);
            } finally {
                loading = false;
            }
            for (Consumer<Mode> listener : List.copyOf(modeListeners)) listener.accept(next);
        }
    }

    private void setChipValues(List<String> values) {
        LinkedHashSet<String> wanted = new LinkedHashSet<>(options);
        wanted.addAll(values);
        if (wanted.size() != options.size()) {
            rebuildChips(List.copyOf(wanted), values);
        } else {
            methods.setValues(values);
        }
    }

    private void rebuildChips(List<String> chipOptions, List<String> values) {
        options = chipOptions;
        methods = ChipField.toggle(chipOptions).casing(ChipValues.Case.UPPER);
        methods.setValues(values);
        methods.addChangeListener(this::chipsEdited);
        methods.getAccessibleContext().setAccessibleName("Methods resent after re-login");
        chipsHolder.removeAll();
        chipsHolder.add(methods, BorderLayout.CENTER);
        chipsHolder.revalidate();
        chipsHolder.repaint();
    }

    private void refreshState() {
        boolean methodsOn = editable && mode() != Mode.OFF;
        mode.setEnabled(editable);
        notReady.setEnabled(editable);
        stripIdentity.setEnabled(editable);
        methods.setEnabled(methodsOn);
        quickButtons.forEach(b -> b.setEnabled(methodsOn));
        methodsNote.setText(mode() == Mode.OFF ? "Not used while re-login is Off."
                : anyMethod ? "All methods (*)."
                : methods.getValues().isEmpty() ? "Nothing is resent." : " ");
        addPattern.setEnabled(editable);
        resetPatterns.setEnabled(editable);
        for (PatternLine line : lines) line.setEditable(editable);
        updateTest();
    }

    private void structural(Consumer<List<Row>> change, boolean focusLast) {
        List<Row> rows = new ArrayList<>(patternRows());
        change.accept(rows);
        rebuildPatterns(rows);
        refreshState();
        if (focusLast && !lines.isEmpty()) lines.getLast().text.requestFocusInWindow();
        onChange.run();
    }

    private void rebuildPatterns(List<Row> rows) {
        lines.clear();
        patternList.removeAll();
        if (rows.isEmpty()) {
            patternList.add(left(muted("No patterns: every failed live request may re-login.")));
        }
        for (Row row : rows) {
            PatternLine line = new PatternLine(row);
            lines.add(line);
            patternList.add(line.panel);
        }
        patternList.revalidate();
        patternList.repaint();
    }

    private void updateTest() {
        String path = testPath.getText();
        if (path.isBlank()) {
            testResult.setText(" ");
            return;
        }
        List<Row> rows = patternRows();
        int match = PathPatterns.firstMatch(rows, path);
        testResult.setText(match < 0 ? "No pattern matches: re-login and resend apply."
                : "Matches \"" + rows.get(match).pattern() + "\": never re-login or resend.");
    }

    private JButton quick(String label, String tooltip, Runnable action) {
        JButton button = StyledButton.ghost(label);
        button.setToolTipText(Tooltips.text(tooltip));
        button.addActionListener(e -> action.run());
        quickButtons.add(button);
        return button;
    }

    private static JPanel flow() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        panel.setOpaque(false);
        return panel;
    }

    private static <C extends JComponent> C left(C c) {
        c.setAlignmentX(LEFT_ALIGNMENT);
        return c;
    }

    private static JLabel muted(String text) {
        return new JLabel(text) {
            @Override
            public Color getForeground() {
                return UiPalette.muted();
            }
        };
    }

    /** One pattern row: On, pattern (RegexField for regex kinds), Kind, "default" pill, remove. */
    private final class PatternLine {
        final JPanel panel = new JPanel(new BorderLayout(6, 0)) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        final JCheckBox on = new SwitchBox();
        final JTextField text;
        final JComponent field;
        final JComboBox<Kind> kind = new JComboBox<>(Kind.values());
        final StatusPill pill = new StatusPill("default", UiPalette.Tone.MUTED);
        final JButton remove = StyledButton.icon("✕", "Remove this pattern");

        PatternLine(Row row) {
            panel.setOpaque(false);
            panel.setAlignmentX(LEFT_ALIGNMENT);
            panel.setBorder(BorderFactory.createEmptyBorder(1, 0, 1, 0));
            on.setSelected(row.enabled());
            on.setOpaque(false);
            on.setToolTipText("Off rows are kept while this editor is open but are not saved");
            if (row.kind() == Kind.REGEX || row.kind() == Kind.ADVANCED) {
                RegexField regex = new RegexField(24);
                regex.setText(row.pattern());
                regex.setSamples(() -> testPath.getText().isBlank() ? List.of() : List.of(testPath.getText()));
                text = regex.textField();
                field = regex;
            } else {
                text = new JTextField(row.pattern(), 24);
                field = text;
            }
            text.getAccessibleContext().setAccessibleName("Path pattern");
            kind.setSelectedItem(row.kind());
            kind.setToolTipText(Tooltips.text("Regex · i = case-insensitive regex; Contains / Prefix = literal text, case-insensitive;"
                    + " Advanced regex = stored as typed"));
            JPanel west = flow();
            west.add(on);
            JPanel east = flow();
            east.add(kind);
            east.add(pill);
            east.add(remove);
            panel.add(west, BorderLayout.WEST);
            panel.add(field, BorderLayout.CENTER);
            panel.add(east, BorderLayout.EAST);
            pill.setVisible(row.isDefault());

            on.addActionListener(e -> committed());
            text.addActionListener(e -> committed());
            text.getDocument().addDocumentListener(new DocumentListener() {
                @Override public void insertUpdate(DocumentEvent e) { onTyping.run(); }
                @Override public void removeUpdate(DocumentEvent e) { onTyping.run(); }
                @Override public void changedUpdate(DocumentEvent e) { }
            });
            text.addFocusListener(new FocusAdapter() {
                @Override
                public void focusLost(FocusEvent e) {
                    if (!e.isTemporary()) committed();
                }
            });
            kind.addActionListener(e -> {
                if (kind.getSelectedItem() != row.kind()) {
                    int index = lines.indexOf(this);
                    structural(rows -> rows.set(index, row().withKind((Kind) kind.getSelectedItem())), false);
                }
            });
            remove.addActionListener(e -> {
                int index = lines.indexOf(this);
                structural(rows -> rows.remove(index), false);
            });
        }

        Row row() {
            Object k = kind.getSelectedItem();
            return new Row(on.isSelected(), text.getText(), k instanceof Kind value ? value : Kind.REGEX);
        }

        void committed() {
            if (loading) return;
            pill.setVisible(row().isDefault());
            updateTest();
            onChange.run();
        }

        void setEditable(boolean value) {
            on.setEnabled(value);
            text.setEditable(value);
            field.setEnabled(value);
            kind.setEnabled(value);
            remove.setEnabled(value);
        }
    }
}
