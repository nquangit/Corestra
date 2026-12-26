package dev.nquangit.corestra.ui.component;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.Arrays;

/**
 * Drop-in replacements for the {@link JOptionPane} dialogs that stay on screen whatever the text: a long message
 * (a URL, a step named after one, a pasted token) wraps instead of widening the dialog past the screen and hiding
 * its buttons, a very long one scrolls, and input fields and choice lists have a bounded width.
 */
public final class MessageDialogs {
    /** Longest line kept as JOptionPane's own single-line label. */
    static final int MAX_LINE_CHARS = 90;
    /** Most lines kept as JOptionPane's own labels. */
    static final int MAX_LINES = 25;
    private static final int WIDTH = 520;
    private static final int MAX_HEIGHT = 320;
    private static final int FIELD_COLUMNS = 36;
    private static final String CHOICE_PROTOTYPE = "x".repeat(48);

    private MessageDialogs() {
    }

    public static void showMessageDialog(Component parent, Object message) {
        JOptionPane.showMessageDialog(parent, fit(message));
    }

    public static void showMessageDialog(Component parent, Object message, String title, int messageType) {
        JOptionPane.showMessageDialog(parent, fit(message), title, messageType);
    }

    /**
     * Asks before a loss of data. {@code verb} is the red button that does it ("Delete 3 rows"), {@code keep} the one
     * that leaves everything as it is; Enter, Esc and ✕ mean {@code keep}. True = go ahead.
     */
    public static boolean confirm(Component parent, Object message, String title, String verb, String keep) {
        return choose(parent, message, title, StyledButton.confirmDanger(verb), StyledButton.neutral(keep));
    }

    /** Like {@link #confirm} for a step that loses no data (sending to the target, copying a secret): no red button. */
    public static boolean ask(Component parent, Object message, String title, String verb, String keep) {
        return choose(parent, message, title, StyledButton.neutral(verb), StyledButton.neutral(keep));
    }

    private static boolean choose(Component parent, Object message, String title, StyledButton go, StyledButton stay) {
        JOptionPane pane = question(message, go, stay);
        JDialog dialog = pane.createDialog(parent, title);
        dialog.setVisible(true);
        dialog.dispose();
        return pane.getValue() == go;
    }

    /** The pane of a question: its value is the button pressed, {@code stay} has the focus. */
    static JOptionPane question(Object message, StyledButton go, StyledButton stay) {
        JOptionPane pane = new JOptionPane(fit(message), JOptionPane.WARNING_MESSAGE, JOptionPane.DEFAULT_OPTION, null,
                new Object[]{go, stay}, stay);
        for (StyledButton button : new StyledButton[]{go, stay}) button.addActionListener(event -> pane.setValue(button));
        return pane;
    }

    public static int showOptionDialog(Component parent, Object message, String title, int optionType, int messageType,
                                       Icon icon, Object[] options, Object initialValue) {
        return JOptionPane.showOptionDialog(parent, fit(message), title, optionType, messageType, icon, options, initialValue);
    }

    public static String showInputDialog(Component parent, Object message) {
        return showInputDialog(parent, message, null);
    }

    public static String showInputDialog(Component parent, Object message, Object initialValue) {
        return (String) showInputDialog(parent, message, "Input", JOptionPane.QUESTION_MESSAGE, null, null, initialValue);
    }

    public static String showInputDialog(Component parent, Object message, String title, int messageType) {
        return (String) showInputDialog(parent, message, title, messageType, null, null, null);
    }

    /**
     * Like {@link JOptionPane#showInputDialog(Component, Object, String, int, Icon, Object[], Object)}: a text field
     * when {@code selectionValues} is null, else a choice list; returns null when cancelled.
     */
    public static Object showInputDialog(Component parent, Object message, String title, int messageType, Icon icon,
                                         Object[] selectionValues, Object initialValue) {
        JOptionPane pane = new JOptionPane(null, messageType, JOptionPane.OK_CANCEL_OPTION, icon);
        JComponent input;
        if (selectionValues == null) {
            JTextField field = new JTextField(FIELD_COLUMNS); // columns, not the text, decide the width
            field.setText(initialValue == null ? "" : String.valueOf(initialValue));
            field.selectAll();
            field.addActionListener(event -> pane.setValue(JOptionPane.OK_OPTION));
            input = field;
        } else {
            JComboBox<Object> choices = new JComboBox<>(selectionValues);
            choices.setPrototypeDisplayValue(CHOICE_PROTOTYPE);
            if (initialValue != null) choices.setSelectedItem(initialValue);
            input = choices;
        }
        pane.setMessage(new Object[]{fit(message), input});
        JDialog dialog = pane.createDialog(parent, title);
        dialog.addComponentListener(new ComponentAdapter() {
            @Override public void componentShown(ComponentEvent event) {
                input.requestFocusInWindow();
            }
        });
        dialog.setVisible(true);
        dialog.dispose();
        if (!Integer.valueOf(JOptionPane.OK_OPTION).equals(pane.getValue())) return null;
        return input instanceof JTextField field ? field.getText() : ((JComboBox<?>) input).getSelectedItem();
    }

    /** A message as JOptionPane would show it, with long or many-line text wrapped (and scrolled when tall). */
    static Object fit(Object message) {
        if (message instanceof Object[] parts) return Arrays.stream(parts).map(MessageDialogs::fit).toArray();
        if (message instanceof JComponent content) UiPolish.apply(content); // tables look as they do on screen
        if (!(message instanceof String text) || !needsWrap(text)) return message;
        WrappedText wrapped = new WrappedText(text, WIDTH);
        if (wrapped.getPreferredSize().height <= MAX_HEIGHT) return wrapped;
        JScrollPane scroll = new JScrollPane(wrapped, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setPreferredSize(new Dimension(WIDTH + 20, MAX_HEIGHT));
        return scroll;
    }

    /** Whether {@code text} has a line too long for one screen-friendly label, or too many lines. */
    static boolean needsWrap(String text) {
        String[] lines = text.split("\\R", -1);
        return lines.length > MAX_LINES || Arrays.stream(lines).anyMatch(line -> line.length() > MAX_LINE_CHARS);
    }
}
