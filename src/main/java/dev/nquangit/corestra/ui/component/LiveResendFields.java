package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.access.auth.LiveResendPolicy;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * One-row editor of a {@link LiveResendPolicy}: resend methods, never re-login / resend path regex, reset.
 * Used by the Auth Provider form and standalone Session profiles. {@link #policy()} throws
 * {@link IllegalArgumentException} on invalid input so callers report it through their own validation.
 */
public final class LiveResendFields extends JPanel {
    /** One-line guidance shown under the row. */
    public static final String HINT = "Live traffic handled by the Session Handler only (not Access runs): after a"
            + " re-login only these methods are resent, and matching paths never trigger re-login. The defaults exist"
            + " because replaying a POST or a logout can change state or end the fresh session.";

    private final JTextField methods = new JTextField(10);
    private final JTextField ignorePath = new JTextField(14);
    private final JButton reset = StyledButton.neutral("Reset to defaults");

    /** {@code onCommit} runs on Enter, focus loss and reset. */
    public LiveResendFields(Runnable onCommit) {
        super(new GridBagLayout());
        Objects.requireNonNull(onCommit, "onCommit");
        methods.setToolTipText("Methods resent once after a live re-login, comma-separated (GET, HEAD, OPTIONS)."
                + " * = all; empty = never resend.");
        ignorePath.setToolTipText("Requests whose path (with query) matches never trigger re-login and are never"
                + " resent. Blank = none.");
        reset.setToolTipText("GET, HEAD, OPTIONS and " + LiveResendPolicy.DEFAULT_IGNORE_PATH_REGEX);
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(0, 0, 0, 4);
        c.anchor = GridBagConstraints.WEST;
        add(label("Methods", methods), c);
        add(methods, c);
        add(label("Never re-login / resend paths (regex)", ignorePath), c);
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        add(ignorePath, c);
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        c.insets = new Insets(0, 0, 0, 0);
        add(reset, c);
        setPolicy(LiveResendPolicy.defaults());
        FocusAdapter commitOnFocusLoss = new FocusAdapter() {
            @Override public void focusLost(FocusEvent event) { onCommit.run(); }
        };
        for (JTextField field : List.of(methods, ignorePath)) {
            field.addActionListener(event -> onCommit.run());
            field.addFocusListener(commitOnFocusLoss);
        }
        reset.addActionListener(event -> {
            setPolicy(LiveResendPolicy.defaults());
            onCommit.run();
        });
    }

    /** Shows {@code policy} (null = defaults). */
    public void setPolicy(LiveResendPolicy policy) {
        LiveResendPolicy shown = policy == null ? LiveResendPolicy.defaults() : policy;
        methods.setText(String.join(", ", shown.methods()));
        ignorePath.setText(shown.ignorePathRegex());
    }

    /** The policy being edited; throws {@link IllegalArgumentException} for an invalid method or regex. */
    public LiveResendPolicy policy() {
        List<String> parsed = Arrays.stream(methods.getText().split("[,\\s]+")).filter(s -> !s.isBlank()).toList();
        return new LiveResendPolicy(parsed, ignorePath.getText());
    }

    public JTextField methodsField() { return methods; }

    public JTextField ignorePathField() { return ignorePath; }

    public JButton resetButton() { return reset; }

    private static JLabel label(String text, JTextField field) {
        JLabel label = new JLabel(text);
        label.setToolTipText(field.getToolTipText());
        label.setLabelFor(field);
        return label;
    }
}
