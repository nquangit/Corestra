package dev.nquangit.corestra.ui.onboarding;

import dev.nquangit.corestra.ui.component.BoldLabel;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.HierarchyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * The "Getting started" rail view: the {@link GettingStarted} recipes as checklists. Each step has a Done / To do pill
 * read from the project (on show and every 2 s while shown) and a Go button that jumps to where it is done.
 */
public final class GettingStartedPanel extends JPanel {
    private final List<Row> rows = new ArrayList<>();
    private final WrappedText summary = new WrappedText(" ", 560);
    private final Timer poll = new Timer(2_000, event -> {
        if (isShowing()) refresh();
    });

    private record Row(GettingStarted.Step step, StatusPill pill, JButton go) { }

    /**
     * @param progress the project's state
     * @param navigate opens a step's target
     * @param openWiki opens the online guides
     */
    public GettingStartedPanel(GettingStarted.Progress progress, Consumer<GettingStarted.Target> navigate, Runnable openWiki) {
        super(new BorderLayout());
        Objects.requireNonNull(navigate, "navigate");
        Objects.requireNonNull(openWiki, "openWiki");
        List<JComponent> parts = new ArrayList<>();
        parts.add(summary);
        for (GettingStarted.Recipe recipe : GettingStarted.recipes(progress)) {
            JPanel steps = new JPanel(new GridBagLayout());
            steps.setOpaque(false);
            for (GettingStarted.Step step : recipe.steps()) addRow(steps, step, navigate);
            parts.add(Section.of(recipe.title(), recipe.summary(), steps));
        }
        JButton wiki = StyledButton.neutral("Open the guides (wiki)");
        wiki.setToolTipText("Step-by-step guides in English and Vietnamese: " + HelpPages.WIKI);
        wiki.addActionListener(event -> openWiki.run());
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 8));
        footer.setOpaque(false);
        footer.add(wiki);
        parts.add(footer);
        JComponent body = Section.stack(parts.toArray(JComponent[]::new));
        body.setBorder(BorderFactory.createEmptyBorder(4, 14, 10, 14));
        JScrollPane scroll = new JScrollPane(body);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.CENTER);
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) refresh();
        });
        refresh();
    }

    private void addRow(JPanel steps, GettingStarted.Step step, Consumer<GettingStarted.Target> navigate) {
        StatusPill pill = new StatusPill("To do", UiPalette.Tone.MUTED);
        JButton go = StyledButton.neutral("Go");
        go.setToolTipText("Open where this is done");
        go.getAccessibleContext().setAccessibleName("Go: " + step.label());
        go.addActionListener(event -> navigate.accept(step.target()));
        JPanel text = new JPanel(new BorderLayout(0, 2));
        text.setOpaque(false);
        text.add(new BoldLabel(step.label()), BorderLayout.NORTH);
        text.add(new WrappedText(step.hint(), 380) {
            @Override public Color getForeground() { return UiPalette.muted(); }
        }, BorderLayout.CENTER);
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = rows.size();
        c.insets = new Insets(4, 0, 4, 10);
        c.anchor = GridBagConstraints.NORTHWEST;
        steps.add(pill, c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        steps.add(text, c);
        c.gridx = 2;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        c.insets = new Insets(4, 0, 4, 0);
        steps.add(go, c);
        rows.add(new Row(step, pill, go));
    }

    /** Re-reads every step from the project. Call on the EDT. */
    void refresh() {
        int done = 0;
        for (Row row : rows) {
            boolean ok = row.step().done().getAsBoolean();
            if (ok) done++;
            row.pill().setText(ok ? "Done" : "To do");
            row.pill().setTone(ok ? UiPalette.Tone.OK : UiPalette.Tone.MUTED);
        }
        summary.setText(done == rows.size() ? "All " + rows.size() + " steps done. The wiki has every option in detail."
                : done + " of " + rows.size() + " steps done. Each step ticks itself once the project shows it; Go opens"
                + " where it is done.");
    }

    /** Pill texts in step order (for tests). */
    List<String> states() {
        return rows.stream().map(row -> row.pill().getText()).toList();
    }

    /** Clicks the Go button of step {@code index} (for tests). */
    void go(int index) {
        rows.get(index).go().doClick();
    }

    String summaryText() {
        return summary.getText();
    }

    @Override
    public void addNotify() {
        super.addNotify();
        poll.start();
    }

    @Override
    public void removeNotify() {
        poll.stop();
        super.removeNotify();
    }
}
