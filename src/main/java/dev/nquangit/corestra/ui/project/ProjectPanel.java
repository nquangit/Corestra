package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.persistence.AccessWorkspaceDocument;
import dev.nquangit.corestra.access.security.ExportMode;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.persistence.ProjectDocument;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.persistence.ProjectMetadata;
import dev.nquangit.corestra.persistence.ProjectDataMaintenanceService;
import dev.nquangit.corestra.persistence.ProjectMetadataRepository;
import dev.nquangit.corestra.persistence.ProjectSerializer;
import dev.nquangit.corestra.persistence.ProjectSettings;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.session.SessionSchedulerService;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;
import dev.nquangit.corestra.watch.WatchDefinition;
import dev.nquangit.corestra.watch.WatchRepository;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JFileChooser;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.UIManager;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Project metadata and import/export panel.
 */
public final class ProjectPanel extends JPanel implements AutoCloseable {

    private static final SimpleDateFormat DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd HH:mm");
    private static final ExportMode DEFAULT_ACCESS_EXPORT_MODE = ExportMode.SANITIZED_EXPORT;

    private final FlowWorkspaceController controller;
    private final ProjectMetadataRepository metadataRepo;
    private final ProjectSerializer projectSerializer;
    private final ProjectSettingsRepository settingsRepo;
    private final InMemoryAccessRepository accessRepository;
    private final SessionProfileRepository sessionRepository;
    private final ProjectDataMaintenanceService dataMaintenanceService;
    private final Runnable accessRefreshCallback;
    private final Runnable beforeProjectDataClear;

    private final SchedulerJobsPanel schedulerJobsPanel;

    private ProjectMetadata currentMeta;
    private ProjectSettings currentSettings;

    private final JTextField nameField   = new JTextField();
    private final JTextField ownerField  = new JTextField();
    private final JTextField descField   = new JTextField();
    private final JTextArea  noteArea    = new JTextArea(3, 20);
    private final JLabel timestampsLabel = new JLabel(" ");
    private final JLabel statsLabel      = new JLabel(" ");
    private final JLabel storageUsageLabel = new JLabel(" ");
    private final JRadioButton standardSendRadio = new JRadioButton("Standard");
    private final JRadioButton proxyPipelineRadio = new JRadioButton("Proxy Pipeline");
    private final javax.swing.JCheckBox organizerLogBox = new javax.swing.JCheckBox(
            "Copy requests sent by Flowise and Manual Testing runs to Burp Organizer");
    private final JTextField proxyHostField = new JTextField();
    private final JTextField proxyPortField = new JTextField();
    private final JComboBox<ExportMode> accessExportModeCombo = EnumLabels.combo(
            new ExportMode[]{ExportMode.FULL_EXPORT, ExportMode.SANITIZED_EXPORT, ExportMode.EXCLUDE_SECRETS});
    private boolean refreshingSettingsControls;
    private List<FlowDefinition> countedFlows;
    private javax.swing.SwingWorker<ProjectDataMaintenanceService.StorageUsage, Void> usageWorker;
    private boolean closed;
    private boolean usageRefreshPending;

    /**
     * Creates a project panel without access repository integration.
     *
     * @param controller flow workspace controller
     * @param metadataRepo project metadata repository
     * @param projectSerializer project serializer
     */
    public ProjectPanel(FlowWorkspaceController controller,
                        ProjectMetadataRepository metadataRepo,
                        ProjectSerializer projectSerializer) {
        this(controller, metadataRepo, projectSerializer, new ProjectSettingsRepository(),
                new InMemoryAccessRepository(), new SessionProfileRepository(), () -> { },
                new ProjectDataMaintenanceService(), () -> { });
    }

    /**
     * Creates a project panel.
     *
     * @param controller flow workspace controller
     * @param metadataRepo project metadata repository
     * @param projectSerializer project serializer
     * @param settingsRepo project settings repository
     * @param accessRepository access workspace repository
     * @param sessionRepository session handler profile repository
     * @param accessRefreshCallback callback invoked after access workspace import
     */
    public ProjectPanel(FlowWorkspaceController controller,
                        ProjectMetadataRepository metadataRepo,
                        ProjectSerializer projectSerializer,
                        ProjectSettingsRepository settingsRepo,
                        InMemoryAccessRepository accessRepository,
                        SessionProfileRepository sessionRepository,
                        Runnable accessRefreshCallback) {
        this(controller, metadataRepo, projectSerializer, settingsRepo, accessRepository,
                sessionRepository, accessRefreshCallback, new ProjectDataMaintenanceService(), () -> { });
    }

    /** Creates a project panel with project-data inspection and cleanup support. */
    public ProjectPanel(FlowWorkspaceController controller,
                        ProjectMetadataRepository metadataRepo,
                        ProjectSerializer projectSerializer,
                        ProjectSettingsRepository settingsRepo,
                        InMemoryAccessRepository accessRepository,
                        SessionProfileRepository sessionRepository,
                        Runnable accessRefreshCallback,
                        ProjectDataMaintenanceService dataMaintenanceService) {
        this(controller, metadataRepo, projectSerializer, settingsRepo, accessRepository,
                sessionRepository, accessRefreshCallback, dataMaintenanceService, () -> { });
    }

    /** Creates a project panel with runtime coordination for destructive project cleanup. */
    public ProjectPanel(FlowWorkspaceController controller,
                        ProjectMetadataRepository metadataRepo,
                        ProjectSerializer projectSerializer,
                        ProjectSettingsRepository settingsRepo,
                        InMemoryAccessRepository accessRepository,
                        SessionProfileRepository sessionRepository,
                        Runnable accessRefreshCallback,
                        ProjectDataMaintenanceService dataMaintenanceService,
                        Runnable beforeProjectDataClear) {
        this(controller, metadataRepo, projectSerializer, settingsRepo, accessRepository,
                sessionRepository, accessRefreshCallback, dataMaintenanceService, beforeProjectDataClear, null);
    }

    /** Creates a project panel with a runtime scheduler monitor. */
    public ProjectPanel(FlowWorkspaceController controller,
                        ProjectMetadataRepository metadataRepo,
                        ProjectSerializer projectSerializer,
                        ProjectSettingsRepository settingsRepo,
                        InMemoryAccessRepository accessRepository,
                        SessionProfileRepository sessionRepository,
                        Runnable accessRefreshCallback,
                        ProjectDataMaintenanceService dataMaintenanceService,
                        Runnable beforeProjectDataClear,
                        SessionSchedulerService schedulerService) {
        super(new BorderLayout());
        this.controller        = Objects.requireNonNull(controller,        "controller");
        this.metadataRepo      = Objects.requireNonNull(metadataRepo,      "metadataRepo");
        this.projectSerializer = Objects.requireNonNull(projectSerializer, "projectSerializer");
        this.settingsRepo      = Objects.requireNonNull(settingsRepo,      "settingsRepo");
        this.accessRepository  = Objects.requireNonNull(accessRepository,  "accessRepository");
        this.sessionRepository = Objects.requireNonNull(sessionRepository, "sessionRepository");
        this.accessRefreshCallback = Objects.requireNonNull(accessRefreshCallback, "accessRefreshCallback");
        this.dataMaintenanceService = Objects.requireNonNull(dataMaintenanceService, "dataMaintenanceService");
        this.beforeProjectDataClear = Objects.requireNonNull(beforeProjectDataClear, "beforeProjectDataClear");

        this.schedulerJobsPanel = schedulerService == null ? null
                : new SchedulerJobsPanel(schedulerService::snapshot, controller::flows);
        this.currentMeta = metadataRepo.load();
        this.currentSettings = settingsRepo.load();

        styleSecondary(timestampsLabel);
        styleSecondary(statsLabel);
        styleSecondary(storageUsageLabel);
        accessExportModeCombo.setSelectedItem(DEFAULT_ACCESS_EXPORT_MODE);
        accessExportModeCombo.setToolTipText(Tooltips.text(exportModeDescription(currentAccessExportMode())));
        accessExportModeCombo.addActionListener(event ->
                accessExportModeCombo.setToolTipText(Tooltips.text(exportModeDescription(currentAccessExportMode()))));

        add(buildContent(), BorderLayout.CENTER);

        wireListeners();
        refreshAll();
        controller.addFlowChangeListener(this::refreshStats);
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) {
                refreshProjectDataUsage();
            }
        });
    }

    /** Stops the runtime monitor when the extension unloads. */
    @Override public void close() {
        closed = true;
        if (usageWorker != null) usageWorker.cancel(true);
        if (schedulerJobsPanel != null) schedulerJobsPanel.close();
    }

    // ── Layout ───────────────────────────────────────────────────────────────

    static final String PROJECT_GROUP = "This project";
    static final String EXTENSION_GROUP = "Extension (all projects)";
    private final SettingsSidebar sidebar = new SettingsSidebar();

    /** Burp Settings-style layout: project pages, then extension pages added by {@link #addExtensionPage}. */
    private JComponent buildContent() {
        sidebar.addPage(PROJECT_GROUP, "Details", "Name, owner and notes of this project", buildFormSection(), true);
        JComponent sending = Section.stack(
                Section.of("HTTP send mode", "How Flowise and Manual Testing send requests: through Burp, or through a Proxy listener.",
                        buildSettingsSection()),
                Section.of("Organizer evidence", "Copy requests sent by Flowise and Manual Testing to the Burp Organizer inbox.",
                        buildOrganizerSection()));
        sidebar.addPage(PROJECT_GROUP, "Sending & evidence", "How Corestra sends requests, and what it copies to Burp Organizer",
                sending, false);
        sidebar.addPage(PROJECT_GROUP, "Import / Export", "Move projects and flows between Burp projects", buildTransferSection(), false);
        sidebar.addPage(PROJECT_GROUP, "Transform groups", "Named transform chains reused in any rule with group:NAME",
                buildTransformGroupsSection(), true);
        if (schedulerJobsPanel != null) {
            sidebar.addPage(PROJECT_GROUP, "Scheduler", "Session Handler re-authentication jobs (live view)", schedulerJobsPanel, true);
        }
        sidebar.addPage(PROJECT_GROUP, "Danger Zone", "Permanently delete Corestra data from this Burp project", buildDangerZone(), false);
        return sidebar;
    }

    /** Adds a page for settings stored in Burp preferences (all projects), not in project data. */
    public void addExtensionPage(String name, String description, JComponent page, boolean fill) {
        sidebar.addPage(EXTENSION_GROUP, name, description, page, fill);
    }

    /** Shows settings page {@code name}. */
    public void showPage(String name) {
        sidebar.show(name);
    }

    /** Every settings page name, in sidebar order (command palette). */
    public List<String> pageNames() {
        return sidebar.pageNames();
    }

    private JPanel buildFormSection() {
        JPanel form = new JPanel(new GridBagLayout());

        GridBagConstraints lc = new GridBagConstraints();
        lc.anchor = GridBagConstraints.WEST;
        lc.insets = new Insets(3, 8, 3, 8);

        GridBagConstraints fc = new GridBagConstraints();
        fc.fill    = GridBagConstraints.HORIZONTAL;
        fc.weightx = 1;
        fc.insets  = new Insets(3, 0, 3, 8);

        noteArea.setRows(2);
        noteArea.setLineWrap(true);
        noteArea.setWrapStyleWord(true);
        noteArea.setFont(nameField.getFont());

        lc.gridy = 0; fc.gridy = 0;
        lc.gridx = 0; form.add(new JLabel("Name:"), lc);
        fc.gridx = 1; form.add(nameField, fc);
        lc.gridx = 2; form.add(new JLabel("Owner:"), lc);
        fc.gridx = 3; form.add(ownerField, fc);

        lc.gridy = 1; fc.gridy = 1; fc.gridwidth = 3;
        lc.gridx = 0; form.add(new JLabel("Description:"), lc);
        fc.gridx = 1; form.add(descField, fc);

        lc.gridy = 2; fc.gridy = 2;
        lc.anchor = GridBagConstraints.NORTHWEST;
        lc.gridx = 0; form.add(new JLabel("Note:"), lc);
        fc.gridx = 1; fc.fill = GridBagConstraints.BOTH; fc.weighty = 1;
        form.add(new JScrollPane(noteArea), fc);

        JPanel info = new JPanel(new GridLayout(0, 1, 0, 2));
        info.add(timestampsLabel);
        info.add(statsLabel);
        fc.gridy = 3; fc.gridx = 1; fc.weighty = 0; fc.fill = GridBagConstraints.HORIZONTAL;
        form.add(info, fc);
        return form;
    }

    private JPanel buildSettingsSection() {
        ButtonGroup sendModeGroup = new ButtonGroup();
        sendModeGroup.add(standardSendRadio);
        sendModeGroup.add(proxyPipelineRadio);
        proxyHostField.setColumns(12);
        proxyPortField.setColumns(5);
        proxyHostField.setToolTipText("Listener used by any Proxy Pipeline request, including per-request overrides.");
        proxyPortField.setToolTipText("Listener port used by any Proxy Pipeline request, including per-request overrides.");

        JPanel mode = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        mode.add(standardSendRadio);
        mode.add(proxyPipelineRadio);
        JPanel proxy = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        proxy.add(new JLabel("Proxy host:"));
        proxy.add(proxyHostField);
        proxy.add(new JLabel("Port:"));
        proxy.add(proxyPortField);
        JPanel section = new JPanel(new GridLayout(0, 1, 0, 4));
        section.add(mode);
        section.add(proxy);
        return section;
    }

    private JPanel buildOrganizerSection() {
        organizerLogBox.setToolTipText(Tooltips.text("Evidence that survives a Burp restart and is found by Burp Search: items land in "
                + "Organizer's Inbox, Notes tagged [Corestra Flowise|Manual #flow-key]. Per flow and per step: Flow settings "
                + "and the step's right-click menu. Auth, setup, session-rule and Auto Trigger runs are never copied."));
        organizerLogBox.addActionListener(e -> {
            if (refreshingSettingsControls) return;
            currentSettings = settingsRepo.load().withOrganizerLog(organizerLogBox.isSelected());
            settingsRepo.save(currentSettings);
            touchProject();
        });
        JPanel section = new JPanel(new BorderLayout());
        section.add(organizerLogBox, BorderLayout.CENTER);
        return section;
    }

    private JPanel buildTransferSection() {
        StyledButton importProjectBtn = StyledButton.primary("Import Project");
        StyledButton exportProjectBtn = StyledButton.success("Export Project");
        StyledButton importFlowsBtn   = StyledButton.neutral("Import Flow(s)");
        StyledButton exportFlowsBtn   = StyledButton.neutral("Export Flow(s)");

        importProjectBtn.addActionListener(e -> importProject());
        exportProjectBtn.addActionListener(e -> exportProject());
        importFlowsBtn.addActionListener(e -> importFlows());
        exportFlowsBtn.addActionListener(e -> exportFlows());

        JPanel project = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        project.add(importProjectBtn);
        project.add(exportProjectBtn);
        project.add(new JLabel("Secrets:"));
        project.add(accessExportModeCombo);
        JPanel flows = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        flows.add(importFlowsBtn);
        flows.add(exportFlowsBtn);
        JPanel section = new JPanel(new GridLayout(0, 1, 0, 4));
        section.add(project);
        section.add(flows);
        return section;
    }

    /**
     * The project's groups as a table. Creating uses the shared group form; editing and duplicating open the full manager
     * ({@code TransformGroupsDialog}, owned by Flowise); the table re-reads the groups whenever it is shown or changed here.
     */
    private JPanel buildTransformGroupsSection() {
        javax.swing.table.DefaultTableModel model = new javax.swing.table.DefaultTableModel(new Object[]{"Name", "Transforms"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        javax.swing.JTable table = new javax.swing.JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setPreferredWidth(160);
        table.getColumnModel().getColumn(1).setPreferredWidth(460);
        Runnable reload = () -> {
            model.setRowCount(0);
            for (var group : dev.nquangit.corestra.http.transform.TransformGroups.all())
                model.addRow(new Object[]{group.name(), String.join("  →  ", group.transforms())});
        };
        Runnable create = () -> { dev.nquangit.corestra.ui.flowise.TransformGroupsDialog.saveAs(table, List.of()); reload.run(); };
        Runnable manage = () -> { dev.nquangit.corestra.ui.flowise.TransformGroupsDialog.show(table); reload.run(); };
        var header = dev.nquangit.corestra.ui.component.RowActions.on(table)
                .add("New group…", create)
                .edit("Edit in manager…", manage)
                .copy("Copy reference", row -> dev.nquangit.corestra.http.transform.TransformGroups.reference((String) model.getValueAt(row, 0)))
                .remove(() -> {
                    int row = table.getSelectedRow();
                    if (row < 0) return;
                    String name = (String) model.getValueAt(row, 0);
                    if (MessageDialogs.showConfirmDialog(table, "Delete group " + name + "? Rules that use group:" + name
                            + " will fail until you recreate it.", "Delete transform group",
                            JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) return;
                    List<dev.nquangit.corestra.http.transform.TransformGroup> updated =
                            new ArrayList<>(dev.nquangit.corestra.http.transform.TransformGroups.all());
                    updated.removeIf(group -> group.name().equals(name));
                    try {
                        dev.nquangit.corestra.http.transform.TransformGroups.save(updated);
                    } catch (IllegalArgumentException exception) {
                        MessageDialogs.showMessageDialog(table, exception.getMessage(), "Transform groups", JOptionPane.ERROR_MESSAGE);
                    }
                    reload.run();
                })
                .install()
                .headerBar("Groups");
        StyledButton manager = StyledButton.neutral("Open manager…");
        manager.setToolTipText("Edit, duplicate and rename groups");
        manager.addActionListener(e -> manage.run());
        header.addTrailing(manager);
        table.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && table.isShowing()) reload.run();
        });
        reload.run();
        JPanel section = new JPanel(new BorderLayout(0, 4));
        section.add(header, BorderLayout.NORTH);
        section.add(dev.nquangit.corestra.ui.component.EmptyHint.wrap(table, "No transform groups yet.",
                dev.nquangit.corestra.ui.component.EmptyHint.action("+ New group", create)), BorderLayout.CENTER);
        return section;
    }

    private JPanel buildDangerZone() {
        StyledButton cleanButton = StyledButton.danger("Clean Burp Project Data");
        cleanButton.setToolTipText(Tooltips.text("Permanently deletes Corestra flows, Authentication and Access Testing data/evidence,"
                + " Session Handler profiles/state, watches, metadata and settings from this Burp project."));
        cleanButton.addActionListener(event -> cleanBurpProjectData());
        StyledButton refreshUsage = StyledButton.neutral("Refresh size");
        refreshUsage.addActionListener(event -> refreshProjectDataUsage());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        buttons.add(refreshUsage);
        buttons.add(cleanButton);
        JPanel section = new JPanel(new BorderLayout(0, 8));
        section.add(storageUsageLabel, BorderLayout.NORTH);
        section.add(buttons, BorderLayout.CENTER);
        return section;
    }

    private void styleSecondary(JLabel lbl) {
        Font base = UIManager.getFont("Label.font");
        if (base != null) lbl.setFont(base.deriveFont(base.getSize2D() - 0.5f));
        lbl.setForeground(UIManager.getColor("Label.disabledForeground"));
    }

    // ── Listeners ─────────────────────────────────────────────────────────────

    private void wireListeners() {
        nameField.addActionListener(e -> saveField(currentMeta.withName(nameField.getText().strip())));
        nameField.addFocusListener(onFocusLost(() -> saveField(currentMeta.withName(nameField.getText().strip()))));

        ownerField.addActionListener(e -> saveField(currentMeta.withOwner(ownerField.getText().strip())));
        ownerField.addFocusListener(onFocusLost(() -> saveField(currentMeta.withOwner(ownerField.getText().strip()))));

        descField.addActionListener(e -> saveField(currentMeta.withDescription(descField.getText().strip())));
        descField.addFocusListener(onFocusLost(() -> saveField(currentMeta.withDescription(descField.getText().strip()))));

        noteArea.addFocusListener(onFocusLost(() -> saveField(currentMeta.withNote(noteArea.getText()))));

        standardSendRadio.addActionListener(e -> saveSettingsFromControls());
        proxyPipelineRadio.addActionListener(e -> saveSettingsFromControls());
        proxyHostField.addActionListener(e -> saveSettingsFromControls());
        proxyHostField.addFocusListener(onFocusLost(this::saveSettingsFromControls));
        proxyPortField.addActionListener(e -> saveSettingsFromControls());
        proxyPortField.addFocusListener(onFocusLost(this::saveSettingsFromControls));
    }

    private void saveField(ProjectMetadata updated) {
        currentMeta = updated.withUpdatedAtEpochMillis(System.currentTimeMillis());
        metadataRepo.save(currentMeta);
        refreshTimestamps();
    }

    private void saveSettingsFromControls() {
        if (refreshingSettingsControls) {
            return;
        }
        int proxyPort;
        try {
            proxyPort = Integer.parseInt(proxyPortField.getText().strip());
            if (proxyPort < 1 || proxyPort > 65535) {
                throw new NumberFormatException("out of range");
            }
        } catch (NumberFormatException exception) {
            MessageDialogs.showMessageDialog(this, "Proxy port must be a number from 1 to 65535.",
                    "Invalid Project Settings", JOptionPane.ERROR_MESSAGE);
            refreshSettingsControls();
            return;
        }

        // Start from the stored settings so sections edited elsewhere (session selection, global
        // retry) are preserved.
        currentSettings = settingsRepo.load()
                .withSendMode(proxyPipelineRadio.isSelected() ? HttpSendMode.PROXY_PIPELINE : HttpSendMode.STANDARD)
                .withProxyHost(proxyHostField.getText())
                .withProxyPort(proxyPort);
        settingsRepo.save(currentSettings);
        touchProject();
        refreshSettingsControls();
    }

    private void touchProject() {
        currentMeta = currentMeta.withUpdatedAtEpochMillis(System.currentTimeMillis());
        metadataRepo.save(currentMeta);
        refreshTimestamps();
    }

    private static FocusAdapter onFocusLost(Runnable action) {
        return new FocusAdapter() {
            @Override public void focusLost(FocusEvent e) { action.run(); }
        };
    }

    // ── Refresh ───────────────────────────────────────────────────────────────

    private void refreshAll() {
        nameField.setText(currentMeta.name());
        ownerField.setText(currentMeta.owner());
        descField.setText(currentMeta.description());
        noteArea.setText(currentMeta.note());
        refreshSettingsControls();
        refreshTimestamps();
        refreshStats();
        refreshProjectDataUsage();
    }

    private void refreshSettingsControls() {
        refreshingSettingsControls = true;
        try {
            standardSendRadio.setSelected(currentSettings.sendMode() == HttpSendMode.STANDARD);
            proxyPipelineRadio.setSelected(currentSettings.sendMode() == HttpSendMode.PROXY_PIPELINE);
            organizerLogBox.setSelected(currentSettings.organizerLog());
            proxyHostField.setText(currentSettings.proxyHost());
            proxyPortField.setText(Integer.toString(currentSettings.proxyPort()));
            // Requests may opt into Proxy Pipeline even when the project default is Standard.
            proxyHostField.setEnabled(true);
            proxyPortField.setEnabled(true);
        } finally {
            refreshingSettingsControls = false;
        }
    }

    private void refreshTimestamps() {
        timestampsLabel.setText(
                "Created: " + DATE_FORMAT.format(new Date(currentMeta.createdAtEpochMillis()))
                + "   •   Updated: " + DATE_FORMAT.format(new Date(currentMeta.updatedAtEpochMillis())));
    }

    private void refreshStats() {
        List<FlowDefinition> flows = controller.flows();
        if (flows.equals(countedFlows)) return;
        countedFlows = flows;
        int stepCount = flows.stream().mapToInt(f -> f.steps().size()).sum();
        int ruleCount = flows.stream().flatMap(f -> f.steps().stream())
                .mapToInt(s -> s.extractRules().size() + s.injectRules().size()).sum();
        statsLabel.setText("Flows: " + flows.size()
                + "   •   Steps: " + stepCount
                + "   •   Rules: " + ruleCount);
    }

    /** Refreshes the project-scoped Corestra persistence usage shown in Danger Zone. */
    public void refreshProjectDataUsage() {
        if (!javax.swing.SwingUtilities.isEventDispatchThread()) {
            javax.swing.SwingUtilities.invokeLater(this::refreshProjectDataUsage);
            return;
        }
        if (closed) return;
        if (usageWorker != null) {
            // Coalesce another requested measurement after this worker finishes.
            usageRefreshPending = true;
            return;
        }
        usageRefreshPending = false;
        usageWorker = new javax.swing.SwingWorker<>() {
            @Override protected ProjectDataMaintenanceService.StorageUsage doInBackground() {
                return dataMaintenanceService.storageUsage();
            }
            @Override protected void done() {
                if (closed) return;
                try {
                    var usage = get();
                    storageUsageLabel.setText("Current Corestra data: "
                            + ProjectDataMaintenanceService.formatBytes(usage.serializedStringBytes())
                            + (usage.complete() ? "" : " (partial)")
                            + " in " + usage.entryCount() + " project entries");
                    storageUsageLabel.setToolTipText(Tooltips.text("UTF-8 bytes of current persisted strings, including recovery data. "
                            + "Unmeasured non-string entries: " + usage.unmeasuredEntryCount()
                            + "; read failures: " + usage.readFailureCount()
                            + ". Excludes Burp history/Logger traffic, container overhead, previous writes and physical disk usage."));
                } catch (Exception exception) {
                    storageUsageLabel.setText("Corestra data size unavailable");
                } finally {
                    usageWorker = null;
                    if (usageRefreshPending) refreshProjectDataUsage();
                }
            }
        };
        usageWorker.execute();
    }

    private void cleanBurpProjectData() {
        ProjectDataMaintenanceService.StorageUsage usage = dataMaintenanceService.storageUsage();
        String message = "Permanently delete all Corestra data from this Burp project?\n\n"
                + "Current serialized data: "
                + ProjectDataMaintenanceService.formatBytes(usage.serializedStringBytes())
                + " in " + usage.entryCount() + " entries.\n\n"
                + "This removes flows, Authentication and Access Testing configuration/results/evidence, Session Handler profiles/state, "
                + "project metadata, settings, and recovery quarantine data.\n"
                + "Export anything you need before continuing.";
        int choice = MessageDialogs.showConfirmDialog(
                this, message, "Clean Corestra Project Data",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.OK_OPTION) {
            return;
        }

        try {
            beforeProjectDataClear.run();
            for (FlowDefinition flow : new ArrayList<>(controller.flows())) {
                controller.removeFlow(flow);
            }
            accessRepository.replaceWith(AccessWorkspaceDocument.empty());
            sessionRepository.clear();
            if (watchRepository != null) watchRepository.clear();
            metadataRepo.clear();
            settingsRepo.clear();
            dataMaintenanceService.clearAllProjectData();

            currentMeta = ProjectMetadata.createNew();
            currentSettings = ProjectSettings.defaults();
            refreshAll();
            accessRefreshCallback.run();
            MessageDialogs.showMessageDialog(this,
                    "Corestra project data was removed. UI preferences outside project data were preserved.",
                    "Project Data Cleaned", JOptionPane.INFORMATION_MESSAGE);
        } catch (RuntimeException exception) {
            showError("Cleanup failed: " + exception.getMessage());
            refreshProjectDataUsage();
        }
    }

    // ── Export project ────────────────────────────────────────────────────────

    private FlowWorkspaceController manualController;
    private Runnable manualIdleCheck = () -> { };

    /** Includes isolated manual drafts in project import/export and checks that no manual send is active. */
    public void configureManualWorkspace(FlowWorkspaceController controller, Runnable idleCheck) {
        manualController = Objects.requireNonNull(controller); manualIdleCheck = Objects.requireNonNull(idleCheck);
    }

    private WatchRepository watchRepository;

    /** Includes Watch definitions in project import/export and project-data cleanup. */
    public void configureWatches(WatchRepository repository) {
        watchRepository = Objects.requireNonNull(repository, "repository");
    }

    private void exportProject() {
        long now = System.currentTimeMillis();
        currentMeta = currentMeta.withUpdatedAtEpochMillis(now);
        metadataRepo.save(currentMeta);
        refreshTimestamps();

        ExportMode exportMode = currentAccessExportMode();
        if (exportMode == ExportMode.FULL_EXPORT && !confirmFullAccessExport()) {
            return;
        }

        currentSettings = settingsRepo.load();
        ProjectDocument doc = new ProjectDocument(
                1,
                currentMeta,
                currentSettings,
                controller.flows(),
                accessRepository.snapshotDocument().workspace(),
                accessRepository.snapshotDocument().evidence(),
                accessRepository.snapshotDocument().latestSummary().orElse(null),
                accessRepository.snapshotDocument().reportDrafts(),
                sessionRepository.loadProfiles());
        if (manualController != null) doc = doc.withManualFlows(manualController.flows());
        if (watchRepository != null) doc = doc.withWatches(watchRepository.load());
        String json;
        try {
            json = projectSerializer.serializeProject(doc, exportMode);
        } catch (IllegalArgumentException e) {
            showError("Serialization failed: " + e.getMessage());
            return;
        }

        JFileChooser chooser = jsonChooser(JFileChooser.SAVE_DIALOG);
        String defaultName = currentMeta.name().isBlank() ? "corestra-project"
                : currentMeta.name().replaceAll("[^a-zA-Z0-9._-]", "-");
        chooser.setSelectedFile(new File(defaultName + ".json"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;

        writeFile(chooser.getSelectedFile(), json, exportSuccessMessage(exportMode));
    }

    // ── Import project ────────────────────────────────────────────────────────

    private void importProject() {
        try { manualIdleCheck.run(); } catch (RuntimeException exception) { showError(exception.getMessage()); return; }
        JFileChooser chooser = jsonChooser(JFileChooser.OPEN_DIALOG);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;

        String json = readFile(chooser.getSelectedFile());
        if (json == null) return;

        ProjectDocument doc;
        try {
            doc = projectSerializer.deserializeProject(json);
        } catch (IllegalArgumentException e) {
            showError("Invalid project file: " + e.getMessage());
            return;
        }

        ProjectMetadata m = doc.metadata();
        String info = "Importing project \"" + m.name() + "\" by \"" + m.owner()
                + "\" — " + doc.flows().size() + " flow(s), "
                + doc.accessWorkspace().authProviders().size() + " auth provider(s), "
                + doc.accessWorkspace().authProfiles().size() + " auth profile(s), "
                + doc.accessWorkspace().dataProfiles().size() + " data profile(s), "
                + doc.accessWorkspace().templates().size() + " access template(s), "
                + doc.accessWorkspace().evaluationProfiles().size() + " evaluation profile(s), "
                + doc.accessWorkspace().testCases().size() + " matrix row(s), "
                + doc.accessWorkspace().results().size() + " latest result(s), "
                + doc.accessEvidence().size() + " evidence item(s), "
                + doc.accessReportDrafts().size() + " saved report draft(s), "
                + doc.manualFlows().size() + " manual draft(s), "
                + doc.sessionProfiles().size() + " session profile(s), "
                + doc.watches().size() + " watch(es), "
                + "send mode " + EnumLabels.label(doc.settings().sendMode()) + ".\n\n"
                + "Runtime scenarios are not stored in project files.\n\n"
                + "How should existing flows be handled?";
        int choice = MessageDialogs.showOptionDialog(this, info, "Import Project",
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                new Object[]{"Merge", "Replace All", "Cancel"}, "Merge");

        if (choice == 2 || choice == JOptionPane.CLOSED_OPTION) return;
        currentSettings = doc.settings();
        settingsRepo.save(currentSettings);
        refreshSettingsControls();
        touchProject();
        applyImportedFlows(doc.flows(), choice == 1);
        if (manualController != null) {
            Map<String, FlowDefinition> merged = new java.util.LinkedHashMap<>();
            if (choice != 1) manualController.flows().forEach(f -> merged.put(f.id(), f));
            doc.manualFlows().forEach(f -> merged.put(f.id(), f));
            manualController.replaceAll(new ArrayList<>(merged.values()));
        }
        accessRepository.replaceWith(doc.accessDocument());
        sessionRepository.saveProfiles(doc.sessionProfiles());
        if (watchRepository != null) {
            Map<String, WatchDefinition> mergedWatches = new java.util.LinkedHashMap<>();
            if (choice != 1) watchRepository.load().forEach(w -> mergedWatches.put(w.id(), w));
            doc.watches().forEach(w -> mergedWatches.put(w.id(), w));
            watchRepository.save(new ArrayList<>(mergedWatches.values()));
        }
        accessRefreshCallback.run();
    }

    // ── Export flows ──────────────────────────────────────────────────────────

    private void exportFlows() {
        List<FlowDefinition> all = controller.flows();
        if (all.isEmpty()) {
            MessageDialogs.showMessageDialog(this, "No flows to export.", "Export Flow(s)", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        List<FlowDefinition> selected = showFlowSelectDialog(all);
        if (selected == null || selected.isEmpty()) return;
        ExportMode exportMode = currentAccessExportMode();
        if (exportMode == ExportMode.FULL_EXPORT && !confirmFullAccessExport()) return;

        String json;
        try {
            json = projectSerializer.serializeFlows(selected, exportMode);
        } catch (IllegalArgumentException e) {
            showError("Serialization failed: " + e.getMessage());
            return;
        }

        JFileChooser chooser = jsonChooser(JFileChooser.SAVE_DIALOG);
        chooser.setSelectedFile(new File("flows-export.json"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;

        writeFile(chooser.getSelectedFile(), json, selected.size() + " flow(s) exported. "
                + exportSuccessMessage(exportMode).replace("Project exported successfully. ", ""));
    }

    // ── Import flows ──────────────────────────────────────────────────────────

    private void importFlows() {
        JFileChooser chooser = jsonChooser(JFileChooser.OPEN_DIALOG);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;

        String json = readFile(chooser.getSelectedFile());
        if (json == null) return;

        List<FlowDefinition> flows;
        try {
            flows = projectSerializer.deserializeFlows(json);
        } catch (IllegalArgumentException e) {
            showError("Invalid file: " + e.getMessage());
            return;
        }

        String info = "Found " + flows.size() + " flow(s). How should existing flows be handled?";
        int choice = MessageDialogs.showOptionDialog(this, info, "Import Flow(s)",
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                new Object[]{"Merge", "Replace All", "Cancel"}, "Merge");

        if (choice == 2 || choice == JOptionPane.CLOSED_OPTION) return;
        applyImportedFlows(flows, choice == 1);
    }

    // ── Shared import logic ───────────────────────────────────────────────────

    private void applyImportedFlows(List<FlowDefinition> imported, boolean replaceAll) {
        if (replaceAll) {
            List<FlowDefinition> current = new ArrayList<>(controller.flows());
            for (FlowDefinition f : current) controller.removeFlow(f);
        } else {
            Set<String> existingIds = controller.flows().stream()
                    .map(FlowDefinition::id).collect(Collectors.toCollection(HashSet::new));
            List<FlowDefinition> resolved = new ArrayList<>();
            for (FlowDefinition f : imported) {
                if (existingIds.contains(f.id())) {
                    f = new FlowDefinition(UUID.randomUUID().toString(), f.name(), f.description(),
                            f.enabled(), f.steps(), f.rules(), f.aggregation(), f.triggerConfig());
                }
                resolved.add(f);
            }
            imported = resolved;
        }
        for (FlowDefinition f : imported) controller.addFlow(f);
        if (!imported.isEmpty()) controller.setActiveFlow(imported.get(0));
        refreshStats();
    }

    // ── Multi-select dialog ───────────────────────────────────────────────────

    private List<FlowDefinition> showFlowSelectDialog(List<FlowDefinition> flows) {
        JList<String> list = new JList<>(flowLabels(flows).toArray(String[]::new));
        list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        list.setSelectionInterval(0, flows.size() - 1);
        list.setVisibleRowCount(Math.min(12, Math.max(4, flows.size())));

        if (!FormDialogs.showForm(this, new JScrollPane(list), "Select Flows to Export")) return null;

        List<FlowDefinition> selected = new ArrayList<>();
        for (int idx : list.getSelectedIndices()) selected.add(flows.get(idx));
        return selected;
    }

    /**
     * Flow names for pickers; equal names get their step count, then a position, never the id.
     */
    static List<String> flowLabels(List<FlowDefinition> flows) {
        Map<String, Long> nameCounts = flows.stream()
                .collect(Collectors.groupingBy(FlowDefinition::name, Collectors.counting()));
        List<String> labels = new ArrayList<>();
        for (FlowDefinition flow : flows) {
            labels.add(nameCounts.get(flow.name()) > 1 ? flow.name() + " (" + flow.steps().size() + " steps)" : flow.name());
        }
        Map<String, Long> labelCounts = labels.stream()
                .collect(Collectors.groupingBy(label -> label, Collectors.counting()));
        Map<String, Integer> seen = new java.util.HashMap<>();
        for (int i = 0; i < labels.size(); i++) {
            String label = labels.get(i);
            if (labelCounts.get(label) > 1) labels.set(i, label + " #" + seen.merge(label, 1, Integer::sum));
        }
        return labels;
    }

    // ── File I/O helpers ──────────────────────────────────────────────────────

    private static JFileChooser jsonChooser(int type) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogType(type);
        chooser.setFileFilter(new FileNameExtensionFilter("JSON files (*.json)", "json"));
        return chooser;
    }

    private void writeFile(File file, String content, String successMessage) {
        try {
            writeAtomically(file.toPath(), content);
            MessageDialogs.showMessageDialog(this, successMessage, "Done", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException e) {
            showError("Write failed: " + e.getMessage());
        }
    }

    /** Writes a sibling temp file, then moves it over {@code target}: a failed write never leaves half a file. */
    static void writeAtomically(java.nio.file.Path target, String content) throws IOException {
        java.nio.file.Path absolute = target.toAbsolutePath();
        java.nio.file.Path temp = Files.createTempFile(absolute.getParent(), "." + absolute.getFileName(), ".tmp");
        try {
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            try {
                Files.move(temp, absolute, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException notAtomic) {
                Files.move(temp, absolute, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private String readFile(File file) {
        try {
            return Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            showError("Could not read file: " + e.getMessage());
            return null;
        }
    }

    private void showError(String message) {
        MessageDialogs.showMessageDialog(this, message, "Error", JOptionPane.ERROR_MESSAGE);
    }

    private ExportMode currentAccessExportMode() {
        Object selected = accessExportModeCombo.getSelectedItem();
        return selected instanceof ExportMode exportMode ? exportMode : DEFAULT_ACCESS_EXPORT_MODE;
    }

    private boolean confirmFullAccessExport() {
        String message = "This export includes access tokens, cookies, credentials, transform keys "
                + "and sensitive object IDs from every section.";
        int choice = MessageDialogs.showConfirmDialog(this, message, "Full Access Export",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        return choice == JOptionPane.OK_OPTION;
    }

    private static String exportSuccessMessage(ExportMode exportMode) {
        return switch (exportMode) {
            case FULL_EXPORT -> "Project exported successfully. Secrets are included.";
            case SANITIZED_EXPORT -> "Project exported successfully. Secrets were redacted.";
            case EXCLUDE_SECRETS -> "Project exported successfully. Secrets and auth state were left out.";
            case ENCRYPTED_EXPORT -> "Project exported successfully.";
        };
    }

    private static String exportModeDescription(ExportMode exportMode) {
        return switch (exportMode) {
            case FULL_EXPORT -> "Keeps every value: tokens, cookies, credentials and keys in flows, Authentication, "
                    + "Access Testing, Session Handler, watches and settings.";
            case SANITIZED_EXPORT -> "Replaces secrets with <redacted> in flows, Authentication, Access Testing, "
                    + "Session Handler, watches and transform keys (hmac). Applies to Export Flow(s) too.";
            case EXCLUDE_SECRETS -> "Removes secrets and auth state from every section, keeping the rest.";
            case ENCRYPTED_EXPORT -> "Encrypted access export is reserved for a future release.";
        };
    }
}
