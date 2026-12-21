package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.BoxLayout;
import javax.swing.JPanel;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SwitchBoxTest {
    @Test
    void boxLayoutRowGivesTheWholeLabel() {
        SwitchBox strict = new SwitchBox("Strict");
        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.add(strict);
        row.setSize(600, 40);
        row.doLayout();
        assertEquals(strict.getPreferredSize().width, strict.getWidth());
    }
}
