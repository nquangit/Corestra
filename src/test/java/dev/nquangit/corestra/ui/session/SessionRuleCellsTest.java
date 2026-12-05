package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import org.junit.jupiter.api.Test;

import javax.swing.table.DefaultTableModel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionRuleCellsTest {
    @Test
    void rawBodyInjectionGreysSelectorAndStrategyAndClearsTheSelector() {
        DefaultTableModel model = SessionHandlerPanel.injectionTableModel();
        model.addRow(new Object[]{true, InjectRule.Target.REQUEST_HEADER, "Authorization", "Bearer {{session.t}}",
                InjectRule.WriteStrategy.OVERWRITE, "", ""});
        assertTrue(model.isCellEditable(0, 2));
        assertTrue(model.isCellEditable(0, 4));
        model.setValueAt(InjectRule.Target.REQUEST_RAW_BODY_REPLACE, 0, 1);
        assertFalse(model.isCellEditable(0, 2));
        assertFalse(model.isCellEditable(0, 4));
        assertTrue(model.isCellEditable(0, 3));
        assertEquals("", model.getValueAt(0, 2));
        assertEquals("Bearer {{session.t}}", model.getValueAt(0, 3));
    }

    @Test
    void regexInputAndGroupOnlyApplyToRegexAndBodyTextNeedsNoSelector() {
        DefaultTableModel model = SessionHandlerPanel.extractionTableModel();
        model.addRow(new Object[]{true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.REGEX, "token=(\\w+)",
                ExtractRule.RegexSource.HEADERS, 1, "token", "", ""});
        assertTrue(model.isCellEditable(0, 4));
        assertTrue(model.isCellEditable(0, 5));
        model.setValueAt(ExtractRule.ExtractorType.JSON_PATH, 0, 2);
        assertTrue(model.isCellEditable(0, 3));
        assertFalse(model.isCellEditable(0, 4));
        assertFalse(model.isCellEditable(0, 5));
        assertEquals("", model.getValueAt(0, 4));
        assertEquals("", model.getValueAt(0, 5));
        model.setValueAt(ExtractRule.ExtractorType.BODY_TEXT, 0, 2);
        assertFalse(model.isCellEditable(0, 3));
        assertEquals("", model.getValueAt(0, 3));
        assertTrue(model.isCellEditable(0, 6));
    }
}
