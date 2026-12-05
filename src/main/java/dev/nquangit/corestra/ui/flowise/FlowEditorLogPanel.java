package dev.nquangit.corestra.ui.flowise;

import javax.swing.*;
import java.awt.*;

/** Switches the entire workspace between editing and history without duplicating native editors. */
public final class FlowEditorLogPanel extends JPanel {
    private final CardLayout layout = new CardLayout();
    private final JPanel cards = new JPanel(layout);
    private final JToggleButton editor = new JToggleButton("Editor"), history = new JToggleButton("Flow Log");

    /** Reuses the supplied editor and log at full available height. */
    public FlowEditorLogPanel(JComponent editorPanel, FlowLogPanel logPanel) {
        this(editorPanel, logPanel, null);
    }

    /** Same, with an extra control (e.g. Send via) on the right of the compact view strip. */
    public FlowEditorLogPanel(JComponent editorPanel, FlowLogPanel logPanel, JComponent trailing) {
        super(new BorderLayout());
        JPanel toggles = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        toggles.setOpaque(false);
        ButtonGroup group = new ButtonGroup();
        Font font = UIManager.getFont("Label.font");
        for (JToggleButton button : new JToggleButton[]{editor, history}) {
            group.add(button); toggles.add(button);
            button.putClientProperty("JButton.buttonType", "toolBarButton");
            button.setMargin(new Insets(1, 6, 1, 6)); button.setFocusPainted(false);
            if (font != null) button.setFont(font.deriveFont(font.getSize2D() - 1f));
        }
        editor.setToolTipText("Edit the selected request, its response and rules");
        history.setToolTipText("Use the full workspace to browse actual sent requests and received responses");
        JPanel strip = new JPanel(new BorderLayout(8, 0));
        strip.setBorder(BorderFactory.createEmptyBorder(1, 2, 1, 4));
        strip.add(toggles, BorderLayout.WEST);
        if (trailing != null) strip.add(trailing, BorderLayout.EAST);
        cards.add(editorPanel, "editor"); cards.add(logPanel, "log");
        editor.addActionListener(e -> showLog(false)); history.addActionListener(e -> showLog(true));
        add(strip, BorderLayout.NORTH); add(cards, BorderLayout.CENTER); showLog(false);
    }

    /** Returns whether the full-height history view is active. */
    public boolean isLogVisible() { return history.isSelected(); }

    /** Changes views without modifying the selected request or any unsaved editor content. */
    public void showLog(boolean visible) {
        (visible ? history : editor).setSelected(true); layout.show(cards, visible ? "log" : "editor");
    }
}
