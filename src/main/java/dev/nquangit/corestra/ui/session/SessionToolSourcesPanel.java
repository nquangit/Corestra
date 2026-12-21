package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.session.SessionToolSources;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.SwitchBox;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JPanel;
import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.util.List;

/** Scope tab "Requests from": which live-traffic sources (Burp tools, other extensions) a Session profile applies to. */
final class SessionToolSourcesPanel extends JPanel {
    static final String HINT = "\"Other\" = Target, Sequencer, Organizer, Burp AI, Recorded login replayer."
            + " Corestra's own requests (Flowise, Manual Testing, Access runs) are never filtered by this.";
    static final String EXTENSIONS_WARNING = "Requests from every other extension that match this scope get this session,"
            + " including tools such as Autorize that send another user's session on purpose."
            + " Burp does not say which extension sent a request: keep the conditions below narrow (for example the X-Corestra-User header).";
    static final String NOTHING_ERROR = "No source selected: this profile matches no request.";

    private final SegmentedControl<Boolean> sourceMode = new SegmentedControl<Boolean>()
            .addSegment(true, "All Burp tools", "Every Burp tool. Other extensions are a separate choice below.")
            .addSegment(false, "Only these", "Only the selected Burp tools");
    private final ChipField tools = ChipField.toggle(SessionToolSources.CHOICES.stream()
            .map(SessionToolSourcesPanel::label).toList());
    private final JCheckBox extensions = new SwitchBox("Also requests sent by other extensions");
    private final WrappedText hint = new WrappedText(HINT);
    private final Runnable onChange;
    private boolean loading;

    SessionToolSourcesPanel(Runnable onChange) {
        this.onChange = onChange;
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        javax.swing.JComponent title = dev.nquangit.corestra.ui.component.Section.header("Requests from", null);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        add(title);
        JPanel burp = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        burp.add(sourceMode);
        burp.add(tools);
        tools.setToolTipText(Tooltips.text("Other = Target, Sequencer, Organizer, Burp AI, Recorded login replayer and any other Burp tool"));
        extensions.setToolTipText(Tooltips.text("Requests that other Burp extensions send (Burp reports them as Extensions)."));
        JPanel ext = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        ext.add(extensions);
        for (JPanel row : List.of(burp, ext)) row.setAlignmentX(Component.LEFT_ALIGNMENT);
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        hint.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 4));
        add(burp);
        add(ext);
        add(hint);
        sourceMode.addChangeListener(value -> changed());
        extensions.addActionListener(event -> changed());
        tools.addChangeListener(values -> changed());
        setSources(SessionToolSources.DEFAULT);
    }

    void setSources(SessionToolSources sources) {
        loading = true;
        try {
            sourceMode.setSelected(sources.allBurpTools());
            List<String> selected = sources.allBurpTools() ? SessionToolSources.CHOICES : sources.burpTools();
            tools.setValues(selected.stream().map(SessionToolSourcesPanel::label).toList());
            extensions.setSelected(sources.extensions());
            refresh();
        } finally {
            loading = false;
        }
    }

    SessionToolSources sources() {
        boolean all = Boolean.TRUE.equals(sourceMode.getSelected());
        List<String> ticked = all ? List.of() : SessionToolSources.CHOICES.stream()
                .filter(tool -> tools.getValues().contains(label(tool))).toList();
        return new SessionToolSources(all, ticked, extensions.isSelected());
    }

    private void changed() {
        if (loading) return;
        if (Boolean.TRUE.equals(sourceMode.getSelected())) {
            tools.setValues(SessionToolSources.CHOICES.stream().map(SessionToolSourcesPanel::label).toList());
        }
        refresh();
        onChange.run();
    }

    private void refresh() {
        tools.setEnabled(!Boolean.TRUE.equals(sourceMode.getSelected()));
        SessionToolSources sources = sources();
        Color normal = UIManager.getColor("Label.foreground");
        if (sources.matchesNothing()) {
            hint.setText(NOTHING_ERROR);
            hint.setForeground(dev.nquangit.corestra.ui.component.UiPalette.Tone.BAD.foreground());
        } else if (sources.extensions()) {
            hint.setText(EXTENSIONS_WARNING);
            hint.setForeground(dev.nquangit.corestra.ui.component.UiPalette.Tone.WARN.foreground());
        } else {
            hint.setText(HINT);
            if (normal != null) hint.setForeground(normal);
        }
        revalidate();
    }

    private static String label(String tool) {
        return tool.charAt(0) + tool.substring(1).toLowerCase(java.util.Locale.ROOT);
    }
}
