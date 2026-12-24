package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.persistence.ProjectImportService;
import dev.nquangit.corestra.persistence.ProjectImportService.Mode;
import dev.nquangit.corestra.persistence.ProjectSection;
import dev.nquangit.corestra.persistence.ProjectSerializer;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Import preview: one row per section with Keep / Merge / Replace and what that choice does, recomputed on every change.
 * Sections the file lacks, or cannot read, are shown and kept.
 */
final class ImportPreviewPanel extends JPanel {
    private final ProjectSerializer.ParsedProject parsed;
    private final Function<Map<ProjectSection, Mode>, ProjectImportService.Plan> planner;
    private final Map<ProjectSection, JComboBox<Mode>> choices = new EnumMap<>(ProjectSection.class);
    private final Map<ProjectSection, WrappedText> outcomes = new EnumMap<>(ProjectSection.class);
    private final WrappedText problem = new WrappedText("", 620);
    private ProjectImportService.Plan plan;

    ImportPreviewPanel(String fileName, ProjectSerializer.ParsedProject parsed,
            Function<Map<ProjectSection, Mode>, ProjectImportService.Plan> planner, String olderUndo) {
        super(new BorderLayout(0, 10));
        this.parsed = parsed;
        this.planner = planner;
        String origin = parsed.document().metadata().name().isBlank() ? fileName
                : "\"" + parsed.document().metadata().name() + "\"" + (parsed.document().metadata().owner().isBlank() ? ""
                : " by " + parsed.document().metadata().owner());
        add(new WrappedText("Importing " + origin + "."
                + "\nMerge adds new items and updates items with the same id. Replace makes the file's items the only ones."
                + " A flow whose id exists here with other content is added as a copy.", 620), BorderLayout.NORTH);

        JPanel rows = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 0, 0, 8);
        c.anchor = GridBagConstraints.NORTHWEST;
        int row = 0;
        for (ProjectSection section : ProjectSection.values()) {
            JLabel name = new JLabel(section.label());
            name.setFont(name.getFont().deriveFont(Font.BOLD));
            JComboBox<Mode> mode = EnumLabels.combo(Mode.values());
            boolean usable = parsed.importable().contains(section);
            mode.setSelectedItem(usable ? Mode.MERGE : Mode.KEEP);
            mode.setEnabled(usable);
            mode.addActionListener(event -> recompute());
            choices.put(section, mode);
            WrappedText outcome = new WrappedText("", 420);
            outcomes.put(section, outcome);
            c.gridy = row++;
            c.gridx = 0; c.weightx = 0; c.fill = GridBagConstraints.NONE;
            rows.add(name, c);
            c.gridx = 1;
            rows.add(mode, c);
            c.gridx = 2; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
            rows.add(outcome, c);
        }
        rows.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
        add(rows, BorderLayout.CENTER);
        problem.setForeground(UiPalette.Tone.BAD.foreground());
        WrappedText footer = new WrappedText("Before writing, Corestra keeps a copy of the sections this import changes: "
                + "Project › Import / Export › Undo last import puts them back."
                + (olderUndo == null ? "" : " It replaces the copy from the import of " + olderUndo + ", which can no longer be undone.")
                + " Results and variables in Manual Testing are cleared only for the flows this import changes.", 620);
        footer.setForeground(UiPalette.muted());
        JPanel south = new JPanel(new BorderLayout(0, 4));
        south.add(problem, BorderLayout.NORTH);
        south.add(footer, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);
        recompute();
    }

    /** The plan for the choices shown, or null when it could not be computed (the reason is shown). */
    ProjectImportService.Plan plan() {
        return plan;
    }

    Map<ProjectSection, Mode> modes() {
        Map<ProjectSection, Mode> modes = new EnumMap<>(ProjectSection.class);
        choices.forEach((section, combo) -> modes.put(section, (Mode) combo.getSelectedItem()));
        return modes;
    }

    private void recompute() {
        try {
            plan = planner.apply(modes());
            problem.setText("");
        } catch (RuntimeException failed) {
            plan = null;
            problem.setText("This import cannot be applied: " + failed.getMessage());
        }
        for (ProjectSection section : ProjectSection.values()) {
            WrappedText outcome = outcomes.get(section);
            String error = parsed.errors().get(section);
            outcome.setForeground(error != null ? UiPalette.Tone.BAD.foreground() : UiPalette.text());
            outcome.setText(describe(section, error));
        }
        revalidate();
        repaint();
    }

    private String describe(ProjectSection section, String error) {
        if (error != null) return "Cannot be read, so it is kept as it is: " + error;
        if (!parsed.present().contains(section)) return "Not in this file.";
        Mode mode = (Mode) choices.get(section).getSelectedItem();
        if (mode == Mode.KEEP || plan == null) return mode == Mode.KEEP ? "Left as it is." : "";
        ProjectImportService.SectionResult result = plan.results().get(section);
        String what = section == ProjectSection.SETTINGS
                ? (mode == Mode.MERGE ? "Keeps send mode, proxy and switches; merges transform groups, flow groups and "
                + "retry profiles: " + result.summary() : "Uses the file's settings.")
                : result.summary();
        List<String> warnings = result.warnings();
        return warnings.isEmpty() ? what : what + "\n" + String.join("\n", warnings);
    }
}
