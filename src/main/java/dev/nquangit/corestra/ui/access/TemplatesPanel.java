package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UndoSlot;
import burp.api.montoya.MontoyaApi;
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
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.CollapsibleTabs;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnabledToggle;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Request templates: table on top, collapsible detail tabs below (original, rendered preview, unresolved, inputs). */
final class TemplatesPanel extends JPanel implements AccessTabPanel {
    private static final int ID_COLUMN = 7;
    private static final int UNRESOLVED_TAB = 2;

    private final AccessUiController controller;
    private final MontoyaApi api;
    private final DefaultTableModel tableModel;
    private final UndoSlot removed = new UndoSlot();
    private final JTable table;
    private List<Object> shown = List.of(); // the template the detail tabs describe and the profiles it is rendered with
    private final JTextArea original = textArea();
    private final JTextArea rendered = textArea();
    private final DefaultTableModel issueModel;
    private final JTabbedPane details = new JTabbedPane();
    private final JComboBox<AccessUi.Option> auth = new JComboBox<>();
    private final JComboBox<AccessUi.Option> data = new JComboBox<>();
    private final JCheckBox compatibility = new dev.nquangit.corestra.ui.component.SwitchBox("Compatibility");
    private final KeyValueTablePanel env = new KeyValueTablePanel(java.util.Map.of(), "env.");
    private final KeyValueTablePanel scenario = new KeyValueTablePanel(java.util.Map.of(), "scenario.");
    private final KeyValueTablePanel legacy = new KeyValueTablePanel(java.util.Map.of(), "legacy.");

    TemplatesPanel(AccessUiController controller) {
        this(controller, null);
    }

    TemplatesPanel(AccessUiController controller, MontoyaApi api) {
        super(new BorderLayout(8, 4));
        this.controller = controller;
        this.api = api;
        setBorder(BorderFactory.createEmptyBorder(6, 8, 8, 8));
        tableModel = new DefaultTableModel(
                new Object[]{"Name", "Method", "Host", "Path / Query", "Source", "Operation", "Enabled", "Id"},
                0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }

            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 6 ? Boolean.class : Object.class;
            }
        };
        table = AccessTables.table(tableModel, null);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ID_COLUMN));
        AccessTables.widths(table, 190, 60, 130, 270, 110, 100, 90);
        table.getColumnModel().getColumn(1).setMaxWidth(80);
        for (int column : new int[]{0, 2, 4}) table.getColumnModel().getColumn(column).setCellRenderer(AccessTables.cutText(false));
        table.getColumnModel().getColumn(3).setCellRenderer(AccessTables.cutText(true));
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                showSelectedOriginal();
            }
        });
        RowActions actions = RowActions.on(table)
                .add("Add manual template…", () -> showTemplateDialog(null))
                .edit("Edit…", () -> selectedTemplate().ifPresent(this::showTemplateDialog))
                .item("Duplicate", () -> selectedTemplate().ifPresent(template -> AccessTables.duplicate(
                        table, ID_COLUMN, "Template",
                        () -> controller.duplicateTemplate(template.id()).id(), this::refresh)))
                .item("Split GraphQL batch into one template per operation", this::splitGraphQlBatch)
                .group(dev.nquangit.corestra.ui.component.MenuGroup.CREATE)
                .item("GraphQL alias variants…", this::showAliasVariants)
                .group(dev.nquangit.corestra.ui.component.MenuGroup.CREATE)
                .item("Preview with selected auth/data", this::renderPreview)
                .item("Enable", () -> setSelectedEnabled(true))
                .item("Disable", () -> setSelectedEnabled(false))
                .item("Create owner-vs-others Matrix rows…", this::createOwnerVsOthersRows).group(dev.nquangit.corestra.ui.component.MenuGroup.SUGGEST)
                .remove("Delete", this::deleteSelectedTemplates)
                .undo(removed)
                .clearAll("templates", this::deleteAllTemplates)
                .install();

        issueModel = new DefaultTableModel(new Object[]{"Location", "Placeholder", "Expression", "Type", "Message"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };

        JButton importTemplates = StyledButton.neutral("Import…");
        importTemplates.setToolTipText("Import templates from an API description; previewed before saving, no HTTP sent.");
        importTemplates.addActionListener(event -> showImportTemplatesDialog());
        JButton insights = StyledButton.neutral("Insights…");
        insights.setToolTipText(Tooltips.text("Rank templates by access-control risk, infer operation types,"
                + " parameterize object ids and see which matrix strategies are ready"));
        insights.addActionListener(event -> TemplateInsightsDialog.open(this, controller, this::refresh));
        EnabledToggle.install(table, 6, "template", () -> true, "",
                modelRow -> controller.templates().stream()
                        .filter(template -> template.id().equals(tableModel.getValueAt(modelRow, ID_COLUMN))).findFirst()
                        .map(template -> EnabledToggle.row(template.name(), template.enabled(),
                                () -> DisableConsequences.template(template.id(), controller.testCases()),
                                enabled -> controller.setTemplatesEnabled(List.of(template.id()), enabled))),
                this::refresh);
        add(actions.headerBar("Request templates").addTrailing(insights).addTrailing(importTemplates)
                .addTrailing(AccessTables.filter(table, this, "Filter templates")), BorderLayout.NORTH);
        CollapsibleTabs content = new CollapsibleTabs(AccessTables.filteredRows(table, EmptyHint.wrap(table, "No templates. A template is a request"
                        + " with {{data.*}} / {{auth.*}} placeholders.",
                EmptyHint.action("+ Add manual template", () -> showTemplateDialog(null)),
                EmptyHint.action("Import…", this::showImportTemplatesDialog))), detailTabs());
        content.setResizeWeight(0.45);
        content.bindToggleKey(this);
        add(content, BorderLayout.CENTER);
        refresh();
    }

    private JTabbedPane detailTabs() {
        JButton preview = StyledButton.neutral("Preview");
        preview.setToolTipText("Render the selected template as the chosen actor and data profile. No HTTP is sent.");
        preview.addActionListener(event -> renderPreview());
        compatibility.setToolTipText("Render unresolved variables leniently instead of failing.");
        auth.setToolTipText("Actor used for the preview");
        data.setToolTipText("Data profile used for the preview");
        JPanel previewBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        previewBar.add(new JLabel("Preview as"));
        previewBar.add(auth);
        previewBar.add(new JLabel("Data"));
        previewBar.add(data);
        previewBar.add(compatibility);
        previewBar.add(preview);
        JPanel renderedPage = new JPanel(new BorderLayout());
        renderedPage.add(previewBar, BorderLayout.NORTH);
        renderedPage.add(new JScrollPane(rendered), BorderLayout.CENTER);

        JTabbedPane inputs = new JTabbedPane(JTabbedPane.LEFT);
        inputs.addTab("Env", env);
        inputs.addTab("Scenario", scenario);
        inputs.addTab("Legacy", legacy);
        JPanel inputsPage = new JPanel(new BorderLayout(0, 4));
        inputsPage.add(new WrappedText("Extra variables used only by Preview ({{env.*}}, {{scenario.*}}, legacy).", 520),
                BorderLayout.NORTH);
        inputsPage.add(inputs, BorderLayout.CENTER);

        details.addTab("Original", new JScrollPane(original));
        details.addTab("Rendered preview", renderedPage);
        details.addTab("Unresolved variables", EmptyHint.wrap(AccessTables.table(issueModel, null), "Nothing unresolved in the last preview."));
        details.addTab("Preview inputs", inputsPage);
        return details;
    }

    private static JTextArea textArea() {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));
        return area;
    }

    private void showTemplateDialog(AccessRequestTemplate existing) {
        ManualTemplatePanel form = new ManualTemplatePanel(existing, api);
        AccessDrawers.editor(this, existing == null ? "Add Manual Template" : "Edit " + existing.name(), form, List.of(), () -> existing == null
                ? java.util.Optional.empty() : stored(existing.id()), () -> {
            if (existing == null || stored(existing.id()).isEmpty()) {
                controller.saveManualTemplate(form.name(), form.request(), form.metadata());
            } else {
                controller.updateTemplate(existing.id(), form.name(), form.request(), form.metadata());
            }
        }, this::refresh);
    }

    private java.util.Optional<AccessRequestTemplate> stored(String id) {
        return controller.templates().stream().filter(template -> template.id().equals(id)).findFirst();
    }

    /** Import as one drawer: Options → Preview → saved. Nothing is stored before "Save selected". */
    private void showImportTemplatesDialog() {
        ImportTemplatesOptionsPanel optionsPanel = new ImportTemplatesOptionsPanel();
        CardLayout cards = new CardLayout();
        JPanel body = new JPanel(cards);
        WrappedText info = new WrappedText(" ", 520);
        JPanel optionsPage = new JPanel(new BorderLayout(0, 8));
        optionsPage.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        optionsPage.add(optionsPanel, BorderLayout.NORTH);
        optionsPage.add(info, BorderLayout.CENTER);
        body.add(optionsPage, "options");
        JLabel step = new JLabel("Step 1 of 2 · Source");
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(step, () -> UiPalette.muted());
        JLabel error = AccessDrawers.errorLabel();
        JButton back = StyledButton.neutral("‹ Back");
        JButton next = StyledButton.primary("Preview ›");
        back.setVisible(false);
        ImportTemplatesPreviewPanel[] preview = new ImportTemplatesPreviewPanel[1];
        Drawer.Handle[] handle = new Drawer.Handle[1];
        back.addActionListener(event -> {
            cards.show(body, "options");
            step.setText("Step 1 of 2 · Source");
            next.setText("Preview ›");
            back.setVisible(false);
            preview[0] = null;
        });
        next.addActionListener(event -> {
            error.setText("");
            try {
                if (preview[0] == null) {
                    ImportResult result = controller.previewImportedTemplates(optionsPanel.toSource(), optionsPanel.toOptions());
                    if (result.empty()) {
                        info.setText(ImportDiagnosticsPanel.text(result));
                        info.revalidate();
                        return;
                    }
                    preview[0] = new ImportTemplatesPreviewPanel(result);
                    preview[0].setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
                    body.add(preview[0], "preview");
                    cards.show(body, "preview");
                    step.setText("Step 2 of 2 · Preview " + result.templates().size() + " template(s)");
                    next.setText("Save selected");
                    back.setVisible(true);
                } else {
                    ImportResult saved = controller.saveImportedTemplates(preview[0].selectedTemplates());
                    refresh();
                    if (handle[0] != null) handle[0].dispose();
                    Toast.success(this, "Saved " + saved.templates().size() + " imported template(s)");
                }
            } catch (RuntimeException exception) {
                error.setText(AccessDrawers.rootMessage(exception));
            }
        });
        boolean[] changed = {false};
        AccessDrawers.watchChanges(optionsPanel, () -> changed[0] = true);
        handle[0] = Drawer.open(this, new Drawer.Spec("Import Templates")
                .header(step)
                .body(body)
                .draft("access.import", () -> changed[0] || preview[0] != null, "Discard this import? No template was saved.")
                .footerText("Previewed before saving; no HTTP is sent")
                .footerButtons(error, back, next));
    }

    private void deleteSelectedTemplates() {
        Deletions.delete(table, ID_COLUMN, removed, controller, selectedTemplates(), this::refresh);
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
        details.setSelectedIndex(1);
        if (template == null || authId.isBlank()) {
            rendered.setText(template == null ? "Select a template to preview." : "Choose an actor to preview as.");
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
            rendered.setCaretPosition(0);
            issueModel.setRowCount(0);
            for (TemplateRenderIssue issue : preview.renderedRequest().issues()) {
                issueModel.addRow(new Object[]{
                        issue.location(),
                        issue.unresolvedVariable().placeholder(),
                        issue.unresolvedVariable().expression(),
                        issue.unresolvedVariable().errorType(),
                        issue.unresolvedVariable().message()});
            }
            showIssueCount();
        } catch (RuntimeException exception) {
            rendered.setText("Preview failed: " + exception.getMessage());
        }
    }

    private void showIssueCount() {
        int count = issueModel.getRowCount();
        details.setTitleAt(UNRESOLVED_TAB, count == 0 ? "Unresolved variables" : "Unresolved variables (" + count + ")");
    }


    private void splitGraphQlBatch() {
        AccessRequestTemplate template = selectedTemplate().orElse(null);
        if (template == null) return;
        if (dev.nquangit.corestra.access.template.GraphQlTemplates.split(template.baseRequest()).isEmpty()) {
            Toast.warn(this, "'" + template.name() + "' is not a GraphQL batch (a JSON array of 2+ operations)");
            return;
        }
        int added = controller.splitGraphQlBatch(template.id()).size();
        refresh();
        Toast.success(this, "Added " + added + " templates, one per operation (the batch is kept)");
    }

    /** Same root field under N aliases with other argument values: one request asking for many objects. */
    private void showAliasVariants() {
        AccessRequestTemplate template = selectedTemplate().orElse(null);
        if (template == null) return;
        StoredRequestTemplate request = template.baseRequest();
        List<String> fields = dev.nquangit.corestra.access.template.GraphQlTemplates.fieldNames(request);
        if (fields.isEmpty()) {
            Toast.warn(this, "'" + template.name() + "' is not a single GraphQL operation (split a batch first)");
            return;
        }
        JComboBox<String> field = new JComboBox<>(fields.toArray(String[]::new));
        JComboBox<String> argument = new JComboBox<>();
        Runnable fillArguments = () -> {
            argument.removeAllItems();
            dev.nquangit.corestra.access.template.GraphQlTemplates.arguments(request, field.getSelectedIndex()).forEach(argument::addItem);
        };
        field.addActionListener(event -> fillArguments.run());
        fillArguments.run();
        JComboBox<String> dataKey = new JComboBox<>();
        dataKey.addItem("(type values below)");
        controller.dataProfiles().stream().flatMap(profile -> profile.values().keySet().stream()).distinct().sorted()
                .forEach(dataKey::addItem);
        JTextArea values = new JTextArea(6, 30);
        dataKey.addActionListener(event -> {
            if (dataKey.getSelectedIndex() <= 0) return;
            String key = (String) dataKey.getSelectedItem();
            values.setText(String.join("\n", controller.dataProfiles().stream()
                    .map(profile -> profile.values().get(key)).filter(v -> v != null && !v.isBlank()).distinct().toList()));
        });
        JPanel form = AccessUi.grid(1, "Root field", field, "Argument", argument, "Values from Data Profiles", dataKey);
        JPanel page = new JPanel(new BorderLayout(0, 6));
        page.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        page.add(Section.of("Alias variants", "Adds one template: the field stays first, then one aliased copy (v1, v2, …)"
                + " per value (one per line below) with the argument set to it. Use ids of other users (IDOR) or many"
                + " guesses in one request (rate-limit bypass). No HTTP request is sent.", form), BorderLayout.NORTH);
        page.add(new JScrollPane(values), BorderLayout.CENTER);
        AccessDrawers.action(this, "GraphQL Alias Variants", page, List.of(), "Add template", () -> {
            List<String> list = values.getText().lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
            AccessRequestTemplate added = controller.addGraphQlAliasVariants(template.id(), field.getSelectedIndex(),
                    argument.getSelectedItem() == null ? "" : (String) argument.getSelectedItem(), list);
            return "Added \"" + added.name() + "\"";
        }, this::refresh);
    }
    private void createOwnerVsOthersRows() {
        AccessRequestTemplate template = selectedTemplate().orElse(null);
        if (template == null) {
            return;
        }
        JComboBox<ExpectedResult> adminExpected = EnumLabels.combo(ExpectedResult.values());
        adminExpected.setSelectedItem(ExpectedResult.REVIEW);
        JPanel form = AccessUi.grid(1, "Template", new JLabel(template.name()), "Admin expected", adminExpected);
        JPanel page = new JPanel(new BorderLayout());
        page.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        page.add(Section.of("Owner vs others", "One disabled row per other actor (expected DENY) plus the owner"
                + " (ALLOW). No HTTP request is sent.", form), BorderLayout.NORTH);
        AccessDrawers.action(this, "Create Owner-vs-Others Rows", page, List.of(), "Create rows", () -> {
            MatrixGenerationResult saved = controller.createOwnerVsOthersRowsForTemplate(
                    template.id(),
                    (ExpectedResult) adminExpected.getSelectedItem());
            return "Saved " + saved.rows().size() + " disabled row(s), "
                    + saved.duplicateCount() + " duplicate(s) skipped";
        }, null);
    }

    private void showSelectedOriginal() {
        AccessRequestTemplate selected = selectedTemplate().orElse(null);
        List<Object> now = java.util.Arrays.asList(selected, controller.authProfiles(), controller.dataProfiles());
        if (now.equals(shown)) return; // a refresh keeps the preview while nothing it was rendered from changed
        shown = now;
        original.setText(selected == null ? "" : summary(selected.baseRequest()));
        original.setCaretPosition(0);
        rendered.setText("");
        issueModel.setRowCount(0);
        showIssueCount();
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
        List<Object[]> rows = new ArrayList<>();
        List<FlowDefinition> flows = AccessUi.safeFlows(controller);
        for (AccessRequestTemplate template : controller.templates()) {
            StoredRequestTemplate request = template.baseRequest();
            FlowDefinition flow = flows.stream().filter(item -> item.id().equals(template.sourceFlowId()))
                    .findFirst().orElse(null);
            rows.add(new Object[]{
                    template.name(),
                    request.method(),
                    request.host(),
                    request.pathAndQuery(),
                    template.sourceFlowId().isBlank() ? "" : flow == null ? AccessUi.MISSING : flow.name()
                            + (template.sourceStepId().isBlank() ? "" : " › " + flow.steps().stream()
                            .filter(step -> step.id().equals(template.sourceStepId()))
                            .map(step -> step.name()).findFirst().orElse(AccessUi.MISSING)),
                    template.operationMetadata().operationType(),
                    template.enabled(),
                    template.id()});
        }
        AccessTables.sync(tableModel, ID_COLUMN, rows);
        refillPreviewCombo(auth, AccessUi.authProfileOptions(controller), null);
        refillPreviewCombo(data, AccessUi.dataProfileOptions(controller), "None");
        showSelectedOriginal();
    }

    /** Refills a preview chooser; a deleted selection falls back to the default instead of "(missing)". */
    private static void refillPreviewCombo(JComboBox<AccessUi.Option> combo, List<AccessUi.Option> options,
                                           String blankLabel) {
        String current = AccessUi.id(combo);
        boolean known = options.stream().anyMatch(option -> option.id().equals(current));
        AccessUi.fill(combo, options, blankLabel, known ? current : "");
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

    /** The request line, headers and body of a template as raw HTTP (scheme/host/port stay separate fields). */
    static String rawRequest(String method, String pathAndQuery, List<String> headerLines, String body) {
        StringBuilder raw = new StringBuilder().append(method).append(' ').append(pathAndQuery).append(" HTTP/1.1\r\n");
        for (String header : headerLines) raw.append(header).append("\r\n");
        return raw.append("\r\n").append(body == null ? "" : body).toString();
    }

    /** Parts of a raw request typed in the editor: method, path, non-blank header lines, body (verbatim). */
    record RawParts(String method, String pathAndQuery, List<String> headerLines, String body) {
    }

    static RawParts parseRaw(String raw) {
        String text = raw == null ? "" : raw;
        int split = text.indexOf("\r\n\r\n");
        int separator = 4;
        int lf = text.indexOf("\n\n");
        if (split < 0 || (lf >= 0 && lf < split)) {
            split = lf;
            separator = 2;
        }
        String head = split < 0 ? text : text.substring(0, split);
        String body = split < 0 ? "" : text.substring(split + separator);
        String[] lines = head.split("\\R", -1);
        String[] requestLine = lines[0].strip().split("\\s+");
        if (requestLine.length < 2 || requestLine[0].isBlank()) {
            throw new IllegalArgumentException("The first line must be a request line such as GET /path HTTP/1.1");
        }
        List<String> headers = new ArrayList<>();
        for (int index = 1; index < lines.length; index++) {
            String line = lines[index].strip();
            if (!line.isBlank()) headers.add(line);
        }
        return new RawParts(requestLine[0], requestLine[1], List.copyOf(headers), body);
    }

    private static int portNumber(JTextField field) {
        try {
            int port = Integer.parseInt(field.getText().strip());
            if (port >= 1 && port <= 65535) return port;
        } catch (NumberFormatException ignored) { // said below
        }
        throw new IllegalArgumentException("Port: \"" + field.getText() + "\" is not a number from 1 to 65535");
    }

    private static final class ImportTemplatesOptionsPanel extends JPanel {
        private final JComboBox<ImportFormat> format = EnumLabels.combo(ImportFormat.values());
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
                    "File", file, "", new JPanel(),
                    "Scheme", defaultScheme, "Port", defaultPort,
                    "Host", defaultHost), BorderLayout.NORTH);
            add(checks, BorderLayout.CENTER);
            setToolTipText("Imported templates are previewed before saving. No HTTP request will be sent.");
        }

        ImportSource toSource() {
            String pathText = filePath.getText();
            if (pathText == null || pathText.isBlank()) {
                throw new IllegalArgumentException("Choose the file to import");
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
                    portNumber(defaultPort),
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
            JTable table = AccessTables.table(model, null);
            AccessTables.widths(table, 40, 170, 60, 110, 230, 90, 80, 90, 60);
            table.getColumnModel().getColumn(1).setCellRenderer(AccessTables.cutText(false));
            table.getColumnModel().getColumn(4).setCellRenderer(AccessTables.cutText(true));
            JScrollPane scroll = new JScrollPane(table);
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

        static String text(ImportResult result) {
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

    /** Manual template form; the request line, headers and body are edited as one raw request. */
    private static final class ManualTemplatePanel extends JPanel implements AccessDrawers.DirtySource {
        private final JTextField name = new JTextField("Manual Template", 20);
        private final JTextField scheme = new JTextField("https", 6);
        private final JTextField host = new JTextField("example.test", 16);
        private final JTextField port = new JTextField("443", 5);
        private final RawMessageView raw;
        private final JComboBox<OperationType> operation = EnumLabels.combo(OperationType.values());
        private final JCheckBox stateChanging = new dev.nquangit.corestra.ui.component.SwitchBox("State changing");
        private final JCheckBox consumable = new dev.nquangit.corestra.ui.component.SwitchBox("Consumable");
        private final JTextField description = new JTextField(20);
        private final String initialRaw;
        private final StoredRequestTemplate base; // keeps the captured HTTP version and body bytes

        ManualTemplatePanel(AccessRequestTemplate existing, MontoyaApi api) {
            super(new BorderLayout(0, 6));
            setBorder(BorderFactory.createEmptyBorder(0, 12, 8, 12));
            raw = RawMessageView.request(api, true);
            base = existing == null ? null : existing.baseRequest();
            String method = "GET";
            String path = "/";
            List<String> headers = List.of();
            String body = "";
            if (existing != null) {
                StoredRequestTemplate request = existing.baseRequest();
                name.setText(existing.name());
                method = request.method();
                scheme.setText(request.scheme());
                host.setText(request.host());
                port.setText(String.valueOf(request.port()));
                path = request.pathAndQuery();
                headers = request.headerLines();
                body = request.body();
                operation.setSelectedItem(existing.operationMetadata().operationType());
                stateChanging.setSelected(existing.operationMetadata().stateChanging());
                consumable.setSelected(existing.operationMetadata().consumable());
                description.setText(existing.operationMetadata().description());
            }
            raw.setText(rawRequest(method, path, headers, body));
            initialRaw = raw.getText();
            JPanel flags = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            flags.add(operation);
            flags.add(stateChanging);
            flags.add(consumable);
            JPanel target = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            target.add(new JLabel("Scheme"));
            target.add(scheme);
            target.add(new JLabel("Host"));
            target.add(host);
            target.add(new JLabel("Port"));
            target.add(port);
            add(Section.stack(
                    Section.of("Template", null, AccessUi.grid(2,
                            "Name", name, "Description", description,
                            "Operation", flags)),
                    Section.of("Target", "Where the request is sent; the Host header is added when the request has none.",
                            target)), BorderLayout.NORTH);
            add(Section.of("Request", "Request line, headers and body. Placeholders such as {{data.orderId}} are"
                    + " rendered at run time.", raw.panel()), BorderLayout.CENTER);
        }

        @Override
        public boolean dirty() {
            return !raw.getText().equals(initialRaw);
        }

        String name() {
            return name.getText();
        }

        StoredRequestTemplate request() {
            RawParts parts = parseRaw(raw.getText());
            int portNumber = portNumber(port);
            return base == null ? new StoredRequestTemplate(
                    parts.method(),
                    scheme.getText(),
                    host.getText(),
                    portNumber,
                    parts.pathAndQuery(),
                    parts.headerLines(),
                    parts.body()) : base.with(parts.method(), scheme.getText(), host.getText(), portNumber,
                    parts.pathAndQuery(), parts.headerLines(), parts.body());
        }

        OperationMetadata metadata() {
            return new OperationMetadata(
                    (OperationType) operation.getSelectedItem(),
                    stateChanging.isSelected(),
                    consumable.isSelected(),
                    description.getText());
        }
    }
}
