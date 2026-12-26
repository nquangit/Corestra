package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UnsavedChanges;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;

/**
 * The inline rule editor page of the Flowise Rules tab: header "← Rules · Extract rule" with the Enabled switch and Save, a
 * problem strip (step or rule deleted meanwhile, with "Save as new rule"), then the {@link RuleEditorDialog} form
 * built in page mode. Non-modal: the request/response editors stay usable while it is open.
 */
final class RuleEditorPage extends JPanel {

    final RuleEditSession session;
    private final JPanel form;
    private final List<String> baseline;
    private final WrappedText problem = new WrappedText("", 400);
    private final StyledButton saveAsNew = StyledButton.neutral("Save as new rule");
    private final JPanel problemStrip = new JPanel(new BorderLayout(6, 0));

    RuleEditorPage(RuleEditSession session, JPanel form, Runnable onCancel, Runnable onSave, Runnable onSaveAsNew) {
        super(new BorderLayout(0, 4));
        this.session = session;
        this.form = form;
        setName("ruleEditorPage");
        StyledButton back = StyledButton.ghost("← Rules");
        back.setToolTipText("Back to the rule list, Esc (asks first when there are unsaved changes)");
        back.addActionListener(event -> onCancel.run());
        JLabel title = new JLabel("· " + (session.extract() ? "Extract" : "Inject") + " rule");
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        left.setOpaque(false);
        left.add(back);
        left.add(title);
        StyledButton save = StyledButton.neutral("Save"); // Run flow is the orange one on this screen
        save.setName("ruleEditorSave");
        save.addActionListener(event -> onSave.run());
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        right.setOpaque(false);
        if (form.getClientProperty(RuleEditorDialog.ENABLED_BOX) instanceof Component enabled) right.add(enabled);
        right.add(save);
        JPanel header = new JPanel(new BorderLayout());
        header.setBorder(BorderFactory.createEmptyBorder(4, 2, 0, 6));
        header.add(left, BorderLayout.WEST);
        header.add(right, BorderLayout.EAST);

        problem.setName("ruleEditorProblem");
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(problem, () -> UiPalette.Tone.BAD.foreground());
        problem.setOpaque(false);
        saveAsNew.setName("ruleEditorSaveAsNew");
        saveAsNew.addActionListener(event -> onSaveAsNew.run());
        problemStrip.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 6));
        problemStrip.add(problem, BorderLayout.CENTER);
        problemStrip.add(saveAsNew, BorderLayout.EAST);
        problemStrip.setVisible(false);
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.add(header, BorderLayout.NORTH);
        top.add(problemStrip, BorderLayout.SOUTH);

        add(top, BorderLayout.NORTH);
        add(form, BorderLayout.CENTER);
        baseline = state(this); // with the Enabled switch in the header
    }

    /** Whether any field differs from when the page opened. */
    boolean dirty() {
        return !state(this).equals(baseline);
    }

    /** Validates the form and, when valid, hands the rule to the form's {@code onSave}. */
    void submit() {
        if (form.getClientProperty(RuleEditorDialog.SAVE_BUTTON) instanceof JButton ok) ok.doClick(0);
    }

    /** Shows why the save failed; {@code saveAsNewLabel} null hides the "Save as new rule" button. */
    void showProblem(String message, String saveAsNewLabel) {
        problem.setText(message);
        saveAsNew.setVisible(saveAsNewLabel != null);
        if (saveAsNewLabel != null) saveAsNew.setText(saveAsNewLabel);
        problemStrip.setVisible(true);
        revalidate();
        repaint();
    }

    String problemText() {
        return problemStrip.isVisible() ? problem.getText() : "";
    }

    /** Puts the caret in the first text field on screen (the selector) so Esc and the save key work at once. */
    void focusFirstField() {
        JTextComponent first = firstField(form);
        if (first != null) first.requestFocusInWindow();
        // The live test's message area moves the caret on load and drags the scroll down; start at the top.
        javax.swing.SwingUtilities.invokeLater(() -> {
            if (first != null && javax.swing.SwingUtilities.getAncestorOfClass(javax.swing.JScrollPane.class, first)
                    instanceof javax.swing.JScrollPane scroll) {
                scroll.getViewport().setViewPosition(new java.awt.Point(0, 0));
            }
        });
    }

    private static JTextComponent firstField(Component component) {
        if (!component.isVisible()) return null; // the unused selector card, folded options
        if (component instanceof JTextComponent text && text.isEditable()) return text;
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                JTextComponent found = firstField(child);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Stops the live preview workers of the form and gives the steps back the room "More" took. */
    void close() {
        RuleEditorDialog.more(form, false);
        if (form.getClientProperty("cancelExtractionPreview") instanceof Runnable cancel) cancel.run();
    }

    /**
     * The values a user can edit under {@code root}, in tree order: editable text, combo selections, toggle buttons
     * (check boxes, segmented controls) and spinners. Read-only text (live test results, samples) is left out.
     */
    static List<String> state(Component root) {
        List<String> values = new ArrayList<>();
        collect(root, values);
        return values;
    }

    /** Keeps a typed text that is no number in range, so Save can say so: by default it is dropped when the focus leaves. */
    static JSpinner keepsTyped(JSpinner spinner) {
        ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().setFocusLostBehavior(javax.swing.JFormattedTextField.COMMIT);
        return spinner;
    }

    /** The number typed in {@code spinner}; throws with {@code problem} when it is none in range. */
    static int typedNumber(JSpinner spinner, String problem) {
        try {
            spinner.commitEdit();
        } catch (java.text.ParseException invalid) {
            throw new IllegalArgumentException(problem);
        }
        return (Integer) spinner.getValue();
    }

    private static void collect(Component component, List<String> values) {
        if (component instanceof JTextComponent text) {
            if (text.isEditable()) values.add(text.getText());
        } else if (component instanceof JComboBox<?> combo) {
            values.add(String.valueOf(combo.isEditable() ? combo.getEditor().getItem() : combo.getSelectedItem()));
            return; // the editable combo's own text field is read above
        } else if (component instanceof JSpinner spinner) {
            values.add(String.valueOf(spinner.getValue()));
            if (UnsavedChanges.typing(spinner)) values.add(((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().getText());
            return;
        } else if (component instanceof AbstractButton button && !(button instanceof JButton)) {
            values.add(String.valueOf(button.isSelected()));
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) collect(child, values);
        }
    }
}
