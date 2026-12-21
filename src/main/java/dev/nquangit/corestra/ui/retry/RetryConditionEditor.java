package dev.nquangit.corestra.ui.retry;

import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.http.retry.RetryCondition;
import dev.nquangit.corestra.http.retry.RetryConditionSource;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.SwitchBox;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrapLayout;

import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.function.Consumer;

/**
 * One condition line inside a {@code ConditionGroups} card: On, source, header/JSON selector (only when the source
 * needs one), operator, value (chips for "is one of"), Aa (case-sensitive) and NOT. Reports every edit and shows
 * why the condition is incomplete right under it.
 */
final class RetryConditionEditor extends JPanel {
    private ConditionDraft draft;
    private final Consumer<ConditionDraft> edited;
    private final SwitchBox on = new SwitchBox("");
    private final JComboBox<RetryConditionSource> source = EnumLabels.combo(RetryConditionSource.values());
    private final JTextField selector = new JTextField(12);
    private final JComboBox<StepConditionOperator> operator = EnumLabels.combo(StepConditionOperator.values());
    private final JTextField value = new JTextField(14);
    private final ChipField values = ChipField.free("Type a value, then Enter or comma").splitOnWhitespace(false);
    private final JToggleButton caseSensitive = new JToggleButton("Aa");
    private final JToggleButton negate = new JToggleButton("NOT");
    private final JLabel error = new JLabel(" ") {
        @Override
        public Color getForeground() {
            return UiPalette.Tone.BAD.foreground();
        }
    };
    private boolean loading;

    RetryConditionEditor(ConditionDraft initial, Consumer<ConditionDraft> edited) {
        super(new BorderLayout(0, 0));
        setOpaque(false);
        this.draft = initial;
        this.edited = edited;
        on.setToolTipText("Condition enabled");
        selector.setToolTipText("Header name, or JSON path such as $.error.code");
        value.setToolTipText("Text to compare; regex for 'matches regex'; a number for numeric operators");
        caseSensitive.setToolTipText("Compare case-sensitively (text and regex ignore case otherwise)");
        negate.setToolTipText("Invert this condition");
        for (JToggleButton toggle : new JToggleButton[]{caseSensitive, negate}) {
            toggle.setFocusable(true);
            toggle.setMargin(new java.awt.Insets(1, 5, 1, 5));
        }
        JPanel line = new JPanel(new WrapLayout(FlowLayout.LEFT, 4, 1));
        line.setOpaque(false);
        line.add(on);
        line.add(source);
        line.add(selector);
        line.add(operator);
        line.add(value);
        line.add(values);
        line.add(caseSensitive);
        line.add(negate);
        Font font = error.getFont();
        if (font != null) error.setFont(font.deriveFont(Math.max(9f, font.getSize2D() - 1f)));
        add(line, BorderLayout.CENTER);
        add(error, BorderLayout.SOUTH);
        load();

        on.addItemListener(event -> change(draft.withEnabled(on.isSelected())));
        source.addActionListener(event -> change(draft.withSource((RetryConditionSource) source.getSelectedItem())));
        operator.addActionListener(event -> change(draft.withOperator((StepConditionOperator) operator.getSelectedItem())));
        caseSensitive.addItemListener(event -> change(draft.withCaseSensitive(caseSensitive.isSelected())));
        negate.addItemListener(event -> change(draft.withNegate(negate.isSelected())));
        values.addChangeListener(list -> change(draft.withValues(list)));
        listen(selector, text -> change(draft.withSelector(text)));
        listen(value, text -> change(draft.withValue(text)));
    }

    private void listen(JTextField field, Consumer<String> onText) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { onText.accept(field.getText()); }
            @Override public void removeUpdate(DocumentEvent e) { onText.accept(field.getText()); }
            @Override public void changedUpdate(DocumentEvent e) { }
        });
    }

    private void change(ConditionDraft next) {
        if (loading || next.equals(draft)) return;
        boolean structural = next.source() != draft.source() || next.operator() != draft.operator();
        draft = next;
        if (structural) load(); // shows/hides the selector, value and Aa fields; clears values that no longer apply
        else refreshError();
        edited.accept(draft);
    }

    private void load() {
        loading = true;
        try {
            on.setSelected(draft.enabled());
            source.setSelectedItem(draft.source());
            selector.setText(draft.selector());
            selector.setVisible(draft.source().needsSelector());
            operator.setSelectedItem(draft.operator());
            boolean needsValue = draft.operator().needsValue();
            value.setText(draft.value());
            value.setVisible(needsValue && !draft.listValue());
            values.setValues(draft.values());
            values.setVisible(needsValue && draft.listValue());
            caseSensitive.setSelected(draft.caseSensitive());
            caseSensitive.setVisible(RetryCondition.isTextual(draft.operator()));
            negate.setSelected(draft.negate());
        } finally {
            loading = false;
        }
        refreshError();
        revalidate();
        repaint();
    }

    private void refreshError() {
        String problem = draft.error();
        error.setText(problem == null ? "" : problem);
        error.setVisible(problem != null);
        revalidate();
    }
}
