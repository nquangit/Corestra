package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.persistence.AccessWorkspaceDocument;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.persistence.ProjectDocument;
import dev.nquangit.corestra.persistence.HttpSendMode;
import dev.nquangit.corestra.persistence.ProjectMetadata;
import dev.nquangit.corestra.persistence.ProjectDataMaintenanceService;
import dev.nquangit.corestra.persistence.ProjectMetadataRepository;
import dev.nquangit.corestra.persistence.ProjectImportService;
import dev.nquangit.corestra.persistence.ProjectSection;
import dev.nquangit.corestra.persistence.ProjectSerializer;
import dev.nquangit.corestra.persistence.ProjectSettings;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.session.SessionSchedulerService;
import dev.nquangit.corestra.ui.component.CheckList;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;
import dev.nquangit.corestra.watch.WatchRepository;

import javax.swing.ButtonGroup;
import javax.swing.JFileChooser;
import javax.swing.JComponent;
import javax.swing.JLabel;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

/**
 * Project metadata and import/export panel.
 */
public final class ProjectPanel extends JPanel implements AutoCloseable {

    private static final SimpleDateFormat DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd HH:mm");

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
    private final javax.swing.JCheckBox organizerLogBox = new dev.nquangit.corestra.ui.component.SwitchBox(
            "Copy requests sent by Flowise and Manual Testing runs to Burp Organizer");
    // Per-host request throttle of Access runs, races and Manual Testing sends (0 = off).
    private final javax.swing.JSpinner throttleConcurrent = new javax.swing.JSpinner(
            new javax.swing.SpinnerNumberModel(0, 0, dev.nquangit.corestra.http.ThrottleLimits.MAX_CONCURRENT, 1));
    private final javax.swing.JSpinner throttleDelay = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
            0, 0, (int) dev.nquangit.corestra.http.ThrottleLimits.MAX_DELAY_MILLIS, 50));
    private final JTextField proxyHostField = new JTextField();
    private final JTextField proxyPortField = new JTextField();
    private boolean refreshingSettingsControls;
    private ProfileVariablesPage profileVariablesPage;
    private Runnable variablesChanged = () -> { };
    private List<FlowDefinition> countedFlows;
    private javax.swing.SwingWorker<StoredState, Void> usageWorker;

    /** What the Danger Zone and Import / Export pages show from storage. */
    private record StoredState(ProjectDataMaintenanceService.StorageUsage usage,
                               List<ProjectDataMaintenanceService.RecoveredDocument> recovered,
                               java.util.Optional<ProjectImportService.UndoPoint> undo) { }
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
        this.importService = new ProjectImportService(projectSerializer);
        this.undoStore = dataMaintenanceService.importUndo();

        this.schedulerJobsPanel = schedulerService == null ? null
                : new SchedulerJobsPanel(schedulerService::snapshot, controller::flows);
        this.currentMeta = metadataRepo.load();
        this.currentSettings = settingsRepo.load();

        styleSecondary(timestampsLabel);
        styleSecondary(statsLabel);
        styleSecondary(storageUsageLabel);
        styleSecondary(transferStatus);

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
                        buildOrganizerSection()),
                Section.of("Request throttle", "Per target host: Access Testing runs and races, and Manual Testing sends."
                        + " Races keep only the concurrency limit. 0 = no limit.", buildThrottleSection()));
        sidebar.addPage(PROJECT_GROUP, "Sending & evidence", "How Corestra sends requests, and what it copies to Burp Organizer",
                sending, false);
        sidebar.addPage(PROJECT_GROUP, ProfileVariablesPage.NAME, "Where {{variables}} are rendered in live traffic: Proxy, Repeater, Intruder",
                profileVariablesPage = new ProfileVariablesPage(settingsRepo, () -> {
                    currentSettings = settingsRepo.load();
                    touchProject();
                    variablesChanged.run();
                }), false);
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

    /** Shows what the Sessions view's "Variables in Proxy" switch saved. */
    public void reloadVariables() {
        profileVariablesPage.reload();
    }

    /** {@code listener} runs after the Variables page saved. */
    public void setVariablesListener(Runnable listener) {
        variablesChanged = Objects.requireNonNull(listener, "listener");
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

    private JPanel buildThrottleSection() {
        javax.swing.event.ChangeListener save = e -> {
            if (refreshingSettingsControls) return;
            var limits = new dev.nquangit.corestra.http.ThrottleLimits(((Number) throttleConcurrent.getValue()).intValue(),
                    ((Number) throttleDelay.getValue()).longValue());
            currentSettings = settingsRepo.load().withThrottle(limits);
            settingsRepo.save(currentSettings);
            dev.nquangit.corestra.diagnostics.CorestraLog.info(dev.nquangit.corestra.diagnostics.CorestraLog.Area.ACCESS,
                    "Request throttle", "Request throttle set: " + limits.describe(), "");
            touchProject();
        };
        throttleConcurrent.addChangeListener(save);
        throttleDelay.addChangeListener(save);
        JPanel section = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        section.add(new JLabel("Max concurrent requests per host"));
        section.add(throttleConcurrent);
        section.add(new JLabel("Minimum delay between requests (ms)"));
        section.add(throttleDelay);
        return section;
    }

    private JPanel buildTransferSection() {
        StyledButton importProjectBtn = StyledButton.primary("Import Project");
        StyledButton exportProjectBtn = StyledButton.neutral("Export Project");
        StyledButton importFlowsBtn   = StyledButton.neutral("Import Flow(s)");
        StyledButton exportFlowsBtn   = StyledButton.neutral("Export Flow(s)");

        importProjectBtn.addActionListener(e -> importProject());
        exportProjectBtn.addActionListener(e -> exportProject());
        importFlowsBtn.addActionListener(e -> importFlows());
        exportFlowsBtn.addActionListener(e -> exportFlows());

        JPanel project = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        project.add(importProjectBtn);
        project.add(exportProjectBtn);
        transferButtons = List.of(importProjectBtn, exportProjectBtn, importFlowsBtn, exportFlowsBtn);
        JPanel flows = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        flows.add(importFlowsBtn);
        flows.add(exportFlowsBtn);
        undoImportBtn.addActionListener(e -> undoImport());
        JPanel undo = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        undo.add(undoImportBtn);
        undo.add(undoImportLabel);
        styleSecondary(undoImportLabel);
        undoImportBtn.setEnabled(false);
        JPanel status = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        status.add(transferStatus);
        JPanel section = new JPanel(new GridLayout(0, 1, 0, 4));
        section.add(project);
        section.add(flows);
        section.add(undo);
        section.add(status);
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

    private static final String CLEAN_HINT = "Permanently deletes Corestra flows, Authentication and Access Testing data/evidence,"
            + " Session Handler profiles/state, watches, metadata and settings from this Burp project.";
    private StyledButton cleanButton;

    private JComponent buildDangerZone() {
        cleanButton = StyledButton.danger("Clean Burp Project Data");
        cleanButton.setToolTipText(Tooltips.text(CLEAN_HINT));
        cleanButton.addActionListener(event -> cleanBurpProjectData());
        StyledButton refreshUsage = StyledButton.neutral("Refresh size");
        refreshUsage.addActionListener(event -> refreshProjectDataUsage());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        buttons.add(refreshUsage);
        buttons.add(cleanButton);
        JPanel section = new JPanel(new BorderLayout(0, 8));
        section.add(storageUsageLabel, BorderLayout.NORTH);
        section.add(buttons, BorderLayout.CENTER);
        return Section.stack(
                Section.of("Project data", "Size of Corestra data in this Burp project, and deleting all of it.", section),
                Section.of("Recovered data", "Saved data Corestra could not read (for example written by a newer version)"
                        + " was moved aside instead of being lost. Restore puts it back through the import preview.",
                        buildRecoveredSection()));
    }

    private final javax.swing.table.DefaultTableModel recoveredModel =
            new javax.swing.table.DefaultTableModel(new Object[]{"Moved aside", "What", "Size"}, 0) {
                @Override public boolean isCellEditable(int row, int column) { return false; }
            };
    private final javax.swing.JTable recoveredTable = new javax.swing.JTable(recoveredModel);
    private List<ProjectDataMaintenanceService.RecoveredDocument> recoveredRows = List.of();

    private JComponent buildRecoveredSection() {
        recoveredTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        recoveredTable.setPreferredScrollableViewportSize(new java.awt.Dimension(620, 120));
        recoveredTable.getColumnModel().getColumn(0).setPreferredWidth(140);
        recoveredTable.getColumnModel().getColumn(1).setPreferredWidth(360);
        recoveredTable.getColumnModel().getColumn(2).setPreferredWidth(90);
        dev.nquangit.corestra.ui.component.RowActions.on(recoveredTable)
                .edit("Restore…", () -> selectedRecovered().ifPresent(this::restoreRecovered))
                .item("Export to file…", () -> selectedRecovered().ifPresent(this::exportRecovered))
                .remove(() -> selectedRecovered().ifPresent(this::deleteRecovered))
                .install();
        recoveredTable.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && recoveredTable.isShowing()) {
                refreshRecovered();
            }
        });
        return dev.nquangit.corestra.ui.component.EmptyHint.wrap(recoveredTable,
                "Nothing was moved aside. Right-click a row to restore, export or delete it.");
    }

    /** Recovered documents and the undo point are read with the storage size, off the EDT (the snapshot can be large). */
    private void refreshRecovered() {
        refreshProjectDataUsage();
    }

    private void showRecovered(List<ProjectDataMaintenanceService.RecoveredDocument> documents) {
        recoveredRows = documents;
        recoveredModel.setRowCount(0);
        for (var document : recoveredRows) {
            recoveredModel.addRow(new Object[]{document.atMillis() < 0 ? "Earlier" : DATE_FORMAT.format(new Date(document.atMillis())),
                    document.what() + (document.section() == null ? " (export only)" : ""),
                    ProjectDataMaintenanceService.formatBytes(document.bytes())});
        }
    }

    private java.util.Optional<ProjectDataMaintenanceService.RecoveredDocument> selectedRecovered() {
        int row = recoveredTable.getSelectedRow();
        return row < 0 || row >= recoveredRows.size() ? java.util.Optional.empty()
                : java.util.Optional.of(recoveredRows.get(recoveredTable.convertRowIndexToModel(row)));
    }

    private void restoreRecovered(ProjectDataMaintenanceService.RecoveredDocument document) {
        if (document.section() == null) {
            MessageDialogs.showMessageDialog(this, document.what() + " cannot be restored here. Export it to a file to keep it.",
                    "Restore", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        preview("Restore " + document.what(), "the copy of " + document.what() + " moved aside"
                + (document.atMillis() < 0 ? "" : " on " + DATE_FORMAT.format(new Date(document.atMillis()))),
                () -> projectSerializer.readStoredSection(document.section(), recoveredText(document)));
    }

    private String recoveredText(ProjectDataMaintenanceService.RecoveredDocument document) {
        String text = dataMaintenanceService.recoveredText(document);
        if (text == null) throw new IllegalStateException("The copy of " + document.what() + " is no longer stored.");
        return text;
    }

    private void exportRecovered(ProjectDataMaintenanceService.RecoveredDocument document) {
        export(document.what().replaceAll("[^a-zA-Z0-9._-]", "-") + "-recovered.json", () -> () -> recoveredText(document),
                "Recovered " + document.what() + " exported.");
    }

    private void deleteRecovered(ProjectDataMaintenanceService.RecoveredDocument document) {
        if (MessageDialogs.showConfirmDialog(this, "Delete this copy of " + document.what() + "? It cannot be recovered.",
                "Delete recovered data", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) return;
        dataMaintenanceService.deleteRecovered(document);
        refreshRecovered();
        refreshProjectDataUsage();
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
            profileVariablesPage.reload();
            throttleConcurrent.setValue(currentSettings.throttle().maxConcurrent());
            throttleDelay.setValue((int) currentSettings.throttle().minDelayMillis());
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
        // Flow changes are also published from run threads (last responses); Swing and countedFlows stay on the EDT.
        if (!javax.swing.SwingUtilities.isEventDispatchThread()) {
            javax.swing.SwingUtilities.invokeLater(this::refreshStats);
            return;
        }
        List<FlowDefinition> flows = controller.flows();
        if (flows.equals(countedFlows)) return;
        countedFlows = flows;
        statsLabel.setText(stats(flows));
    }

    /** "Flows · Steps · Rules": extract and inject rules of the steps and of each flow's settings. */
    static String stats(List<FlowDefinition> flows) {
        int stepCount = flows.stream().mapToInt(f -> f.steps().size()).sum();
        int ruleCount = flows.stream().mapToInt(f -> f.rules().sharedExtractRules().size()
                + f.rules().sharedInjectRules().size()
                + f.steps().stream().mapToInt(s -> s.extractRules().size() + s.injectRules().size()).sum()).sum();
        return "Flows: " + flows.size() + "   •   Steps: " + stepCount + "   •   Rules: " + ruleCount;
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
            @Override protected StoredState doInBackground() {
                return new StoredState(dataMaintenanceService.storageUsage(), dataMaintenanceService.recovered(),
                        importService.lastImport(undoStore));
            }
            @Override protected void done() {
                if (closed) return;
                try {
                    StoredState state = get();
                    showRecovered(state.recovered());
                    showUndo(state.undo());
                    var usage = state.usage();
                    usageText = "Current Corestra data: "
                            + ProjectDataMaintenanceService.formatBytes(usage.serializedStringBytes())
                            + (usage.complete() ? "" : " (partial)")
                            + " in " + usage.entryCount() + " project entries";
                    storageUsageLabel.setToolTipText(Tooltips.text("UTF-8 bytes of current persisted strings, including recovery data. "
                            + "Unmeasured non-string entries: " + usage.unmeasuredEntryCount()
                            + "; read failures: " + usage.readFailureCount()
                            + ". Excludes Burp history/Logger traffic, container overhead, previous writes and physical disk usage."));
                } catch (Exception exception) {
                    usageText = "Corestra data size unavailable: " + reason(exception);
                } finally {
                    if (busy == null) storageUsageLabel.setText(usageText);
                    usageWorker = null;
                    if (usageRefreshPending) refreshProjectDataUsage();
                }
            }
        };
        usageWorker.execute();
    }

    /** Measures, confirms, then deletes off the EDT; the button stays disabled until it is done. */
    private void cleanBurpProjectData() {
        setBusy("Measuring Corestra data…");
        new javax.swing.SwingWorker<ProjectDataMaintenanceService.StorageUsage, Void>() {
            @Override protected ProjectDataMaintenanceService.StorageUsage doInBackground() {
                return dataMaintenanceService.storageUsage();
            }
            @Override protected void done() {
                try {
                    confirmAndClean(get());
                } catch (Exception failed) {
                    cleanupFailed(reason(failed));
                }
            }
        }.execute();
    }

    private void confirmAndClean(ProjectDataMaintenanceService.StorageUsage usage) {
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
            setBusy(null);
            refreshProjectDataUsage();
            return;
        }
        cleanProjectData();
    }

    /** Idle checks, sessions (off the EDT: they wait for running logins), flows, then the stored documents. */
    void cleanProjectData() {
        setBusy("Deleting Corestra data…");
        try {
            beforeProjectDataClear.run();
        } catch (RuntimeException exception) {
            cleanupFailed(exception.getMessage());
            return;
        }
        new javax.swing.SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() {
                clearSessions.run();
                return null;
            }
            @Override protected void done() {
                try {
                    get();
                } catch (Exception exception) {
                    cleanupFailed(reason(exception));
                    return;
                }
                clearFlowsAndDocuments();
            }
        }.execute();
    }

    private void cleanupFailed(String reason) {
        setBusy(null);
        showError("Cleanup failed: " + reason);
        refreshProjectDataUsage();
    }

    private void clearFlowsAndDocuments() {
        if (closed) return;
        try {
            beforeProjectDataClear.run(); // a run may have started while the sessions waited for a login
            clearManual.run();
            // The flow list's listeners update Swing: on the EDT.
            for (FlowDefinition flow : new ArrayList<>(controller.flows())) {
                controller.removeFlow(flow);
            }
        } catch (RuntimeException exception) {
            cleanupFailed(exception.getMessage() + "\n\nSession Handler profiles are already deleted."
                    + " Clean again to delete the rest.");
            return;
        }
        new javax.swing.SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() {
                accessRepository.replaceWith(AccessWorkspaceDocument.empty());
                sessionRepository.clear();
                if (watchRepository != null) watchRepository.clear();
                metadataRepo.clear();
                settingsRepo.clear();
                dataMaintenanceService.clearAllProjectData();
                return null;
            }
            @Override protected void done() {
                setBusy(null);
                try {
                    get();
                    currentMeta = ProjectMetadata.createNew();
                    currentSettings = ProjectSettings.defaults();
                    refreshAll();
                    refreshRecovered();
                    accessRefreshCallback.run();
                    CorestraLog.info(CorestraLog.Area.STORAGE, "Danger Zone", "All Corestra project data was deleted", "");
                    MessageDialogs.showMessageDialog(ProjectPanel.this,
                            "Corestra project data was removed. UI preferences outside project data were preserved.",
                            "Project Data Cleaned", JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception exception) {
                    showError("Cleanup failed: " + reason(exception));
                    refreshProjectDataUsage();
                }
            }
        }.execute();
    }

    // ── Export project ────────────────────────────────────────────────────────

    private Runnable clearSessions = () -> { };
    private Runnable clearManual = () -> { };

    /** Runtime data the cleanup clears first: {@code sessions} runs off the EDT, then {@code manual} on it. */
    public void configureCleanup(Runnable sessions, Runnable manual) {
        clearSessions = Objects.requireNonNull(sessions, "sessions");
        clearManual = Objects.requireNonNull(manual, "manual");
    }

    private FlowWorkspaceController manualController;
    private Runnable manualIdleCheck = () -> { };

    /** Includes isolated manual drafts in project import/export and checks that no manual send is active. */
    public void configureManualWorkspace(FlowWorkspaceController controller, Runnable idleCheck,
                                         java.util.function.Consumer<java.util.Set<String>> afterWrite) {
        manualController = Objects.requireNonNull(controller); manualIdleCheck = Objects.requireNonNull(idleCheck);
        manualAfterWrite = Objects.requireNonNull(afterWrite);
    }

    /** Told the manual flows an import or undo left as they were: only those keep their results. */
    private java.util.function.Consumer<java.util.Set<String>> manualAfterWrite = unchanged -> { };

    private List<FlowDefinition> manualFlows() {
        return manualController == null ? List.of() : manualController.flows();
    }

    private WatchRepository watchRepository;

    /** Includes Watch definitions in project import/export and project-data cleanup. */
    public void configureWatches(WatchRepository repository) {
        watchRepository = Objects.requireNonNull(repository, "repository");
    }

    private void exportProject() {
        String defaultName = currentMeta.name().isBlank() ? "corestra-project"
                : currentMeta.name().replaceAll("[^a-zA-Z0-9._-]", "-");
        export(defaultName + ".json", () -> {
            currentMeta = currentMeta.withUpdatedAtEpochMillis(System.currentTimeMillis());
            metadataRepo.save(currentMeta);
            refreshTimestamps();
            currentSettings = settingsRepo.load();
            ProjectDocument doc = currentDocument();
            return () -> projectSerializer.serializeProject(doc);
        }, "Project exported successfully. Secrets are included.");
    }

    /** Asks for the file, takes what to write on the EDT ({@code capture}), then builds the text and writes it off it. */
    private void export(String defaultName, java.util.function.Supplier<Callable<String>> capture, String successMessage) {
        if (refusedWhileBusy()) return;
        JFileChooser chooser = jsonChooser(JFileChooser.SAVE_DIALOG);
        chooser.setSelectedFile(new File(defaultName));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        exportTo(chooser.getSelectedFile(), capture.get(), successMessage);
    }

    void exportTo(File file, Callable<String> text, String successMessage) {
        transfer("Exporting " + file.getName() + "…", "Export failed: ", () -> {
            writeAtomically(file.toPath(), text.call());
            return null;
        }, done -> MessageDialogs.showMessageDialog(this, successMessage, "Done", JOptionPane.INFORMATION_MESSAGE));
    }

    // ── One transfer at a time, off the EDT ───────────────────────────────────

    private List<StyledButton> transferButtons = List.of();
    private final JLabel transferStatus = new JLabel(" ");
    private String busy;
    private String usageText = " ";
    private boolean undoAvailable;

    /** {@code doing} = what runs now (imports, exports, undo and cleanup wait for each other), null = nothing. */
    private void setBusy(String doing) {
        busy = doing;
        transferStatus.setText(doing == null ? " " : doing);
        storageUsageLabel.setText(doing == null ? usageText : doing);
        String reason = doing == null ? null : "Wait: " + doing;
        for (StyledButton button : transferButtons) {
            button.setEnabled(doing == null);
            button.setToolTipText(Tooltips.text(reason));
        }
        undoImportBtn.setEnabled(doing == null && undoAvailable);
        undoImportBtn.setToolTipText(Tooltips.text(reason));
        cleanButton.setEnabled(doing == null);
        cleanButton.setToolTipText(Tooltips.text(doing == null ? CLEAN_HINT : reason));
    }

    private boolean refusedWhileBusy() {
        if (busy != null) showError("Wait for this to finish first: " + busy);
        return busy != null;
    }

    /** Runs {@code work} off the EDT, then {@code then} on it; an error is shown as {@code failed} + its reason. */
    private <T> void transfer(String doing, String failed, Callable<T> work, java.util.function.Consumer<T> then) {
        setBusy(doing);
        new javax.swing.SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception {
                return work.call();
            }

            @Override protected void done() {
                if (closed) return;
                setBusy(null);
                refreshRecovered(); // size and undo point as the work left them
                T result;
                try {
                    result = get();
                } catch (Exception exception) {
                    showError(failed + reason(exception));
                    return;
                }
                then.accept(result);
            }
        }.execute();
    }

    /** Why a background task failed, in words. */
    static String reason(Exception failure) {
        Throwable cause = failure instanceof java.util.concurrent.ExecutionException && failure.getCause() != null
                ? failure.getCause() : failure;
        String message = cause.getMessage();
        // The message of an Error or a file exception is only a detail ("Java heap space", a path).
        return message == null || message.isBlank() ? cause.getClass().getSimpleName()
                : cause instanceof Error || cause instanceof java.nio.file.FileSystemException
                ? cause.getClass().getSimpleName() + ": " + message : message;
    }

    // ── Import ────────────────────────────────────────────────────────────────

    private final ProjectImportService importService;
    private final ProjectImportService.UndoStore undoStore;
    private final StyledButton undoImportBtn = StyledButton.neutral("Undo last import");
    private final JLabel undoImportLabel = new JLabel(" ");

    /** Project data as it is now, every section. */
    private ProjectDocument currentDocument() {
        AccessWorkspaceDocument access = accessRepository.snapshotDocument();
        ProjectDocument doc = new ProjectDocument(1, currentMeta, settingsRepo.load(), controller.flows(),
                access.workspace(), access.evidence(), access.latestSummary().orElse(null), access.reportDrafts(),
                sessionRepository.loadProfiles());
        if (manualController != null) doc = doc.withManualFlows(manualController.flows());
        if (watchRepository != null) doc = doc.withWatches(watchRepository.load());
        return doc.withExtras(dataMaintenanceService.extras());
    }

    /** Writes import results to the live repositories, section by section. */
    private final ProjectImportService.Workspace workspace = new ProjectImportService.Workspace() {
        // As checked, then as written: a login or live token stored after that is newer than the import and is kept.
        private List<dev.nquangit.corestra.session.SessionProfile> knownSessions = List.of();
        private Map<String, dev.nquangit.corestra.auth.AuthProfile> knownAuth = Map.of();

        @Override public ProjectDocument current() {
            return currentDocument();
        }

        @Override public void write(ProjectDocument document, Set<ProjectSection> sections) {
            for (ProjectSection section : sections) {
                switch (section) {
                    case SETTINGS -> settingsRepo.save(document.settings());
                    case FLOWS -> controller.replaceAll(document.flows());
                    case MANUAL_FLOWS -> { if (manualController != null) manualController.replaceAll(document.manualFlows()); }
                    case ACCESS -> knownAuth = accessRepository.replaceWith(document.accessDocument(), knownAuth);
                    case SESSIONS -> knownSessions = sessionRepository.replaceProfiles(document.sessionProfiles(), knownSessions);
                    case WATCHES -> { if (watchRepository != null) watchRepository.save(document.watches()); }
                    case EXTRAS -> dataMaintenanceService.writeExtras(document.extras());
                }
            }
        }

        /** One EDT event: the writes tell Swing listeners, and no user action can come between check and write
         *  (a proxy or scheduler thread can: see {@code knownSessions}). */
        @Override public void inOneStep(Runnable check, Runnable write) {
            try {
                javax.swing.SwingUtilities.invokeAndWait(() -> {
                    if (closed) throw new IllegalStateException("Corestra was unloaded, so nothing was written.");
                    manualIdleCheck.run(); // a run may have started since the import was prepared
                    knownSessions = sessionRepository.loadProfiles();
                    knownAuth = accessRepository.snapshotDocument().workspace().authProfiles();
                    check.run();
                    List<FlowDefinition> manualBefore = manualFlows();
                    try {
                        write.run();
                    } finally {
                        showImported(manualBefore);
                    }
                });
            } catch (java.lang.reflect.InvocationTargetException failed) {
                if (failed.getCause() instanceof Error error) throw error;
                throw (RuntimeException) failed.getCause();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Stopped while waiting to write; check the data before going on.", interrupted);
            }
        }
    };

    /** A view that cannot refresh must not make written data look like a failed import. */
    private void showImported(List<FlowDefinition> manualBefore) {
        try {
            afterImportWrite(manualBefore);
        } catch (RuntimeException failed) {
            CorestraLog.error(CorestraLog.Area.STORAGE, "Project import", "A view could not show the new data",
                    CorestraLog.describe(failed));
            javax.swing.SwingUtilities.invokeLater(() -> showError("A view could not show the new data: " + reason(failed)
                    + "\nReload Corestra to see it."));
        }
    }

    private void importProject() {
        importFile("Import Project");
    }

    /** A flow-only file, or a project file (its other sections can be kept). */
    private void importFlows() {
        importFile("Import Flow(s)");
    }

    private void importFile(String title) {
        if (refusedWhileBusy() || !idle()) return;
        JFileChooser chooser = jsonChooser(JFileChooser.OPEN_DIALOG);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        importFrom(title, chooser.getSelectedFile());
    }

    void importFrom(String title, File file) {
        preview(title, file.getName(), () -> {
            String json;
            try {
                json = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            } catch (java.nio.charset.CharacterCodingException notText) {
                throw new IllegalStateException("The file is not UTF-8 text");
            }
            ProjectSerializer.ParsedProject parsed = projectSerializer.readProject(json);
            if (parsed.present().isEmpty()) throw new IllegalStateException("The file holds no Corestra data");
            return parsed;
        });
    }

    /** What the preview dialog opens with. */
    private record Prepared(ProjectSerializer.ParsedProject parsed, ProjectImportService.Plan first,
                            java.util.Optional<ProjectImportService.UndoPoint> olderUndo) { }

    /** Reads the data, shows the import preview; on OK, snapshots the sections it changes and writes them. */
    private void preview(String title, String origin, Callable<ProjectSerializer.ParsedProject> read) {
        if (refusedWhileBusy()) return;
        ProjectDocument local = currentDocument();
        transfer("Reading " + origin + "…", "Nothing was imported from " + origin + ". ", () -> {
            ProjectSerializer.ParsedProject parsed = read.call();
            ProjectImportService.Plan first;
            try {
                first = importService.plan(parsed, local, Map.of());
            } catch (RuntimeException shownInThePreview) {
                first = null; // the preview computes it again and says why it fails; other choices may work
            }
            return new Prepared(parsed, first, importService.lastImport(undoStore));
        }, prepared -> previewAndApply(title, origin, local, prepared));
    }

    private void previewAndApply(String title, String origin, ProjectDocument local, Prepared prepared) {
        ImportPreviewPanel preview = new ImportPreviewPanel(origin, prepared.parsed(),
                modes -> importService.plan(prepared.parsed(), local, modes), prepared.first(),
                prepared.olderUndo().map(point -> DATE_FORMAT.format(new Date(point.atMillis()))).orElse(null));
        if (!FormDialogs.showForm(this, preview, title, "import.preview")) return;
        ProjectImportService.Plan plan = preview.plan();
        if (plan.changed().isEmpty() || !idle()) return;
        transfer("Importing " + origin + "…", "", () -> {
            importService.apply(prepared.parsed(), plan, workspace, undoStore);
            return null;
        }, done -> transferStatus.setText("Imported " + origin + "."));
    }

    private void undoImport() {
        if (refusedWhileBusy() || !idle()) return;
        transfer("Reading the copy kept before the last import…", "", () -> importService.lastImport(undoStore), point -> {
            if (point.isEmpty()) {
                showError("There is no import to undo.");
                return;
            }
            String sections = String.join(", ", point.get().sections().stream().map(ProjectSection::label).toList());
            if (MessageDialogs.showConfirmDialog(this, "Put back " + sections + " as they were before the import of "
                            + DATE_FORMAT.format(new Date(point.get().atMillis())) + "? Changes made since then in those sections are lost.",
                    "Undo last import", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) return;
            transfer("Putting back " + sections + "…", "", () -> {
                importService.undo(workspace, undoStore);
                return null;
            }, done -> transferStatus.setText("Put back " + sections + "."));
        });
    }

    /** Import and Undo refuse while an Access plan or a Manual Testing send runs. */
    private boolean idle() {
        try {
            manualIdleCheck.run();
            return true;
        } catch (RuntimeException busy) {
            showError(busy.getMessage());
            return false;
        }
    }

    private void afterImportWrite(List<FlowDefinition> manualBefore) {
        currentSettings = settingsRepo.load();
        refreshSettingsControls();
        touchProject();
        refreshStats();
        refreshRecovered();
        accessRefreshCallback.run();
        manualAfterWrite.accept(manualFlows().stream().filter(manualBefore::contains).map(FlowDefinition::id)
                .collect(java.util.stream.Collectors.toSet()));
    }

    private void showUndo(java.util.Optional<ProjectImportService.UndoPoint> point) {
        undoAvailable = point.isPresent();
        undoImportBtn.setEnabled(busy == null && undoAvailable);
        undoImportLabel.setText(point.map(p -> "Import of " + DATE_FORMAT.format(new Date(p.atMillis())) + ": "
                + String.join(", ", p.sections().stream().map(ProjectSection::label).toList())).orElse("No import to undo"));
    }

    // ── Export flows ──────────────────────────────────────────────────────────

    private void exportFlows() {
        if (refusedWhileBusy()) return;
        List<FlowDefinition> all = controller.flows();
        if (all.isEmpty()) {
            MessageDialogs.showMessageDialog(this, "No flows to export.", "Export Flow(s)", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        List<FlowDefinition> selected = showFlowSelectDialog(all);
        if (selected == null || selected.isEmpty()) return;

        export("flows-export.json", () -> () -> projectSerializer.serializeFlows(selected), selected.size() + " flow(s) exported.");
    }

    // ── Multi-select dialog ───────────────────────────────────────────────────

    private List<FlowDefinition> showFlowSelectDialog(List<FlowDefinition> flows) {
        List<String> labels = flowLabels(flows);
        List<Integer> every = java.util.stream.IntStream.range(0, flows.size()).boxed().toList();
        JPanel form = new JPanel(new BorderLayout());
        CheckList<Integer> list = new CheckList<>(every, every, labels::get,
                ticked -> FormDialogs.blockOk(form, ticked.isEmpty() ? "Tick at least one flow" : null));
        form.add(list);
        if (!FormDialogs.showForm(this, FormDialogs.pickOnly(form), "Select Flows to Export")) return null;
        return list.ticked().stream().map(flows::get).toList();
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

    private void showError(String message) {
        MessageDialogs.showMessageDialog(this, message, "Error", JOptionPane.ERROR_MESSAGE);
    }
}
