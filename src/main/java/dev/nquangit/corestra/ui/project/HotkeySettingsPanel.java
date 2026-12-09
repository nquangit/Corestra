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
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.Objects;
import java.util.function.Consumer;

/** Edits Corestra's Burp hotkeys; Apply validates, saves and re-registers them. */
public final class HotkeySettingsPanel extends JPanel {
    private final JTextField addToFlow = new JTextField(9);
    private final JTextField sendToManual = new JTextField(9);
    private final JTextField sessionHeader = new JTextField(9);
    private final JTextField selectSession = new JTextField(9);
    private final JTextField totpCodes = new JTextField(9);
    private final JTextField insertVariable = new JTextField(9);
    private final JLabel status = new JLabel(" ");

    /**
     * @param initial hotkeys shown at start
     * @param onApply saves and re-registers validated hotkeys
     */
    public HotkeySettingsPanel(CorestraHotkeys initial, Consumer<CorestraHotkeys> onApply) {
        super(new GridBagLayout());
        Objects.requireNonNull(onApply, "onApply");
        display(initial);
        String tip = "Burp hotkey format, e.g. Ctrl+Alt+F. Leave blank to disable.";
        add(new JLabel("Hotkeys"), cell(0, 0));
        // Two compact rows of label + field pairs so the panel fits a ~1280 px Burp window.
        field(0, 0, "Add to Flowise flow…", addToFlow, tip);
        field(0, 1, "Send to Manual flow…", sendToManual, tip);
        field(0, 2, "Copy credential / TOTP (anywhere in Burp)", totpCodes, tip + " Works in every Burp window, not only message editors.");
        field(1, 0, "Add session header (editor)", sessionHeader, tip);
        field(1, 1, "Select session (editor)", selectSession, tip);
        field(1, 2, "Insert session variable (editor)", insertVariable, tip);
        JButton apply = StyledButton.primary("Apply");
        apply.addActionListener(event -> {
            try {
                CorestraHotkeys hotkeys = new CorestraHotkeys(addToFlow.getText(), sendToManual.getText(),
                        sessionHeader.getText(), selectSession.getText(), totpCodes.getText(), insertVariable.getText());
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
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        buttons.setOpaque(false);
        buttons.add(apply);
        buttons.add(defaults);
        buttons.add(status);
        GridBagConstraints row = cell(2, 1);
        row.gridwidth = 6;
        add(buttons, row);
    }

    private void field(int row, int pair, String label, JTextField field, String tip) {
        add(new JLabel(label), cell(row, 1 + pair * 2));
        add(withTip(field, tip), cell(row, 2 + pair * 2));
    }

    private static GridBagConstraints cell(int row, int column) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = column;
        c.gridy = row;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(2, 6, 2, 0);
        return c;
    }

    private void display(CorestraHotkeys hotkeys) {
        addToFlow.setText(hotkeys.addToFlow());
        sendToManual.setText(hotkeys.sendToManual());
        sessionHeader.setText(hotkeys.sessionHeader());
        selectSession.setText(hotkeys.selectSession());
        totpCodes.setText(hotkeys.totpCodes());
        insertVariable.setText(hotkeys.insertVariable());
    }

    private static JTextField withTip(JTextField field, String tip) {
        field.setToolTipText(tip);
        return field;
    }
}
