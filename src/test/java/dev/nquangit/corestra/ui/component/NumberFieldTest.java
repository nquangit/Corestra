package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NumberFieldTest {
    @Test
    void refusesWhatTheFormatWouldChange() {
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            JSpinner delay = NumberField.keepsTyped(new JSpinner(new SpinnerNumberModel(1_000L, 0L, 60_000L, 100L)));
            for (String text : new String[]{"9x", "1 000", "2.500", "1,5", "99999999", "-1", ""}) {
                type(delay, text);
                assertTrue(UnsavedChanges.typing(delay), text);
                assertThrows(IllegalArgumentException.class, () -> NumberField.commit(delay, "Delay"), text);
                assertEquals(1_000, ((Number) delay.getValue()).longValue(), text);
            }
            assertEquals("Delay: \"\" is not a number from 0 to 60000", NumberField.problem(delay, "Delay"));
            for (String text : new String[]{"2500", "2,500", "02500"}) {
                delay.setValue(1_000L);
                type(delay, text);
                NumberField.commit(delay, "Delay");
                assertEquals(2_500, ((Number) delay.getValue()).longValue(), text);
            }
            JSpinner factor = NumberField.keepsTyped(new JSpinner(new SpinnerNumberModel(2.0, 1.0, 10.0, 0.5)));
            type(factor, "2.50");
            NumberField.commit(factor, "Multiplier");
            assertEquals(2.5, factor.getValue());
            type(factor, "9x");
            assertThrows(IllegalArgumentException.class, () -> NumberField.commit(factor, "Multiplier"));
        } finally {
            Locale.setDefault(before);
        }
    }

    private static void type(JSpinner spinner, String text) {
        ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().setText(text);
    }
}
