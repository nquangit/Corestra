package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.session.SessionCriterionType;
import dev.nquangit.corestra.session.SessionScopeMode;
import dev.nquangit.corestra.session.SessionSelectionConfig;
import dev.nquangit.corestra.ui.component.StyledButton;

import javax.swing.*;
import java.awt.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Edits project-wide live-request session selection independently of individual profiles. */
final class SessionSelectionSettingsDialog extends JDialog {
    private final SessionScopeTableModel model = new SessionScopeTableModel();
    private final JTable table = EnumLabels.install(new JTable(model));
    private final SessionScopeEditorPanel scopeEditor = new SessionScopeEditorPanel(model, table, this::mutate);

    static void open(Component parent, ProjectSettingsRepository repository) {
        new SessionSelectionSettingsDialog(parent, repository).setVisible(true);
    }

    private SessionSelectionSettingsDialog(Component parent, ProjectSettingsRepository repository) {
        super(SwingUtilities.getWindowAncestor(parent), "Send with session — project settings", ModalityType.APPLICATION_MODAL);
        SessionSelectionConfig current = repository.load().sessionSelection();
        JCheckBox enabled = new JCheckBox("Enable session selection for matching live requests", current.enabled());
        JComboBox<SessionScopeMode> mode = EnumLabels.combo(SessionScopeMode.values());
        mode.setSelectedItem(current.scope().mode());
        JTextField stripHeader = new JTextField(current.stripHeader(), 22);
        JSpinner timeout = new JSpinner(new SpinnerNumberModel(current.timeoutSeconds(), 1, 3600, 1));
        Map<String, JCheckBox> tools = new LinkedHashMap<>();
        JPanel toolOptions = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        for (String name : SessionSelectionConfig.SUPPORTED_TOOLS) {
            JCheckBox box = new JCheckBox(name, current.toolTypes().contains(name));
            tools.put(name, box); toolOptions.add(box);
        }
        model.load(current.scope());
        table.getColumnModel().getColumn(0).setCellEditor(new DefaultCellEditor(EnumLabels.combo(SessionCriterionType.values())));
        JPanel content = new JPanel(new BorderLayout(8, 10));
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        enabled.setToolTipText(Tooltips.text("Matching live requests ask which enabled, unexpired session to use. Cancel, timeout"
                + " or no usable session stops the request. The selection scope overrides the chosen profile's scope;"
                + " its tool filters still apply."));
        JPanel header = new JPanel(new GridLayout(0, 1, 0, 4));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        top.add(enabled); top.add(new JLabel("Tools")); top.add(toolOptions);
        header.add(top);
        JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        options.add(new JLabel("Scope")); options.add(mode);
        options.add(new JLabel("Timeout (s):")); options.add(timeout);
        options.add(new JLabel("Strip header (blank = keep):")); options.add(stripHeader);
        header.add(options);
        content.add(header, BorderLayout.NORTH);
        JButton preset = StyledButton.neutral("X-User-Selection preset");
        preset.setToolTipText("Replace the scope with the X-User-Selection header preset and strip that header.");
        preset.addActionListener(event -> {
            stopEditing();
            model.load(SessionSelectionConfig.disabled().scope());
            mode.setSelectedItem(SessionScopeMode.CUSTOM);
            stripHeader.setText("X-User-Selection");
            scopeEditor.refresh();
        });
        options.add(preset);
        content.add(scopeEditor, BorderLayout.CENTER);
        Runnable updateMode = () -> {
            boolean custom = mode.getSelectedItem() == SessionScopeMode.CUSTOM;
            scopeEditor.setCustomEnabled(custom); table.setEnabled(custom);
        };
        mode.addActionListener(event -> updateMode.run());
        scopeEditor.refresh(); updateMode.run();
        JLabel error = new JLabel(" ");
        JButton save = StyledButton.success("Save");
        JButton cancel = StyledButton.neutral("Cancel");
        save.addActionListener(event -> {
            try {
                stopEditing(); timeout.commitEdit();
                List<String> selectedTools = tools.entrySet().stream().filter(entry -> entry.getValue().isSelected())
                        .map(Map.Entry::getKey).toList();
                SessionSelectionConfig config = new SessionSelectionConfig(enabled.isSelected(),
                        model.scope((SessionScopeMode) mode.getSelectedItem()), selectedTools,
                        (Integer) timeout.getValue(), stripHeader.getText(), repository.load().sessionSelection().pwnFoxColours());
                repository.save(repository.load().withSessionSelection(config));
                dispose();
            } catch (IllegalArgumentException | java.text.ParseException exception) {
                error.setText(exception.getMessage() == null ? "Check scope, tools and timeout." : exception.getMessage());
            }
        });
        cancel.addActionListener(event -> dispose());
        JPanel footer = new JPanel(new BorderLayout());
        footer.add(error, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT)); buttons.add(cancel); buttons.add(save);
        footer.add(buttons, BorderLayout.EAST); content.add(footer, BorderLayout.SOUTH);
        setContentPane(content); getRootPane().setDefaultButton(save);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        Rectangle screen = getGraphicsConfiguration() == null ? new Rectangle(0, 0, 1280, 720)
                : getGraphicsConfiguration().getBounds();
        setSize(Math.min(960, screen.width - 40), Math.min(600, screen.height - 60)); setLocationRelativeTo(parent);
    }

    private void mutate(Runnable change) {
        stopEditing(); change.run(); scopeEditor.refresh();
    }

    private void stopEditing() {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) {
            throw new IllegalArgumentException("Finish editing the scope condition first.");
        }
    }
}
