package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.Objects;

/**
 * The Flowise step Trigger view (a rail drawer): "Auto trigger [On/Off]" and a one-line summary, WARN pills for
 * problems, then the {@link TriggerPanel} form itself (two columns when the drawer is wide). No summary card, no Edit…
 * step: every control saves as it changes.
 */
final class TriggerTab extends JPanel {
    private final FlowWorkspaceController controller;
    private final AccessUiController access;
    private final StatusPill state = new StatusPill("Off", UiPalette.Tone.MUTED);
    final JLabel summary = new JLabel(" ");
    final JPanel problems = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
    final TriggerPanel form;

    TriggerTab(FlowWorkspaceController controller, AccessUiController access) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        this.access = access;
        setName("flowTriggerTab");

        JPanel title = new JPanel(new BorderLayout(6, 0));
        title.setOpaque(false);
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        left.setOpaque(false);
        left.add(new JLabel("Auto trigger") {
            @Override public java.awt.Font getFont() { // bold even after Burp resets fonts on a theme change
                java.awt.Font font = super.getFont();
                return font == null || font.isBold() ? font : font.deriveFont(java.awt.Font.BOLD);
            }
        });
        state.setName("triggerState");
        left.add(state);
        title.add(left, BorderLayout.WEST);
        summary.setName("triggerTabSummary");
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(summary, () -> UiPalette.muted());
        title.add(summary, BorderLayout.CENTER);
        problems.setOpaque(false);
        problems.setName("triggerProblems");

        JPanel header = new JPanel(new BorderLayout(0, 2));
        header.add(title, BorderLayout.NORTH);
        header.add(problems, BorderLayout.SOUTH);
        Runnable headerBorder = () -> header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UiPalette.hairline()), BorderFactory.createEmptyBorder(4, 8, 4, 8)));
        headerBorder.run();
        dev.nquangit.corestra.ui.component.ThemeChanges.onChange(header, headerBorder);
        add(header, BorderLayout.NORTH);

        form = new TriggerPanel(controller, access);
        form.hideSummary(); // the header says it
        add(form, BorderLayout.CENTER);

        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    private void refresh() {
        FlowDefinition flow = controller.activeFlow();
        FlowStep selected = controller.selectedStep();
        FlowStep step = flow == null || selected == null ? null
                : flow.steps().stream().filter(s -> s.id().equals(selected.id())).findFirst().orElse(null);
        boolean on = step != null && step.triggerRule().enabled();
        state.setText(on ? "On" : "Off");
        state.setTone(on ? UiPalette.Tone.OK : UiPalette.Tone.MUTED);
        String text = step == null ? (flow == null ? "No flow selected." : "Select a step to see its trigger.")
                : TriggerPanel.summary(flow, step, actorName(step));
        summary.setText(text);
        summary.setToolTipText(Tooltips.text(text));
        problems.removeAll();
        if (step != null) for (String problem : TriggerPanel.problems(flow, step)) problems.add(new StatusPill(problem, UiPalette.Tone.WARN));
        problems.setVisible(problems.getComponentCount() > 0);
        problems.revalidate();
        problems.repaint();
    }

    private String actorName(FlowStep step) {
        String id = step.triggerRule().inputBindings().authProfileId();
        if (access == null || id == null || id.isBlank()) return "";
        return access.authProfile(id).map(profile -> profile.name()).orElse("(missing Auth Profile)");
    }

    /** Rail badge: 1 while {@code step}'s auto trigger is enabled, else 0. */
    static int count(FlowStep step) {
        return step != null && step.triggerRule().enabled() ? 1 : 0;
    }
}
