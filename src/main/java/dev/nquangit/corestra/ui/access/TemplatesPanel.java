package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.EmptyHint;

import dev.nquangit.corestra.access.importer.ImportError;
import dev.nquangit.corestra.access.importer.ImportFormat;
import dev.nquangit.corestra.access.importer.ImportOptions;
import dev.nquangit.corestra.access.importer.ImportResult;
import dev.nquangit.corestra.access.importer.ImportSource;
import dev.nquangit.corestra.access.importer.ImportWarning;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.matrix.MatrixGenerationResult;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.access.template.OperationType;
import dev.nquangit.corestra.access.template.TemplateRenderIssue;
import dev.nquangit.corestra.access.variable.RenderMode;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

final class TemplatesPanel extends JPanel implements AccessTabPanel {
    private static final int ID_COLUMN = 8;

    private final AccessUiController controller;
    private final DefaultTableModel tableModel;
    private final JTable table;
    private final JTextArea original = new JTextArea();
    private final JTextArea rendered = new JTextArea();
    private final DefaultTableModel issueModel;
    private final JComboBox<AccessUi.Option> auth = new JComboBox<>();
    private final JComboBox<AccessUi.Option> data = new JComboBox<>();
    private final JCheckBox compatibility = new JCheckBox("Compatibility");
    private final KeyValueTablePanel env = new KeyValueTablePanel(java.util.Map.of(), "env.");
    private final KeyValueTablePanel scenario = new KeyValueTablePanel(java.util.Map.of(), "scenario.");
    private final KeyValueTablePanel legacy = new KeyValueTablePanel(java.util.Map.of(), "legacy.");

    TemplatesPanel(AccessUiController controller) {
        super(new BorderLayout(8, 8));
        this.controller = controller;
        tableModel = new DefaultTableModel(
                new Object[]{"Name", "Method", "Host", "Path / Query", "Source Flow", "Source Step", "Operation", "Enabled", "Id"},
                0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }

            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 7 ? Boolean.class : Object.class;
            }
        };
        table = new JTable(tableModel);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ID_COLUMN));
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                showSelectedOriginal();
            }
        });
        RowActions.on(table)
                .add("Add manual template…", () -> showTemplateDialog(null))
                .edit("Edit…", () -> selectedTemplate().ifPresent(this::showTemplateDialog))
                .item("Duplicate", () -> selectedTemplate().ifPresent(template -> AccessTables.duplicate(
                        table, ID_COLUMN, "Template",
                        () -> controller.duplicateTemplate(template.id()).id(), this::refresh)))
                .item("Preview with selected auth/data", this::renderPreview)
                .item("Enable", () -> setSelectedEnabled(true))
                .item("Disable", () -> setSelectedEnabled(false))
                .item("Create owner-vs-others Matrix rows…", this::createOwnerVsOthersRows).group(dev.nquangit.corestra.ui.component.MenuGroup.SUGGEST)
                .remove("Delete", this::deleteSelectedTemplates)
                .clearAll("templates", this::deleteAllTemplates)
                .install();

        issueModel = new DefaultTableModel(new Object[]{"Location", "Placeholder", "Expression", "Type", "Message"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        original.setEditable(false);
        rendered.setEditable(false);
        original.setLineWrap(true);
        original.setWrapStyleWord(true);
        rendered.setLineWrap(true);
        rendered.setWrapStyleWord(true);

        add(toolbar(), BorderLayout.NORTH);
        add(content(), BorderLayout.CENTER);
        refresh();
    }

    private JPanel toolbar() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        javax.swing.JButton importTemplates = StyledButton.neutral("Import…");
        importTemplates.setToolTipText("Import templates from an API description; previewed before saving, no HTTP sent.");
        javax.swing.JButton insights = StyledButton.neutral("Insights…");
        insights.setToolTipText("Rank templates by access-control risk, infer operation types,"
                + " parameterize object ids and see which matrix strategies are ready");
        javax.swing.JButton preview = StyledButton.success("Preview");
        preview.setToolTipText("Render the selected template as the chosen actor and data profile. No HTTP is sent.");
        compatibility.setToolTipText("Render unresolved variables leniently instead of failing.");
        auth.setToolTipText("Actor used for the preview");
        data.setToolTipText("Data profile used for the preview");
        insights.addActionListener(event -> TemplateInsightsDialog.open(this, controller, this::refresh));
        importTemplates.addActionListener(event -> showImportTemplatesDialog());
        preview.addActionListener(event -> renderPreview());
        panel.add(importTemplates);
        panel.add(insights);
        panel.add(new JLabel("  Preview as"));
        panel.add(auth);
        panel.add(new JLabel("Data"));
        panel.add(data);
        panel.add(compatibility);
        panel.add(preview);
        return panel;
    }

    private JSplitPane content() {
        JTabbedPane previewInputs = new JTabbedPane();
        previewInputs.addTab("Env", env);
        previewInputs.addTab("Scenario", scenario);
        previewInputs.addTab("Legacy", legacy);
        previewInputs.setToolTipText("Extra variables for the preview");

        JSplitPane textSplit = new JSplitPane(
                JSplitPane.HORIZONTAL_SPLIT,
                labelled("Original", new JScrollPane(original)),
                labelled("Rendered Preview", new JScrollPane(rendered)));
        textSplit.setResizeWeight(0.5);

        JPanel issuePanel = new JPanel(new BorderLayout());
        issuePanel.setBorder(BorderFactory.createTitledBorder("Unresolved Variables"));
        issuePanel.add(new JScrollPane(new JTable(issueModel)), BorderLayout.CENTER);

        JSplitPane previewSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, textSplit, issuePanel);
        previewSplit.setResizeWeight(0.75);

        JSplitPane inputsSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, previewInputs, previewSplit);
        inputsSplit.setResizeWeight(0.22);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                EmptyHint.wrap(table, "No templates. Right-click to add one, or Import…"), inputsSplit);
        split.setResizeWeight(0.4);
        return split;
    }

    private void showTemplateDialog(AccessRequestTemplate existing) {
        ManualTemplatePanel form = new ManualTemplatePanel(existing);
        if (!FormDialogs.showForm(this, form, existing == null ? "Add Manual Template" : "Edit Template")) {
            return;
        }
        try {
            if (existing == null) {
                controller.saveManualTemplate(form.name(), form.request(), form.metadata());
            } else {
                controller.updateTemplate(existing.id(), form.name(), form.request(), form.metadata());
            }
            refresh();
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Invalid Template", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void showImportTemplatesDialog() {
        ImportTemplatesOptionsPanel optionsPanel = new ImportTemplatesOptionsPanel();
        if (!FormDialogs.showForm(this, optionsPanel, "Import Templates")) {
            return;
        }
        try {
            ImportResult result = controller.previewImportedTemplates(optionsPanel.toSource(), optionsPanel.toOptions());
            if (result.empty()) {
                MessageDialogs.showMessageDialog(
                        this,
                        new ImportDiagnosticsPanel(result),
                        "Import Templates",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            ImportTemplatesPreviewPanel previewPanel = new ImportTemplatesPreviewPanel(result);
            if (!FormDialogs.showForm(this, previewPanel, "Preview Imported Templates")) {
                return;
            }
            ImportResult saved = controller.saveImportedTemplates(previewPanel.selectedTemplates());
            refresh();
            MessageDialogs.showMessageDialog(
                    this,
                    "Saved " + saved.templates().size() + " imported template(s).",
                    "Templates Imported",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Import Templates", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void deleteSelectedTemplates() {
        List<AccessRequestTemplate> selected = selectedTemplates();
        if (selected.isEmpty()) {
            return;
        }
        String message = selected.size() == 1
                ? "Delete template \"" + selected.getFirst().name() + "\"?"
                : "Delete " + selected.size() + " templates?";
        int result = MessageDialogs.showConfirmDialog(
                this,
                message,
                "Delete Template",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            try {
                selected.forEach(template -> controller.deleteTemplate(template.id()));
            } catch (RuntimeException exception) {
                MessageDialogs.showMessageDialog(this, exception.getMessage(), "Delete Template", JOptionPane.ERROR_MESSAGE);
            }
            refresh();
        }
    }

    /** Clear all: deletes every template like Delete does, skipping refused ones. */
    void deleteAllTemplates() {
        BulkDelete.each(this, "Delete Template", controller.templates(), AccessRequestTemplate::name,
                template -> controller.deleteTemplate(template.id()));
        refresh();
    }

    private void renderPreview() {
        AccessRequestTemplate template = selectedTemplate().orElse(null);
        String authId = AccessUi.id(auth);
        if (template == null || authId.isBlank()) {
            MessageDialogs.showMessageDialog(this, "Select a template and an actor to preview as.",
                    "Preview", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        try {
            AccessPreview preview = controller.preview(
                    template.id(),
                    authId,
                    AccessUi.id(data),
                    env.values(),
                    scenario.values(),
                    legacy.values(),
                    compatibility.isSelected() ? RenderMode.COMPATIBILITY : RenderMode.STRICT);
            original.setText(preview.originalSummary());
            rendered.setText(preview.renderedSummary());
            issueModel.setRowCount(0);
            for (TemplateRenderIssue issue : preview.renderedRequest().issues()) {
                issueModel.addRow(new Object[]{
                        issue.location(),
                        issue.unresolvedVariable().placeholder(),
                        issue.unresolvedVariable().expression(),
                        issue.unresolvedVariable().errorType(),
                        issue.unresolvedVariable().message()});
            }
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Preview Failed", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void createOwnerVsOthersRows() {
        AccessRequestTemplate template = selectedTemplate().orElse(null);
        if (template == null) {
            return;
        }
        JComboBox<ExpectedResult> adminExpected = new JComboBox<>(ExpectedResult.values());
        adminExpected.setSelectedItem(ExpectedResult.REVIEW);
        JPanel form = AccessUi.grid(1, "Template", new JLabel(template.name()), "Admin expected", adminExpected);
        form.setToolTipText("Creates disabled rows; no HTTP request is sent.");
        if (!FormDialogs.showForm(this, form, "Create Owner-vs-Others Rows")) {
            return;
        }
        try {
            MatrixGenerationResult saved = controller.createOwnerVsOthersRowsForTemplate(
                    template.id(),
                    (ExpectedResult) adminExpected.getSelectedItem());
            MessageDialogs.showMessageDialog(
                    this,
                    "Saved " + saved.rows().size() + " disabled row(s). "
                            + saved.duplicateCount() + " duplicate(s) skipped.",
                    "Matrix Rows Created",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(),
                    "Create Matrix Rows", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void showSelectedOriginal() {
        selectedTemplate().ifPresentOrElse(template -> {
            original.setText(summary(template.baseRequest()));
            rendered.setText("");
            issueModel.setRowCount(0);
        }, () -> {
            original.setText("");
            rendered.setText("");
            issueModel.setRowCount(0);
        });
    }

    private List<String> selectedTemplateIds() {
        List<String> ids = new ArrayList<>();
        for (int row : table.getSelectedRows()) {
            ids.add((String) tableModel.getValueAt(table.convertRowIndexToModel(row), ID_COLUMN));
        }
        return ids;
    }

    private List<AccessRequestTemplate> selectedTemplates() {
        List<String> ids = selectedTemplateIds();
        return controller.templates().stream().filter(template -> ids.contains(template.id())).toList();
    }

    private void setSelectedEnabled(boolean enabled) {
        List<String> ids = selectedTemplateIds();
        if (ids.isEmpty()) {
            return;
        }
        try {
            controller.setTemplatesEnabled(ids, enabled);
            refresh();
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(),
                    enabled ? "Enable Templates" : "Disable Templates", JOptionPane.ERROR_MESSAGE);
        }
    }

    private java.util.Optional<AccessRequestTemplate> selectedTemplate() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return java.util.Optional.empty();
        }
        int modelRow = table.convertRowIndexToModel(row);
        String id = (String) tableModel.getValueAt(modelRow, ID_COLUMN);
        return controller.templates().stream().filter(template -> template.id().equals(id)).findFirst();
    }

    @Override
    public void refreshUi() {
        refresh();
    }

    private void refresh() {
        List<String> selected = selectedTemplateIds();
        tableModel.setRowCount(0);
        List<FlowDefinition> flows = AccessUi.safeFlows(controller);
        for (AccessRequestTemplate template : controller.templates()) {
            StoredRequestTemplate request = template.baseRequest();
            FlowDefinition flow = flows.stream().filter(item -> item.id().equals(template.sourceFlowId()))
                    .findFirst().orElse(null);
            tableModel.addRow(new Object[]{
                    template.name(),
                    request.method(),
                    request.host(),
                    request.pathAndQuery(),
                    template.sourceFlowId().isBlank() ? "" : flow == null ? AccessUi.MISSING : flow.name(),
                    template.sourceStepId().isBlank() ? "" : flow == null ? AccessUi.MISSING
                            : flow.steps().stream().filter(step -> step.id().equals(template.sourceStepId()))
                            .map(step -> step.name()).findFirst().orElse(AccessUi.MISSING),
                    template.operationMetadata().operationType(),
                    template.enabled(),
                    template.id()});
        }
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            if (selected.contains(tableModel.getValueAt(row, ID_COLUMN))) {
                table.addRowSelectionInterval(row, row);
            }
        }
        refillPreviewCombo(auth, AccessUi.authProfileOptions(controller), null);
        refillPreviewCombo(data, AccessUi.dataProfileOptions(controller), "");
        showSelectedOriginal();
    }

    /** Refills a preview chooser; a deleted selection falls back to the default instead of "(missing)". */
    private static void refillPreviewCombo(JComboBox<AccessUi.Option> combo, List<AccessUi.Option> options,
                                           String blankLabel) {
        String current = AccessUi.id(combo);
        boolean known = options.stream().anyMatch(option -> option.id().equals(current));
        AccessUi.fill(combo, options, blankLabel, known ? current : "");
    }

    private static JPanel labelled(String title, JScrollPane child) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createTitledBorder(title));
        panel.add(child, BorderLayout.CENTER);
        return panel;
    }

    private static String summary(StoredRequestTemplate request) {
        StringBuilder value = new StringBuilder();
        value.append(request.method()).append(' ')
                .append(request.scheme()).append("://")
                .append(request.host()).append(':')
                .append(request.port())
                .append(request.pathAndQuery()).append('\n');
        for (String header : request.headerLines()) {
            value.append(header).append('\n');
        }
        if (!request.body().isEmpty()) {
            value.append('\n').append(request.body());
        }
        return value.toString();
    }

    private static final class ImportTemplatesOptionsPanel extends JPanel {
        private final JComboBox<ImportFormat> format = new JComboBox<>(ImportFormat.values());
        private final JTextField filePath = new JTextField(28);
        private final JTextField defaultScheme = new JTextField("https", 6);
        private final JTextField defaultHost = new JTextField("example.test", 16);
        private final JTextField defaultPort = new JTextField("443", 5);
        private final JTextField basePathOverride = new JTextField(16);
        private final JCheckBox disabledByDefault = new JCheckBox("Disabled by default", true);
        private final JCheckBox pathParams = new JCheckBox("Path param placeholders", true);
        private final JCheckBox queryParams = new JCheckBox("Query param placeholders");
        private final JCheckBox bodyExamples = new JCheckBox("Body example placeholders", true);
        private final JCheckBox deprecated = new JCheckBox("Include deprecated operations");

        ImportTemplatesOptionsPanel() {
            super(new BorderLayout(8, 8));
            javax.swing.JButton browse = StyledButton.neutral("Choose…");
            browse.addActionListener(event -> chooseFile());
            JPanel file = new JPanel(new BorderLayout(6, 0));
            file.add(filePath, BorderLayout.CENTER);
            file.add(browse, BorderLayout.EAST);

            JPanel checks = new JPanel(new GridLayout(0, 2, 6, 2));
            checks.add(disabledByDefault);
            checks.add(deprecated);
            checks.add(pathParams);
            checks.add(queryParams);
            checks.add(bodyExamples);

            add(AccessUi.grid(2,
                    "Format", format, "Base path", basePathOverride,
                    null, file,
                    "Scheme", defaultScheme, "Port", defaultPort,
                    "Host", defaultHost), BorderLayout.NORTH);
            add(checks, BorderLayout.CENTER);
            setToolTipText("Imported templates are previewed before saving. No HTTP request will be sent.");
        }

        ImportSource toSource() {
            String pathText = filePath.getText();
            if (pathText == null || pathText.isBlank()) {
                throw new IllegalArgumentException("Import file is required");
            }
            try {
                Path path = Path.of(pathText.strip());
                return new ImportSource(
                        path.getFileName().toString(),
                        Files.readString(path, StandardCharsets.UTF_8),
                        (ImportFormat) format.getSelectedItem());
            } catch (java.io.IOException exception) {
                throw new IllegalArgumentException("Could not read import file: " + exception.getMessage(), exception);
            }
        }

        ImportOptions toOptions() {
            return new ImportOptions(
                    defaultScheme.getText(),
                    defaultHost.getText(),
                    Integer.parseInt(defaultPort.getText().strip()),
                    basePathOverride.getText(),
                    disabledByDefault.isSelected(),
                    deprecated.isSelected(),
                    pathParams.isSelected(),
                    queryParams.isSelected(),
                    bodyExamples.isSelected());
        }

        private void chooseFile() {
            JFileChooser chooser = new JFileChooser();
            int result = chooser.showOpenDialog(this);
            if (result == JFileChooser.APPROVE_OPTION) {
                filePath.setText(chooser.getSelectedFile().toPath().toString());
            }
        }
    }

    private static final class ImportTemplatesPreviewPanel extends JPanel {
        private final List<AccessRequestTemplate> templates;
        private final DefaultTableModel model;

        ImportTemplatesPreviewPanel(ImportResult result) {
            super(new BorderLayout(8, 8));
            this.templates = List.copyOf(result.templates());
            model = new DefaultTableModel(
                    new Object[]{
                            "Add",
                            "Name",
                            "Method",
                            "Host",
                            "Path",
                            "Operation",
                            "Placeholders",
                            "Diagnostics",
                            "Enabled"},
                    0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return column == 0 || column == 8;
                }

                @Override
                public Class<?> getColumnClass(int columnIndex) {
                    if (columnIndex == 0 || columnIndex == 8) {
                        return Boolean.class;
                    }
                    if (columnIndex == 6) {
                        return Integer.class;
                    }
                    return String.class;
                }
            };
            for (AccessRequestTemplate template : templates) {
                StoredRequestTemplate request = template.baseRequest();
                model.addRow(new Object[]{
                        Boolean.TRUE,
                        template.name(),
                        request.method(),
                        request.host(),
                        request.pathAndQuery(),
                        template.operationMetadata().operationType(),
                        template.placeholders().size(),
                        diagnosticsSummary(result),
                        template.enabled()});
            }
            JScrollPane scroll = new JScrollPane(new JTable(model));
            scroll.setPreferredSize(new java.awt.Dimension(760, 260));
            add(scroll, BorderLayout.CENTER);
            add(new ImportDiagnosticsPanel(result), BorderLayout.SOUTH);
        }

        List<AccessRequestTemplate> selectedTemplates() {
            ArrayList<AccessRequestTemplate> selected = new ArrayList<>();
            for (int rowIndex = 0; rowIndex < model.getRowCount(); rowIndex++) {
                if (!Boolean.TRUE.equals(model.getValueAt(rowIndex, 0))) {
                    continue;
                }
                AccessRequestTemplate original = templates.get(rowIndex);
                boolean enabled = Boolean.TRUE.equals(model.getValueAt(rowIndex, 8));
                selected.add(copyWithEnabled(original, enabled));
            }
            return List.copyOf(selected);
        }

        private AccessRequestTemplate copyWithEnabled(AccessRequestTemplate original, boolean enabled) {
            return new AccessRequestTemplate(
                    original.id(),
                    original.name(),
                    original.baseRequest(),
                    original.placeholders(),
                    original.operationMetadata(),
                    original.sourceFlowId(),
                    original.sourceStepId(),
                    original.sourceRequestHash(),
                    enabled);
        }

        private String diagnosticsSummary(ImportResult result) {
            int total = result.warnings().size() + result.errors().size();
            if (total == 0) {
                return "";
            }
            return total + " diagnostic(s)";
        }
    }

    private static final class ImportDiagnosticsPanel extends JPanel {
        ImportDiagnosticsPanel(ImportResult result) {
            super(new BorderLayout(4, 4));
            JTextArea diagnostics = new JTextArea(text(result), 5, 64);
            diagnostics.setEditable(false);
            diagnostics.setLineWrap(true);
            diagnostics.setWrapStyleWord(true);
            add(new JScrollPane(diagnostics), BorderLayout.CENTER);
        }

        private static String text(ImportResult result) {
            StringBuilder text = new StringBuilder();
            text.append("Templates: ").append(result.templates().size()).append('\n');
            if (result.skippedCount() > 0) {
                text.append("Skipped: ").append(result.skippedCount()).append('\n');
            }
            for (ImportWarning warning : result.warnings()) {
                text.append("Warning");
                if (!warning.location().isBlank()) {
                    text.append(" [").append(warning.location()).append(']');
                }
                text.append(": ").append(warning.message()).append('\n');
            }
            for (ImportError error : result.errors()) {
                text.append("Error");
                if (!error.location().isBlank()) {
                    text.append(" [").append(error.location()).append(']');
                }
                text.append(": ").append(error.message()).append('\n');
            }
            return text.toString();
        }
    }

    private static final class ManualTemplatePanel extends JPanel {
        private final JTextField name = new JTextField("Manual Template", 20);
        private final JTextField method = new JTextField("GET", 6);
        private final JTextField scheme = new JTextField("https", 6);
        private final JTextField host = new JTextField("example.test", 16);
        private final JTextField port = new JTextField("443", 5);
        private final JTextField path = new JTextField("/", 30);
        private final JTextArea headers = new JTextArea(8, 32);
        private final JTextArea body = new JTextArea(8, 32);
        private final JComboBox<OperationType> operation = new JComboBox<>(OperationType.values());
        private final JCheckBox stateChanging = new JCheckBox("State changing");
        private final JCheckBox consumable = new JCheckBox("Consumable");
        private final JTextField description = new JTextField(20);

        ManualTemplatePanel(AccessRequestTemplate existing) {
            super(new BorderLayout(8, 8));
            if (existing != null) {
                StoredRequestTemplate request = existing.baseRequest();
                name.setText(existing.name());
                method.setText(request.method());
                scheme.setText(request.scheme());
                host.setText(request.host());
                port.setText(String.valueOf(request.port()));
                path.setText(request.pathAndQuery());
                headers.setText(String.join("\n", request.headerLines()));
                body.setText(request.body());
                operation.setSelectedItem(existing.operationMetadata().operationType());
                stateChanging.setSelected(existing.operationMetadata().stateChanging());
                consumable.setSelected(existing.operationMetadata().consumable());
                description.setText(existing.operationMetadata().description());
            }
            JPanel flags = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            flags.add(operation);
            flags.add(stateChanging);
            flags.add(consumable);
            JPanel target = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            target.add(method);
            target.add(new JLabel("Scheme"));
            target.add(scheme);
            target.add(new JLabel("Host"));
            target.add(host);
            target.add(new JLabel("Port"));
            target.add(port);

            JPanel text = new JPanel(new GridLayout(1, 2, 6, 6));
            text.add(labelledArea("Headers, one per line", headers));
            text.add(labelledArea("Body", body));

            add(AccessUi.grid(2,
                    "Name", name, "Description", description,
                    "Method", target, "Operation", flags,
                    "Path / Query", path), BorderLayout.NORTH);
            add(text, BorderLayout.CENTER);
        }

        String name() {
            return name.getText();
        }

        StoredRequestTemplate request() {
            List<String> lines = Arrays.stream(headers.getText().split("\\R"))
                    .map(String::strip)
                    .filter(line -> !line.isBlank())
                    .collect(Collectors.toList());
            return new StoredRequestTemplate(
                    method.getText(),
                    scheme.getText(),
                    host.getText(),
                    Integer.parseInt(port.getText().strip()),
                    path.getText(),
                    lines,
                    body.getText());
        }

        OperationMetadata metadata() {
            return new OperationMetadata(
                    (OperationType) operation.getSelectedItem(),
                    stateChanging.isSelected(),
                    consumable.isSelected(),
                    description.getText());
        }

        private static JPanel labelledArea(String title, JTextArea area) {
            JPanel panel = new JPanel(new BorderLayout());
            panel.setBorder(BorderFactory.createTitledBorder(title));
            panel.add(new JScrollPane(area), BorderLayout.CENTER);
            return panel;
        }
    }
}
