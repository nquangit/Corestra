package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.persistence.HttpSendMode;

import javax.swing.ButtonGroup;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JPanel;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.util.Objects;

/** Compact per-request routing selector; does not add a flow-wide setting. */
public final class RequestSendModeControl extends JPanel {
    private static final String TOOLTIP = "Overrides Project settings for this request only. Proxy Pipeline uses the Project proxy host/port.";
    private final FlowWorkspaceController controller;
    private final JComboBox<Choice> choices = new JComboBox<>(Choice.values());
    private boolean refreshing;

    /** Creates a reusable per-request transport selector. */
    public RequestSendModeControl(FlowWorkspaceController controller) {
        super(new BorderLayout(4, 0));
        this.controller = Objects.requireNonNull(controller, "controller");
        setOpaque(false);
        choices.setName("requestSendMode");
        choices.setToolTipText(TOOLTIP);
        // Closed box stays short ("default", the item's toString); only open-list rows (index >= 0) get the full explanation.
        javax.swing.ListCellRenderer<? super Choice> base = choices.getRenderer();
        choices.setRenderer((list, value, index, selected, focus) -> {
            java.awt.Component c = base.getListCellRendererComponent(list, value, index, selected, focus);
            if (index >= 0 && value != null && c instanceof JLabel label) label.setText(value.label);
            return c;
        });
        choices.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            // The popup is as wide as the closed box by default; widen it so full labels are not clipped.
            @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                Object popup = choices.getUI().getAccessibleChild(choices, 0);
                if (!(popup instanceof javax.swing.JPopupMenu menu)) return;
                int width = 0;
                for (int i = 0; i < choices.getItemCount(); i++)
                    width = Math.max(width, new JLabel(choices.getItemAt(i).label).getPreferredSize().width);
                java.awt.Component scroll = menu.getComponentCount() > 0 ? menu.getComponent(0) : null;
                if (scroll != null) {
                    Dimension size = scroll.getPreferredSize();
                    scroll.setPreferredSize(new Dimension(Math.max(size.width, width + 24), size.height));
                }
            }
            @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }
            @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
        });
        JLabel label = new JLabel("Send via");
        label.setLabelFor(choices);
        label.setForeground(UIManager.getColor("Label.disabledForeground"));
        Font font = UIManager.getFont("Label.font");
        if (font != null) { label.setFont(font.deriveFont(font.getSize2D() - 1f)); choices.setFont(font.deriveFont(font.getSize2D() - 1f)); }
        add(label, BorderLayout.WEST);
        add(choices, BorderLayout.CENTER);
        choices.addActionListener(event -> {
            if (!refreshing && choices.isEnabled()) {
                controller.setSelectedStepSendModeOverride(((Choice) choices.getSelectedItem()).mode);
            }
        });
        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    /** Keeps the header control sized to its current font and theme. */
    @Override public Dimension getMaximumSize() { return getPreferredSize(); }

    /** Builds a "Send via" submenu for one step's right-click menu; choosing an item selects that step and saves it. */
    public static JMenu menu(FlowWorkspaceController controller, FlowStep step) {
        JMenu menu = new JMenu("Send via");
        menu.setToolTipText(TOOLTIP);
        ButtonGroup group = new ButtonGroup();
        for (Choice choice : Choice.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(choice.label, choice.mode == step.sendModeOverride());
            item.addActionListener(e -> {
                controller.setSelectedStep(step);
                controller.setSelectedStepSendModeOverride(choice.mode);
            });
            group.add(item);
            menu.add(item);
        }
        return menu;
    }

    /** Short row marker for a step that overrides Project settings, or {@code null} when it inherits them. */
    static String marker(HttpSendMode mode) {
        return mode == null ? null : mode == HttpSendMode.PROXY_PIPELINE ? "Proxy" : "Std";
    }

    /** Full label of a send mode for tooltips. */
    static String label(HttpSendMode mode) {
        for (Choice choice : Choice.values()) if (choice.mode == mode) return choice.label;
        return Choice.PROJECT.label;
    }

    private void refresh() {
        refreshing = true;
        try {
            FlowStep selected = controller.selectedStep();
            FlowDefinition flow = controller.activeFlow();
            FlowStep current = selected == null || flow == null ? null : flow.steps().stream()
                    .filter(step -> step.id().equals(selected.id())).findFirst().orElse(null);
            choices.setEnabled(current != null);
            HttpSendMode mode = current == null ? null : current.sendModeOverride();
            for (Choice choice : Choice.values()) {
                if (choice.mode == mode) choices.setSelectedItem(choice);
            }
        } finally {
            refreshing = false;
        }
    }

    private enum Choice {
        PROJECT("default (= Use Project settings)", "default", null),
        STANDARD("Standard", "Standard", HttpSendMode.STANDARD),
        PROXY("Proxy Pipeline", "Proxy Pipeline", HttpSendMode.PROXY_PIPELINE);

        private final String label, shortLabel;
        private final HttpSendMode mode;
        Choice(String label, String shortLabel, HttpSendMode mode) { this.label = label; this.shortLabel = shortLabel; this.mode = mode; }
        @Override public String toString() { return shortLabel; }
    }
}
