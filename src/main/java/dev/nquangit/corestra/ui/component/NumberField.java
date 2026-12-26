package dev.nquangit.corestra.ui.component;

import javax.swing.JFormattedTextField;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.text.DefaultFormatterFactory;
import javax.swing.text.NumberFormatter;
import java.text.ParseException;

/** Number spinners that refuse text a number format would quietly change ("30s" as 30, "1,5" as 15). */
public final class NumberField {
    private NumberField() {
    }

    /** Makes {@code spinner} strict and keeps text it refuses in the field when the focus leaves (by default it is dropped). */
    public static JSpinner keepsTyped(JSpinner spinner) {
        JSpinner.NumberEditor editor = (JSpinner.NumberEditor) spinner.getEditor();
        SpinnerNumberModel model = (SpinnerNumberModel) spinner.getModel();
        String fraction = model.getStepSize().doubleValue() % 1 == 0 ? null // a field that steps by whole numbers takes only those
                : "\\d+" + java.util.regex.Pattern.quote("" + editor.getFormat().getDecimalFormatSymbols().getDecimalSeparator()) + "\\d+";
        NumberFormatter strict = new NumberFormatter(editor.getFormat()) {
            @Override public Comparable<?> getMinimum() { return model.getMinimum(); }
            @Override public Comparable<?> getMaximum() { return model.getMaximum(); }
            @Override public Object stringToValue(String text) throws ParseException {
                Object value = super.stringToValue(text);
                return fraction != null && text.strip().matches(fraction) ? value : whole(text, value, this);
            }
        };
        strict.setValueClass(model.getMinimum().getClass()); // a model built from longs holds doubles; the range check needs one class
        editor.getTextField().setFormatterFactory(new DefaultFormatterFactory(strict));
        editor.getTextField().setFocusLostBehavior(JFormattedTextField.COMMIT);
        return spinner;
    }

    /** The number shown, typed or set; throws for text that is no whole number in range. */
    public static Number read(JSpinner spinner) throws ParseException {
        JFormattedTextField field = ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField();
        return (Number) whole(field.getText(), field.getFormatter().stringToValue(field.getText()), field.getFormatter());
    }

    /** Takes the typed text as the spinner's value; refuses it naming the field and its range. */
    public static void commit(JSpinner spinner, String name) {
        try {
            spinner.commitEdit();
        } catch (ParseException refused) {
            throw new IllegalArgumentException(problem(spinner, name));
        }
    }

    /** "Max retries: "99" is not a number from 1 to 10". */
    public static String problem(JSpinner spinner, String name) {
        SpinnerNumberModel range = (SpinnerNumberModel) spinner.getModel();
        return name + ": \"" + ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().getText() + "\" is not a number from "
                + ((Number) range.getMinimum()).longValue() + " to " + ((Number) range.getMaximum()).longValue();
    }

    /** {@code value} when {@code text} is only digits or exactly how the field writes it (with this locale's grouping signs). */
    private static Object whole(String text, Object value, JFormattedTextField.AbstractFormatter formatter) throws ParseException {
        String typed = text == null ? "" : text.strip();
        if (!typed.isEmpty() && typed.codePoints().allMatch(Character::isDigit) || typed.equals(formatter.valueToString(value))) return value;
        throw new ParseException(typed, 0);
    }
}
