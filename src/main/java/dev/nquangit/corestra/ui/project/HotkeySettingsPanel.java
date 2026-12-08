package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.actions.CorestraHotkeys;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiTheme;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import java.awt.Color;
import java.awt.FlowLayout;
import java.util.Objects;
import java.util.function.Consumer;

/** Edits Corestra's Burp hotkeys; Apply validates, saves and re-registers them. */
public final class HotkeySettingsPanel extends JPanel {
    private final JTextField addToFlow = new JTextField(9);
    private final JTextField sendToManual = new JTextField(9);
    private final JTextField sessionHeader = new JTextField(9);
    private final JTextField selectSession = new JTextField(9);
    private final JLabel status = new JLabel(" ");

    /**
     * @param initial hotkeys shown at start
     * @param onApply saves and re-registers validated hotkeys
     */
    public HotkeySettingsPanel(CorestraHotkeys initial, Consumer<CorestraHotkeys> onApply) {
        super(new FlowLayout(FlowLayout.LEFT, 6, 0));
        Objects.requireNonNull(onApply, "onApply");
        display(initial);
        String tip = "Burp hotkey format, e.g. Ctrl+Alt+F. Leave blank to disable.";
        add(new JLabel("Hotkeys:  Add to Flowise flow…"));
        add(withTip(addToFlow, tip));
        add(new JLabel("Send to Manual flow…"));
        add(withTip(sendToManual, tip));
        add(new JLabel("Add session header (editor)"));
        add(withTip(sessionHeader, tip));
        add(new JLabel("Select session (editor)"));
        add(withTip(selectSession, tip));
        JButton apply = StyledButton.primary("Apply");
        apply.addActionListener(event -> {
            try {
                CorestraHotkeys hotkeys = new CorestraHotkeys(addToFlow.getText(), sendToManual.getText(),
                        sessionHeader.getText(), selectSession.getText());
                onApply.accept(hotkeys);
                display(hotkeys);
                status.setForeground(javax.swing.UIManager.getColor("Label.foreground"));
                status.setText("Saved");
            } catch (IllegalArgumentException exception) {
                status.setForeground(UiTheme.pick(new Color(0xB00020), new Color(0xFF8A80)));
                status.setText(exception.getMessage());
            }
        });
        JButton defaults = StyledButton.neutral("Defaults");
        defaults.addActionListener(event -> display(CorestraHotkeys.defaults()));
        add(apply);
        add(defaults);
        add(status);
    }

    private void display(CorestraHotkeys hotkeys) {
        addToFlow.setText(hotkeys.addToFlow());
        sendToManual.setText(hotkeys.sendToManual());
        sessionHeader.setText(hotkeys.sessionHeader());
        selectSession.setText(hotkeys.selectSession());
    }

    private static JTextField withTip(JTextField field, String tip) {
        field.setToolTipText(tip);
        return field;
    }
}
