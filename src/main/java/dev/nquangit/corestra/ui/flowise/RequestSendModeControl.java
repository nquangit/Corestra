package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.ButtonGroup;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JPanel;
import javax.swing.JRadioButtonMenuItem;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.Objects;

/** Compact per-request routing selector (Default / Standard / Proxy); does not add a flow-wide setting. */
public final class RequestSendModeControl extends JPanel {
    private static final String TOOLTIP = "Overrides Project settings for this request only. Proxy Pipeline uses the Project proxy host/port.";
    private final FlowWorkspaceController controller;
    private final SegmentedControl<Choice> choices = new SegmentedControl<>();
    private boolean refreshing;

    /** Creates a reusable per-request transport selector. */
    public RequestSendModeControl(FlowWorkspaceController controller) {
        super(new BorderLayout(6, 0));
        this.controller = Objects.requireNonNull(controller, "controller");
        setOpaque(false);
        for (Choice choice : Choice.values()) choices.addSegment(choice, choice.shortLabel, choice.label + ". " + TOOLTIP);
        choices.setName("requestSendMode");
        JLabel label = new JLabel("Send via");
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(label, () -> UiPalette.muted());
        label.setToolTipText(Tooltips.text(TOOLTIP));
        add(label, BorderLayout.WEST);
        add(choices, BorderLayout.CENTER);
        choices.addChangeListener(choice -> {
            if (!refreshing && choices.isEnabled()) controller.setSelectedStepSendModeOverride(choice.mode);
        });
        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    /** The segmented selector, for tests. */
    SegmentedControl<Choice> selector() { return choices; }

    /** Keeps the header control sized to its current font and theme. */
    @Override public Dimension getMaximumSize() { return getPreferredSize(); }

    /** Builds a "Send via" submenu for one step's right-click menu; choosing an item selects that step and saves it. */
    public static JMenu menu(FlowWorkspaceController controller, FlowStep step) {
        JMenu menu = new JMenu("Send via");
        menu.setToolTipText(Tooltips.text(TOOLTIP));
        ButtonGroup group = new ButtonGroup();
        for (Choice choice : Choice.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(choice.label, choice.mode == step.sendModeOverride());
            item.addActionListener(e -> {
                if (controller.setSelectedStep(step)) controller.setSelectedStepSendModeOverride(choice.mode); // refused: never on another step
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

    /** One word for a send mode: "Default", "Standard" or "Proxy". */
    static String shortLabel(HttpSendMode mode) {
        for (Choice choice : Choice.values()) if (choice.mode == mode) return choice.shortLabel;
        return Choice.PROJECT.shortLabel;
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
                if (choice.mode == mode) choices.setSelected(choice);
            }
        } finally {
            refreshing = false;
        }
    }

    enum Choice {
        PROJECT("default (= Use Project settings)", "Default", null),
        STANDARD("Standard", "Standard", HttpSendMode.STANDARD),
        PROXY("Proxy Pipeline", "Proxy", HttpSendMode.PROXY_PIPELINE);

        private final String label, shortLabel;
        private final HttpSendMode mode;
        Choice(String label, String shortLabel, HttpSendMode mode) { this.label = label; this.shortLabel = shortLabel; this.mode = mode; }
        @Override public String toString() { return shortLabel; }
    }
}
