package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.ConditionalCells;
import dev.nquangit.corestra.ui.component.AwsSigV4Form;
import dev.nquangit.corestra.ui.component.EmptyHint;

import dev.nquangit.corestra.ui.component.UniqueLabels;

import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.ui.component.LiveResendFields;
import dev.nquangit.corestra.access.auth.analysis.AuthProviderFlowAnalyzer;
import dev.nquangit.corestra.ui.component.StableSidebarSplitPane;

import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.session.SessionAuthConfig;
import dev.nquangit.corestra.session.SessionAuthSource;
import dev.nquangit.corestra.session.SessionAuthenticationResult;
import dev.nquangit.corestra.session.SessionCriterionType;
import dev.nquangit.corestra.session.SessionExtractionRule;
import dev.nquangit.corestra.session.SessionInjectionRule;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfileChangeEvent;
import dev.nquangit.corestra.session.SessionProfileChangeType;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionSchedulerConfig;
import dev.nquangit.corestra.session.SessionScope;
import dev.nquangit.corestra.session.SessionScopeMode;
import dev.nquangit.corestra.session.SessionState;
import dev.nquangit.corestra.ui.component.StyledButton;

import javax.swing.DropMode;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.TransferHandler;
import java.awt.Color;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import dev.nquangit.corestra.ui.component.UiTheme;
import javax.swing.AbstractCellEditor;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultCellEditor;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableModel;
import javax.swing.table.TableCellEditor;
import javax.swing.table.TableColumn;
import dev.nquangit.corestra.access.auth.AuthRetryPolicy;
import dev.nquangit.corestra.ui.access.AuthOutcomeRulesTable;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Swing editor for project-level Session Handler profiles and global state.
 */
public final class SessionHandlerPanel extends JPanel {
    private static final String[] COMMON_TOOL_TYPES = {"PROXY", "REPEATER", "SCANNER", "INTRUDER", "EXTENSIONS"};
    private static final int INJECTION_TOOLS_COLUMN = 6;
    private static final int INJECTION_VALUE_COLUMN = 3;
    private static final int EXTRACTION_TOOLS_COLUMN = 8;
    private static final DateTimeFormatter STATE_UPDATED_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z");

    private static final String INJECTION_TAB_TIP =
            "Rules that write this profile's session into matching requests.";
    private static final String EXTRACTION_TAB_TIP =
            "Rules that update this profile's session state from live traffic.";

    private final SessionManager sessionManager;
    private final Supplier<List<FlowDefinition>> flowsSupplier;
    private final DefaultListModel<SessionProfile> profileListModel = new DefaultListModel<>();
    private final JList<SessionProfile> profileList = new JList<>(profileListModel);
    private final JTextField nameField = new JTextField();
    private final JCheckBox enabledCheck = new JCheckBox("Enabled");
    private final JComboBox<AuthSourceMode> authSourceCombo = new JComboBox<>(AuthSourceMode.values());
    private final JComboBox<AuthProfileOption> linkedAuthProfileCombo = new JComboBox<>();
    private final JComboBox<FlowOption> authFlowCombo = new JComboBox<>();
    private final JTextField ttlField = new JTextField();
    private final JComboBox<AuthRetryPolicy> reloginPolicyCombo = new JComboBox<>(
            new AuthRetryPolicy[]{AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, AuthRetryPolicy.NO_RETRY});
    private final AuthOutcomeRulesTable failureRulesTable = new AuthOutcomeRulesTable("Failure Rules", List.of(), false);
    private final LiveResendFields liveResendFields = new LiveResendFields(this::saveCurrentProfileAfterStoppingEditors);
    private final JPanel standaloneReloginSection = new JPanel(new BorderLayout(0, 6));
    private final JLabel linkedReloginHint = new JLabel("Re-login and live resend follow the linked Auth Provider (Failure Rules, Target retry, Live resend).");
    private final JComboBox<SessionScopeMode> scopeModeCombo = new JComboBox<>(SessionScopeMode.values());
    private final JCheckBox schedulerEnabledCheck = new JCheckBox("Scheduled re-auth");
    private final JTextField schedulerIntervalField = new JTextField();
    private final JCheckBox schedulerStartupCheck = new JCheckBox("Run at startup");
    private final SessionScopeTableModel criteriaModel = new SessionScopeTableModel();
    private final JLabel scopeLogicHint = new JLabel();
    private ProjectSettingsRepository settingsRepository;
    private final DefaultTableModel injectionModel = injectionTableModel();
    private final DefaultTableModel extractionModel = extractionTableModel();
    private final DefaultTableModel stateModel = nonEditableModel("Key", "Value", "Updated");
    private final JTable criteriaTable = new JTable(criteriaModel);
    private final SessionScopeEditorPanel scopeEditor = new SessionScopeEditorPanel(
            criteriaModel, criteriaTable, this::changeScopeRows);
    private final JTable injectionTable = new JTable(injectionModel);
    private final JTable extractionTable = new JTable(extractionModel);
    private final JTable stateTable = new JTable(stateModel);
    private final JTabbedPane editorTabs = new JTabbedPane();
    private final JComboBox<BindChoice> bindCombo = new JComboBox<>();
    private final JButton resetBindButton = new JButton(new ResetIcon());
    private final JButton releaseButton = StyledButton.neutral("Release");
    private final JLabel bindLabel = new JLabel("Session");
    private final JLabel bindStatus = new JLabel(" ");
    private final JPanel bindStrip = new JPanel(new BorderLayout(8, 0));
    private boolean bindUpdating;
    private JPanel injectionTab;
    private JPanel extractionTab;
    private final JLabel statusLabel = new JLabel(" ");
    private final JButton runAuthButton = StyledButton.success("Run Auth Now");
    private final JButton maintainAuthButton = StyledButton.neutral("Maintain Session Now");
    private final Consumer<SessionProfileChangeEvent> profileChangeListener = this::handleProfileChange;
    private final AtomicBoolean stateRefreshQueued = new AtomicBoolean();
    private boolean refreshing;
    private boolean saving;
    private String loadedProfileId = "";
    private volatile String queuedStateRefreshProfileId = "";

    /**
     * Creates a Session Handler panel.
     *
     * @param sessionManager session manager
     * @param flowsSupplier current Flowise flows supplier
     */
    public SessionHandlerPanel(SessionManager sessionManager, Supplier<List<FlowDefinition>> flowsSupplier) {
        this(sessionManager, flowsSupplier, null);
    }

    /** Creates Session Handler with project-wide Send with session settings. */
    public SessionHandlerPanel(SessionManager sessionManager, Supplier<List<FlowDefinition>> flowsSupplier,
                               ProjectSettingsRepository settingsRepository) {
        super(new BorderLayout());
        this.sessionManager = Objects.requireNonNull(sessionManager, "sessionManager");
        this.flowsSupplier = Objects.requireNonNull(flowsSupplier, "flowsSupplier");
        this.settingsRepository = settingsRepository;
        setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        installTableEditors();
        add(new StableSidebarSplitPane(buildProfileSide(), buildEditor(), 200), BorderLayout.CENTER);
        wireListeners();
        sessionManager.addProfileChangeListener(profileChangeListener);
        refreshProfiles(SessionProfile.GENERAL_ID);
    }

    /**
     * Reloads profiles and flow options from the backing manager.
     */
    public void refreshProfiles() {
        SessionProfile selected = profileList.getSelectedValue();
        refreshProfiles(selected == null ? SessionProfile.GENERAL_ID : selected.id());
    }

    private void installTableEditors() {
        criteriaTable.getColumnModel().getColumn(0)
                .setCellEditor(new DefaultCellEditor(new JComboBox<>(SessionCriterionType.values())));
        injectionTable.getColumnModel().getColumn(1)
                .setCellEditor(new DefaultCellEditor(new JComboBox<>(InjectRule.Target.values())));
        injectionTable.getColumnModel().getColumn(4)
                .setCellEditor(new DefaultCellEditor(new JComboBox<>(InjectRule.WriteStrategy.values())));
        injectionTable.getColumnModel().getColumn(INJECTION_VALUE_COLUMN)
                .setCellEditor(new SessionVariableTemplateCellEditor(
                        injectionModel,
                        extractionModel,
                        this::selectedInjectionVariableTemplates,
                        this::selectedInjectionVariableNamespace));
        injectionTable.getColumnModel().getColumn(INJECTION_VALUE_COLUMN)
                .setCellRenderer(new InjectionValueCellRenderer());
        extractionTable.getColumnModel().getColumn(1)
                .setCellEditor(new DefaultCellEditor(new JComboBox<>(ExtractRule.SourceSide.values())));
        extractionTable.getColumnModel().getColumn(2)
                .setCellEditor(new DefaultCellEditor(new JComboBox<>(ExtractRule.ExtractorType.selectableValues())));
        extractionTable.getColumnModel().getColumn(4)
                .setCellEditor(new DefaultCellEditor(new JComboBox<>(ExtractRule.RegexSource.values())));
        ConditionalCells.install(injectionTable, 2, row -> injectionCellUsed(injectionModel, row, 2), null,
                row -> switch (enumValue(InjectRule.Target.class, cellText(injectionModel, row, 1), InjectRule.Target.REQUEST_HEADER)) {
                    case REQUEST_HEADER -> "Header name";
                    case REQUEST_COOKIE -> "Cookie name";
                    case REQUEST_QUERY_PARAMETER -> "Query parameter name";
                    case REQUEST_FORM_FIELD -> "Form field name";
                    case REQUEST_JSON_PATH -> "JSON path, for example user.token or $..token";
                    default -> "Regex to replace";
                });
        ConditionalCells.install(injectionTable, 4, row -> injectionCellUsed(injectionModel, row, 4), null,
                row -> "What to do when the target already exists");
        ConditionalCells.install(extractionTable, 3, row -> extractionCellUsed(extractionModel, row, 3), null,
                row -> switch (enumValue(ExtractRule.ExtractorType.class, cellText(extractionModel, row, 2), ExtractRule.ExtractorType.HEADER)) {
                    case HEADER -> "Header name";
                    case COOKIE -> "Cookie name";
                    case JSON_PATH -> "JSON path, for example data.accessToken or $.items[?(@.active)].id";
                    default -> "Regex; the Group column picks the capture group";
                });
        ConditionalCells.install(extractionTable, 4, row -> extractionCellUsed(extractionModel, row, 4), null,
                row -> "Message part the regex searches");
        ConditionalCells.install(extractionTable, 5, row -> extractionCellUsed(extractionModel, row, 5), null,
                row -> "Capture group (0 = whole match)");
        installToolEditor(injectionTable.getColumnModel().getColumn(INJECTION_TOOLS_COLUMN));
        installToolEditor(extractionTable.getColumnModel().getColumn(EXTRACTION_TOOLS_COLUMN));
    }

    private void installToolEditor(TableColumn column) {
        column.setCellEditor(new ToolSourceCellEditor(this));
        column.setCellRenderer(new ToolSourceCellRenderer());
    }

    private JPanel buildProfileSide() {
        profileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        profileList.setCellRenderer(new ProfileCellRenderer());
        profileList.setToolTipText("Right-click to add, rename, bind or delete profiles. Drag to reorder.");
        // TransferHandler, not a mouse listener: a press must keep selecting the profile.
        if (!java.awt.GraphicsEnvironment.isHeadless()) profileList.setDragEnabled(true);
        profileList.setDropMode(DropMode.INSERT);
        profileList.setTransferHandler(new ProfileReorderHandler());
        RowActions.on(profileList)
                .add("Add profile", this::addProfile)
                .edit("Rename", this::focusNameField)
                .item("Duplicate", this::duplicateSelectedProfile)
                .item("Bind to session…", this::openBindSelector)
                .item("Unbind / back to own session", this::unbindSelectedProfile)
                .item("Move up", KeyStroke.getKeyStroke(KeyEvent.VK_UP, InputEvent.ALT_DOWN_MASK), () -> moveSelectedProfile(-1))
                .item("Move down", KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, InputEvent.ALT_DOWN_MASK), () -> moveSelectedProfile(1))
                .remove("Delete profile", this::deleteSelectedProfile)
                .clearAll("session profiles", this::deleteAllProfiles)
                .install();

        JPanel side = new JPanel(new BorderLayout(0, 4));
        side.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 4));
        side.add(new JLabel("Session profiles"), BorderLayout.NORTH);
        side.add(new JScrollPane(profileList), BorderLayout.CENTER);
        side.add(new WrappedText("Drag to reorder (Alt+↑/↓): the first enabled profile whose scope matches wins."
                + " General stays on top as the fallback."), BorderLayout.SOUTH);
        return side;
    }

    private JPanel buildEditor() {
        JTabbedPane tabs = editorTabs;
        injectionTab = buildRuleTab(injectionTable, injectionModel, this::addInjectionRule,
                this::removeSelectedInjectionRule);
        extractionTab = buildRuleTab(extractionTable, extractionModel, this::addExtractionRule,
                this::removeSelectedExtractionRule);
        tabs.addTab("General", buildGeneralTab());
        tabs.addTab("Scope", buildScopeTab());
        tabs.addTab("Injection", injectionTab);
        tabs.addTab("Extraction", extractionTab);
        tabs.addTab("Scheduler", buildSchedulerTab());
        tabs.addTab("State", buildStateTab());
        tabs.setToolTipTextAt(2, INJECTION_TAB_TIP);
        tabs.setToolTipTextAt(3, EXTRACTION_TAB_TIP);

        runAuthButton.addActionListener(event -> runSelectedAuthFlow(false));
        maintainAuthButton.addActionListener(event -> runSelectedAuthFlow(true));
        maintainAuthButton.setToolTipText("Use the provider's keep-alive flow when configured; otherwise run its existing auth policy.");

        JPanel actions = new JPanel();
        actions.setLayout(new BoxLayout(actions, BoxLayout.X_AXIS));
        actions.add(runAuthButton);
        actions.add(Box.createHorizontalStrut(4));
        actions.add(maintainAuthButton);
        actions.add(Box.createHorizontalStrut(8));
        actions.add(statusLabel);
        actions.add(Box.createHorizontalGlue());
        if (settingsRepository != null) {
            JButton choose = StyledButton.neutral("Send with session…");
            choose.setToolTipText("Project-wide: ask which existing session to use for matching live requests.");
            choose.addActionListener(event -> SessionSelectionSettingsDialog.open(this, settingsRepository));
            actions.add(choose);
        }
        statusLabel.setMinimumSize(new Dimension(0, 0));

        JPanel north = new JPanel(new BorderLayout(0, 4));
        north.add(actions, BorderLayout.NORTH);
        north.add(buildBindStrip(), BorderLayout.SOUTH);
        JPanel editor = new JPanel(new BorderLayout(0, 4));
        editor.add(north, BorderLayout.NORTH);
        editor.add(tabs, BorderLayout.CENTER);
        return editor;
    }

    private JPanel buildGeneralTab() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        JPanel nameRow = new JPanel(new BorderLayout(8, 0));
        nameRow.add(nameField, BorderLayout.CENTER);
        nameRow.add(enabledCheck, BorderLayout.EAST);
        addLabeled(panel, 0, "Name:", nameRow);
        addLabeled(panel, 1, "Authentication:", authSourceCombo);
        addLabeled(panel, 2, "Auth Profile:", buildLinkedAuthProfileSelector());
        JPanel flowRow = new JPanel(new BorderLayout(8, 0));
        flowRow.add(authFlowCombo, BorderLayout.CENTER);
        JPanel ttlRow = new JPanel(new BorderLayout(4, 0));
        ttlRow.add(new JLabel("TTL (s):"), BorderLayout.WEST);
        ttlField.setColumns(6);
        ttlRow.add(ttlField, BorderLayout.CENTER);
        flowRow.add(ttlRow, BorderLayout.EAST);
        addLabeled(panel, 3, "Auth flow:", flowRow);
        addLabeled(panel, 4, "", linkedReloginHint);
        addReloginSection(panel, 5);
        // Tiny weight: takes the spare height only while the re-login table is hidden, keeping the form top-aligned.
        GridBagConstraints filler = new GridBagConstraints();
        filler.gridy = 6;
        filler.weighty = 1e-6;
        panel.add(new JPanel(), filler);
        return panel;
    }

    private JPanel buildLinkedAuthProfileSelector() {
        JButton reload = StyledButton.neutral("Reload");
        reload.setToolTipText("Reload shared profiles from Authentication.");
        reload.addActionListener(event -> {
            AuthProfileOption selected = (AuthProfileOption) linkedAuthProfileCombo.getSelectedItem();
            refreshing = true; // rebuilding the items must not save a transient "None" (it would drop binds)
            try {
                refreshLinkedAuthProfileOptions(selected == null ? "" : selected.id());
            } finally {
                refreshing = false;
            }
            updateAuthSourceControls();
            saveCurrentProfileFromUi();
        });
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.add(linkedAuthProfileCombo, BorderLayout.CENTER);
        row.add(reload, BorderLayout.EAST);
        return row;
    }

    private JPanel buildScopeTab() {
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        top.add(new JLabel("Scope mode:"));
        top.add(scopeModeCombo);
        top.add(scopeLogicHint);
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        updateScopeRuleChoices();
        panel.add(top, BorderLayout.NORTH);
        panel.add(scopeEditor, BorderLayout.CENTER);
        return panel;
    }

    private void changeScopeRows(Runnable mutation) {
        stopEditing(criteriaTable);
        boolean wasRefreshing = refreshing;
        refreshing = true;
        try {
            mutation.run();
            updateScopeRuleChoices();
        } finally {
            refreshing = wasRefreshing;
        }
        saveCurrentProfileFromUi();
    }

    private void updateScopeRuleChoices() {
        scopeEditor.refresh();
        String hint;
        if (scopeModeCombo.getSelectedItem() != SessionScopeMode.CUSTOM) {
            hint = "Custom rules below are kept but ignored.";
        } else if (criteriaModel.getRowCount() == 0) {
            hint = "No conditions: applies to ALL requests.";
        } else if (criteriaModel.ruleNames().size() > 1) {
            hint = "Shared conditions + any one scope rule.";
        } else {
            hint = "Shared conditions only.";
        }
        scopeLogicHint.setText(hint);
    }

    private JPanel buildRuleTab(JTable table, DefaultTableModel model, Runnable addAction, Runnable removeAction) {
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        RowActions.on(table)
                .add("Add rule", addAction)
                .item("Duplicate", () -> duplicateSelectedRow(table))
                .remove(removeAction)
                .clearAll("rules", () -> {
                    stopEditing(table);
                    model.setRowCount(0);
                })
                .install();
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(EmptyHint.wrap(table, "No rules. Right-click to add one."), BorderLayout.CENTER);
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        return panel;
    }

    /** Linked profiles take injection/extraction from the Auth Profile only, so their rule tabs are hidden. */
    private void updateRuleTabs() {
        boolean linked = authSourceCombo.getSelectedItem() == AuthSourceMode.LINKED_AUTH_PROFILE;
        updateRuleTab(injectionTab, "Injection", 2, INJECTION_TAB_TIP, linked);
        updateRuleTab(extractionTab, "Extraction", editorTabs.indexOfComponent(injectionTab) < 0 ? 2 : 3,
                EXTRACTION_TAB_TIP, linked);
    }

    private void updateRuleTab(JPanel tab, String title, int index, String tip, boolean linked) {
        if (tab == null) return;
        int at = editorTabs.indexOfComponent(tab);
        if (linked) {
            if (at >= 0) editorTabs.removeTabAt(at);
        } else if (at < 0) {
            editorTabs.insertTab(title, null, tab, tip, Math.min(index, editorTabs.getTabCount()));
        }
    }

    private JPanel buildSchedulerTab() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        row.add(schedulerEnabledCheck);
        row.add(new JLabel("every"));
        schedulerIntervalField.setColumns(6);
        row.add(schedulerIntervalField);
        row.add(new JLabel("seconds"));
        row.add(schedulerStartupCheck);
        String tip = "With a linked provider's Keep-alive Flow the scheduler maintains the session;"
                + " otherwise it re-runs authentication. Keep the interval below the server timeout."
                + " TTL only marks auth stale and never sends requests.";
        schedulerEnabledCheck.setToolTipText(tip);
        schedulerIntervalField.setToolTipText(tip);
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        panel.add(row, BorderLayout.NORTH);
        return panel;
    }

    private JPanel buildStateTab() {
        stateTable.setFillsViewportHeight(true);
        JButton clearButton = StyledButton.danger("Clear state");
        clearButton.addActionListener(event -> clearSelectedState());
        JPanel controls = new JPanel();
        controls.setLayout(new BoxLayout(controls, BoxLayout.X_AXIS));
        controls.add(clearButton);
        controls.add(Box.createHorizontalGlue());

        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        panel.add(controls, BorderLayout.NORTH);
        panel.add(EmptyHint.wrap(stateTable,"No stored values yet."), BorderLayout.CENTER);
        return panel;
    }

    private void wireListeners() {
        profileList.addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                SessionProfile selected = profileList.getSelectedValue();
                if (!refreshing
                        && selected != null
                        && !loadedProfileId.isBlank()
                        && !selected.id().equals(loadedProfileId)
                        && !saveCurrentProfileAfterStoppingEditors()) {
                    selectProfileWithoutLoading(loadedProfileId);
                    return;
                }
                loadSelectedProfile();
            }
        });
        nameField.addActionListener(event -> saveCurrentProfileAfterStoppingEditors());
        nameField.addFocusListener(onFocusLost(this::saveCurrentProfileAfterStoppingEditors));
        ttlField.addActionListener(event -> saveCurrentProfileAfterStoppingEditors());
        ttlField.addFocusListener(onFocusLost(this::saveCurrentProfileAfterStoppingEditors));
        reloginPolicyCombo.setToolTipText("LOGIN_AND_RETRY_ONCE: re-run the standalone auth flow, then resend the"
                + " failed live request once. NO_RETRY: leave the response untouched.");
        reloginPolicyCombo.addActionListener(event -> saveCurrentProfileAfterStoppingEditors());
        failureRulesTable.addChangeListener(() -> SwingUtilities.invokeLater(this::saveCurrentProfileAfterStoppingEditors));
        enabledCheck.addActionListener(event -> saveCurrentProfileAfterStoppingEditors());
        authSourceCombo.addActionListener(event -> {
            if (!refreshing && !confirmDropLocalRules()) {
                refreshing = true;
                try { authSourceCombo.setSelectedItem(AuthSourceMode.STANDALONE_FLOW); } finally { refreshing = false; }
                return;
            }
            updateAuthSourceControls();
            saveCurrentProfileAfterStoppingEditors();
        });
        linkedAuthProfileCombo.addActionListener(event -> {
            updateRuleTabs();
            saveCurrentProfileAfterStoppingEditors();
        });
        authFlowCombo.addActionListener(event -> saveCurrentProfileAfterStoppingEditors());
        scopeModeCombo.addActionListener(event -> {
            updateCriteriaEditingState();
            saveCurrentProfileAfterStoppingEditors();
        });
        schedulerEnabledCheck.addActionListener(event -> saveCurrentProfileAfterStoppingEditors());
        schedulerIntervalField.addActionListener(event -> saveCurrentProfileAfterStoppingEditors());
        schedulerIntervalField.addFocusListener(onFocusLost(this::saveCurrentProfileAfterStoppingEditors));
        schedulerStartupCheck.addActionListener(event -> saveCurrentProfileAfterStoppingEditors());

        criteriaModel.addTableModelListener(event -> {
            if (refreshing) return;
            updateScopeRuleChoices();
            saveCurrentProfileFromUi();
        });
        injectionModel.addTableModelListener(event -> saveCurrentProfileFromUi());
        extractionModel.addTableModelListener(event -> saveCurrentProfileFromUi());
    }

    /** Switching to Linked deletes local rules (linked profiles never keep them); false when the user cancels. */
    private boolean confirmDropLocalRules() {
        if (authSourceCombo.getSelectedItem() != AuthSourceMode.LINKED_AUTH_PROFILE) return true;
        int count = injectionModel.getRowCount() + extractionModel.getRowCount();
        if (count == 0) return true;
        if (MessageDialogs.showConfirmDialog(this, "Linked profiles take injection and extraction from the Auth Profile."
                        + " Delete this profile's " + count + " local rule(s)? Set per-user injection in the Auth Profile instead.",
                "Switch to linked Auth Profile", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE)
                != JOptionPane.OK_OPTION) {
            return false;
        }
        stopEditing(injectionTable);
        stopEditing(extractionTable);
        refreshing = true; // the combo listener saves once afterwards, with the Auth Profile picked
        try {
            injectionModel.setRowCount(0);
            extractionModel.setRowCount(0);
        } finally {
            refreshing = false;
        }
        return true;
    }

    private JPanel buildBindStrip() {
        bindCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof BindChoice choice && !choice.problem().isEmpty()) {
                    label.setText(choice.label() + "  — " + choice.problem());
                    if (!isSelected) label.setForeground(UiTheme.pick(Color.GRAY, new Color(0x80858C)));
                }
                return label;
            }
        });
        bindCombo.setPrototypeDisplayValue(new BindChoice("", "None — own session (Auth Profile)", ""));
        bindCombo.putClientProperty("JComboBox.isTableCellEditor", Boolean.TRUE); // arrow keys browse, Enter/click commits
        bindCombo.setToolTipText("Send this profile's requests with another linked profile's session. Runtime only.");
        bindCombo.addActionListener(event -> onBindChoice());
        resetBindButton.setToolTipText("Back to own session (None)");
        resetBindButton.setMargin(new java.awt.Insets(2, 4, 2, 4));
        resetBindButton.addActionListener(event -> {
            if (bindCombo.getItemCount() > 0) bindCombo.setSelectedIndex(0);
        });
        releaseButton.setToolTipText("Release every profile bound to this session");
        releaseButton.addActionListener(event -> unbindSelectedProfile());
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        controls.setOpaque(false);
        bindLabel.setText("⇄ Session");
        controls.add(bindLabel);
        controls.add(bindCombo);
        controls.add(resetBindButton);
        controls.add(releaseButton);
        bindStrip.add(controls, BorderLayout.WEST);
        bindStrip.add(bindStatus, BorderLayout.CENTER);
        bindStatus.setMinimumSize(new Dimension(0, 0));
        return bindStrip;
    }

    /** Right-click "Bind to session…": open the strip's selector for the selected profile. */
    private void openBindSelector() {
        updateBindStrip();
        if (bindCombo.isVisible() && bindCombo.isEnabled() && bindCombo.isShowing()) {
            bindCombo.requestFocusInWindow();
            bindCombo.showPopup();
        } else {
            setStatus(bindStatus.getText());
        }
    }

    private void onBindChoice() {
        if (bindUpdating) return;
        SessionProfile source = profileList.getSelectedValue();
        BindChoice choice = (BindChoice) bindCombo.getSelectedItem();
        if (source == null || choice == null) return;
        String current = sessionManager.boundTarget(source.id()).map(SessionProfile::id).orElse("");
        if (choice.id().equals(current)) return;
        if (!choice.problem().isEmpty()) {
            setStatus("Cannot bind: " + choice.problem());
        } else if (choice.id().isEmpty()) {
            sessionManager.unbind(source.id());
            setStatus(source.name() + " uses its own session again.");
        } else {
            try {
                sessionManager.bind(source.id(), choice.id());
                setStatus(source.name() + " → " + choice.label() + " until you pick None or Burp restarts.");
            } catch (IllegalArgumentException refused) {
                setStatus("Cannot bind: " + refused.getMessage());
            }
        }
        updateBindStrip(); // reverts a refused choice
    }

    private void unbindSelectedProfile() {
        SessionProfile selected = profileList.getSelectedValue();
        if (selected == null) return;
        if (sessionManager.unbind(selected.id())) {
            setStatus(selected.name() + " uses its own session again.");
            return;
        }
        // Selected profile is a target: release every source bound to it.
        List<String> sources = sessionManager.bindings().entrySet().stream()
                .filter(e -> e.getValue().equals(selected.id())).map(java.util.Map.Entry::getKey).toList();
        sources.forEach(sessionManager::unbind);
        setStatus(sources.isEmpty() ? selected.name() + " is not bound." : "Released the binds to " + selected.name() + ".");
    }

    private void updateBindStrip() {
        SessionProfile selected = profileList.getSelectedValue();
        bindUpdating = true;
        try {
            bindCombo.removeAllItems();
            bindStrip.setVisible(selected != null);
            if (selected == null) return;
            List<String> sources = sessionManager.bindings().entrySet().stream()
                    .filter(e -> e.getValue().equals(selected.id()))
                    .map(e -> sessionManager.profiles().stream().filter(p -> p.id().equals(e.getKey()))
                            .map(SessionProfile::name).findFirst().orElse("(missing)"))
                    .sorted().toList();
            SessionProfile target = sessionManager.boundTarget(selected.id()).orElse(null);
            boolean usedBy = !sources.isEmpty();
            bindLabel.setText(usedBy ? "⇄ Used by" : "⇄ Session");
            bindCombo.setVisible(!usedBy);
            resetBindButton.setVisible(!usedBy);
            releaseButton.setVisible(usedBy);
            String status;
            if (usedBy) {
                status = String.join(", ", sources) + " send their requests with this session.";
            } else {
                bindCombo.addItem(new BindChoice("", selected.idleLinked() ? "None — no user" : "None — own session", ""));
                if (selected.linkedMode()) {
                    List<SessionProfile> profiles = sessionManager.profiles();
                    List<String> names = UniqueLabels.of(profiles.stream().map(SessionProfile::name).toList());
                    for (int i = 0; i < profiles.size(); i++) {
                        SessionProfile candidate = profiles.get(i);
                        if (candidate.id().equals(selected.id()) || !candidate.usesLinkedAuthProfile()) continue;
                        String problem = sessionManager.bindProblem(selected.id(), candidate.id()).orElse("");
                        BindChoice choice = new BindChoice(candidate.id(), names.get(i), problem);
                        bindCombo.addItem(choice);
                        if (target != null && candidate.id().equals(target.id())) bindCombo.setSelectedItem(choice);
                    }
                }
                bindCombo.setEnabled(selected.linkedMode());
                resetBindButton.setEnabled(target != null);
                status = !selected.linkedMode() ? "Set Authentication to Linked Auth Profile to bind this profile."
                        : target != null ? "Requests in this profile's scope use " + target.name()
                                + "'s session (login, re-login, injection). Own session kept; runtime only."
                        : selected.idleLinked() ? "No user: requests in this profile's scope pass through unchanged."
                        : "Requests use this profile's own session.";
            }
            bindStatus.setText(status);
            bindStatus.setToolTipText(status);
            boolean highlight = usedBy || target != null;
            bindStrip.setOpaque(highlight);
            bindStrip.setBackground(UiTheme.pick(new Color(0xFFF1D6), new Color(0x3F3420)));
            bindStrip.setBorder(highlight
                    ? BorderFactory.createCompoundBorder(
                            BorderFactory.createMatteBorder(0, 4, 0, 0, new Color(0xF0A030)),
                            BorderFactory.createEmptyBorder(3, 6, 3, 6))
                    : BorderFactory.createEmptyBorder(3, 10, 3, 6));
            bindStrip.revalidate();
            bindStrip.repaint();
        } finally {
            bindUpdating = false;
        }
    }

    private void moveSelectedProfile(int delta) {
        int index = profileList.getSelectedIndex();
        if (index < 0) return;
        moveProfile(index, index + delta);
    }

    /** Moves the profile at {@code from} to list position {@code to}; General stays first. */
    private boolean moveProfile(int from, int to) {
        if (from <= 0 || from >= profileListModel.size()) return false;
        int target = Math.max(1, Math.min(to, profileListModel.size() - 1));
        if (target == from) return false;
        if (!saveCurrentProfileAfterStoppingEditors()) return false;
        String id = profileListModel.get(from).id();
        sessionManager.moveProfile(id, target);
        refreshProfiles(id);
        setStatus("Moved. The first enabled profile whose scope matches wins.");
        return true;
    }

    /** Drag a profile to a new position; the payload is its list index. General cannot move. */
    private final class ProfileReorderHandler extends TransferHandler {
        private String draggedId; // only drags started in this list move a profile; MOVE-only also disables Ctrl+C
        @Override public int getSourceActions(JComponent c) {
            return profileList.getSelectedIndex() > 0 ? MOVE : NONE;
        }
        @Override protected java.awt.datatransfer.Transferable createTransferable(JComponent c) {
            SessionProfile selected = profileList.getSelectedValue();
            if (selected == null || selected.isGeneral()) return null;
            draggedId = selected.id();
            return new java.awt.datatransfer.StringSelection(selected.name());
        }
        @Override protected void exportDone(JComponent source, java.awt.datatransfer.Transferable data, int action) {
            draggedId = null;
        }
        @Override public boolean canImport(TransferSupport support) {
            return support.isDrop() && support.getComponent() == profileList && draggedId != null;
        }
        @Override public boolean importData(TransferSupport support) {
            if (!canImport(support)) return false;
            int from = -1; // looked up by id: the list may have been refreshed during the drag
            for (int i = 0; i < profileListModel.size(); i++) if (profileListModel.get(i).id().equals(draggedId)) from = i;
            if (from < 0) return false;
            int drop = ((JList.DropLocation) support.getDropLocation()).getIndex();
            return moveProfile(from, drop > from ? drop - 1 : drop);
        }
    }

    /**
     * Profile name plus its bind note in an accent colour ("→ Alice") or "(no user)". Painted by hand in one
     * component: two laid-out labels depended on Swing re-validating a renderer, and in Burp the note never showed.
     * The note is drawn right-aligned first; the name gets the remaining width and is clipped with "…".
     */
    final class ProfileCellRenderer extends JComponent implements ListCellRenderer<SessionProfile> {
        private static final int PAD = 4;
        private String nameText = "";
        private String noteText = "";
        private Color nameColor = Color.BLACK;
        private Color noteColor = Color.GRAY;
        private Color background = Color.WHITE;
        private java.awt.Font noteFont;

        @Override
        public java.awt.Component getListCellRendererComponent(JList<? extends SessionProfile> list,
                SessionProfile profile, int index, boolean isSelected, boolean cellHasFocus) {
            String bindNoteText = profile == null ? "" : sessionManager.bindingNote(profile.id());
            nameText = profile == null ? "" : profile.toString();
            noteText = !bindNoteText.isEmpty() ? bindNoteText
                    : profile != null && profile.idleLinked() ? "(no user)" : "";
            background = isSelected ? list.getSelectionBackground() : list.getBackground();
            nameColor = isSelected ? list.getSelectionForeground() : list.getForeground();
            noteColor = !bindNoteText.isEmpty() ? UiTheme.pick(new Color(0xB25E00), new Color(0xF0A030))
                    : isSelected ? list.getSelectionForeground() : UiTheme.pick(Color.GRAY, new Color(0x9AA0A8));
            setFont(list.getFont());
            noteFont = list.getFont().deriveFont(java.awt.Font.BOLD);
            setToolTipText(profile == null ? null : text());
            return this;
        }

        /** Name and note as shown, e.g. "General  → Alice". */
        String text() {
            return noteText.isEmpty() ? nameText : nameText + "  " + noteText;
        }

        @Override
        public Dimension getPreferredSize() {
            java.awt.FontMetrics name = getFontMetrics(getFont());
            int width = PAD * 2 + name.stringWidth(nameText);
            if (!noteText.isEmpty()) width += getFontMetrics(noteFont).stringWidth("  " + noteText);
            return new Dimension(width, name.getHeight() + 2);
        }

        @Override
        protected void paintComponent(java.awt.Graphics graphics) {
            java.awt.Graphics2D g = (java.awt.Graphics2D) graphics.create();
            try {
                g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                        java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setColor(background);
                g.fillRect(0, 0, getWidth(), getHeight());
                int right = getWidth() - PAD;
                if (!noteText.isEmpty()) {
                    java.awt.FontMetrics metrics = g.getFontMetrics(noteFont);
                    int noteWidth = metrics.stringWidth(noteText);
                    g.setFont(noteFont);
                    g.setColor(noteColor);
                    g.drawString(noteText, Math.max(PAD, right - noteWidth), baseline(metrics));
                    right = Math.max(PAD, right - noteWidth - metrics.stringWidth("  "));
                }
                java.awt.FontMetrics metrics = g.getFontMetrics(getFont());
                g.setFont(getFont());
                g.setColor(nameColor);
                g.drawString(clip(nameText, metrics, right - PAD), PAD, baseline(metrics));
            } finally {
                g.dispose();
            }
        }

        private int baseline(java.awt.FontMetrics metrics) {
            return (getHeight() - metrics.getHeight()) / 2 + metrics.getAscent();
        }

        private static String clip(String text, java.awt.FontMetrics metrics, int width) {
            if (metrics.stringWidth(text) <= width) return text;
            for (int end = text.length() - 1; end > 0; end--) {
                String candidate = text.substring(0, end) + "…";
                if (metrics.stringWidth(candidate) <= width) return candidate;
            }
            return "";
        }
    }

    /** Selector row: a linked profile to bind to, or None (empty id); {@code problem} explains a refused one. */
    private record BindChoice(String id, String label, String problem) {
        @Override public String toString() { return label; }
    }

    /** Counter-clockwise arrow drawn with Java2D, so it does not depend on Burp's font having a glyph. */
    private static final class ResetIcon implements Icon {
        @Override public void paintIcon(java.awt.Component c, java.awt.Graphics g, int x, int y) {
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(c.isEnabled() ? c.getForeground() : UiTheme.pick(Color.LIGHT_GRAY, Color.GRAY));
            g2.setStroke(new java.awt.BasicStroke(1.6f));
            g2.drawArc(x + 3, y + 3, 10, 10, 90, 270);
            g2.fillPolygon(new int[]{x + 8, x + 12, x + 8}, new int[]{y + 0, y + 3, y + 6}, 3);
            g2.dispose();
        }
        @Override public int getIconWidth() { return 16; }
        @Override public int getIconHeight() { return 16; }
    }

    private void handleProfileChange(SessionProfileChangeEvent event) {
        if (event != null && event.type() == SessionProfileChangeType.BINDING_CHANGED) {
            SwingUtilities.invokeLater(() -> {
                profileList.repaint();
                updateBindStrip();
            });
            return;
        }
        if (event == null
                || (event.type() != SessionProfileChangeType.STATE_UPDATED
                && event.type() != SessionProfileChangeType.STATE_CLEARED)) {
            return;
        }
        scheduleSelectedStateRefresh(event.profileId());
    }

    private void scheduleSelectedStateRefresh(String profileId) {
        queuedStateRefreshProfileId = profileId == null ? "" : profileId;
        if (stateRefreshQueued.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(this::drainQueuedStateRefresh);
        }
    }

    private void drainQueuedStateRefresh() {
        String profileId = queuedStateRefreshProfileId;
        queuedStateRefreshProfileId = "";
        try {
            refreshSelectedState(profileId);
        } finally {
            stateRefreshQueued.set(false);
            if (!queuedStateRefreshProfileId.isBlank()) {
                scheduleSelectedStateRefresh(queuedStateRefreshProfileId);
            }
        }
    }

    private void refreshSelectedState(String profileId) {
        if (refreshing || saving || profileId == null || profileId.isBlank() || !profileId.equals(loadedProfileId)) {
            return;
        }
        SessionProfile latest = sessionManager.profiles().stream()
                .filter(profile -> profile.id().equals(profileId))
                .findFirst()
                .orElse(null);
        if (latest == null) {
            return;
        }
        refreshing = true;
        try {
            for (int i = 0; i < profileListModel.size(); i++) {
                if (profileListModel.get(i).id().equals(latest.id())) {
                    profileListModel.set(i, latest);
                    profileList.setSelectedIndex(i);
                    break;
                }
            }
            fillState(latest);
            setStatus("State updated");
        } finally {
            refreshing = false;
        }
    }

    private void refreshProfiles(String selectedId) {
        refreshing = true;
        try {
            refreshFlowOptions("");
            refreshLinkedAuthProfileOptions("");
            profileListModel.clear();
            int selectedIndex = 0;
            List<SessionProfile> profiles = sessionManager.profiles();
            for (int i = 0; i < profiles.size(); i++) {
                SessionProfile profile = profiles.get(i);
                profileListModel.addElement(profile);
                if (profile.id().equals(selectedId)) {
                    selectedIndex = i;
                }
            }
            if (!profileListModel.isEmpty()) {
                profileList.setSelectedIndex(selectedIndex);
            }
        } finally {
            refreshing = false;
        }
        loadSelectedProfile();
    }

    private void selectProfileWithoutLoading(String profileId) {
        refreshing = true;
        try {
            for (int i = 0; i < profileListModel.size(); i++) {
                if (profileListModel.get(i).id().equals(profileId)) {
                    profileList.setSelectedIndex(i);
                    return;
                }
            }
        } finally {
            refreshing = false;
        }
    }

    private void updateProfileListElement(SessionProfile saved) {
        refreshing = true;
        try {
            SessionProfile selected = profileList.getSelectedValue();
            boolean savedProfileIsSelected = selected != null && selected.id().equals(saved.id());
            for (int i = 0; i < profileListModel.size(); i++) {
                if (profileListModel.get(i).id().equals(saved.id())) {
                    profileListModel.set(i, saved);
                    if (savedProfileIsSelected) {
                        profileList.setSelectedIndex(i);
                    }
                    return;
                }
            }
        } finally {
            refreshing = false;
        }
    }

    private void updateCriteriaEditingState() {
        boolean customScope = scopeModeCombo.getSelectedItem() == SessionScopeMode.CUSTOM;
        criteriaTable.setEnabled(customScope);
        criteriaTable.setFocusable(customScope);
        criteriaTable.setRowSelectionAllowed(customScope);
        if (!customScope && criteriaTable.isEditing()) {
            criteriaTable.getCellEditor().cancelCellEditing();
        }
        scopeEditor.setCustomEnabled(customScope);
        updateScopeRuleChoices();
        criteriaTable.setToolTipText(customScope ? null : "Criteria are ignored while using Burp Target scope.");
    }

    private void setStatus(String message) {
        String text = message == null || message.isBlank() ? " " : message;
        statusLabel.setText(text);
        statusLabel.setToolTipText(text.isBlank() ? null : text);
    }

    private void refreshFlowOptions(String selectedFlowId) {
        authFlowCombo.removeAllItems();
        authFlowCombo.addItem(new FlowOption("", "(none)"));
        List<FlowDefinition> flows = flowsSupplier.get();
        List<String> labels = UniqueLabels.of(flows.stream().map(dev.nquangit.corestra.flow.FlowGroups::displayName).toList());
        for (int i = 0; i < flows.size(); i++) {
            authFlowCombo.addItem(new FlowOption(flows.get(i).id(), labels.get(i)));
        }
        selectFlowOption(selectedFlowId);
    }

    private void selectFlowOption(String flowId) {
        String id = flowId == null ? "" : flowId;
        for (int i = 0; i < authFlowCombo.getItemCount(); i++) {
            FlowOption option = authFlowCombo.getItemAt(i);
            if (option.id().equals(id)) {
                authFlowCombo.setSelectedIndex(i);
                return;
            }
        }
        authFlowCombo.setSelectedIndex(0);
    }

    private void refreshLinkedAuthProfileOptions(String selectedProfileId) {
        linkedAuthProfileCombo.removeAllItems();
        linkedAuthProfileCombo.addItem(new AuthProfileOption("", "None — no user (does nothing until bound)"));
        // One Session profile per Auth Profile: hide Auth Profiles another Session profile already uses.
        SessionProfile editing = profileList.getSelectedValue(); // set before loadedProfileId while loading
        String owner = editing == null ? loadedProfileId : editing.id();
        java.util.Set<String> taken = sessionManager.profiles().stream()
                .filter(p -> !p.id().equals(owner)).map(SessionProfile::linkedAuthProfileId)
                .collect(java.util.stream.Collectors.toSet());
        List<AuthProfile> profiles = sessionManager.linkedAuthProfiles().stream()
                .filter(p -> !taken.contains(p.id()) || p.id().equals(selectedProfileId)).toList();
        List<String> labels = UniqueLabels.of(profiles.stream().map(profile -> profile.role() == null
                || profile.role().isBlank() ? profile.name() : profile.name() + " — " + profile.role()).toList());
        for (int i = 0; i < profiles.size(); i++) {
            linkedAuthProfileCombo.addItem(new AuthProfileOption(profiles.get(i).id(), labels.get(i)));
        }
        String id = selectedProfileId == null ? "" : selectedProfileId;
        for (int i = 0; i < linkedAuthProfileCombo.getItemCount(); i++) {
            if (linkedAuthProfileCombo.getItemAt(i).id().equals(id)) {
                linkedAuthProfileCombo.setSelectedIndex(i);
                return;
            }
        }
        if (!id.isBlank()) {
            linkedAuthProfileCombo.addItem(new AuthProfileOption(id, "Missing Auth Profile"));
            linkedAuthProfileCombo.setSelectedIndex(linkedAuthProfileCombo.getItemCount() - 1);
        } else {
            linkedAuthProfileCombo.setSelectedIndex(0);
        }
    }

    private void updateAuthSourceControls() {
        boolean linked = authSourceCombo.getSelectedItem() == AuthSourceMode.LINKED_AUTH_PROFILE;
        linkedAuthProfileCombo.setEnabled(linked && sessionManager.linkedAuthAvailable());
        authFlowCombo.setEnabled(!linked);
        ttlField.setEnabled(!linked);
        standaloneReloginSection.setVisible(!linked);
        linkedReloginHint.setVisible(linked);
        authSourceCombo.setToolTipText(linked
                ? "Uses the selected actor's credentials, auth state, provider flows and injection rules."
                        + " Per-user injection belongs in the Auth Profile."
                : "Uses this profile's own flow, state, TTL and injection rules.");
        injectionTable.setToolTipText(linked
                ? "Injection comes from the linked Auth Provider / Auth Profile."
                : "Use {{session.key}} from standalone Session state or an enabled extractor.");
        updateRuleTabs();
    }

    private void loadSelectedProfile() {
        if (refreshing) {
            return;
        }
        SessionProfile profile = profileList.getSelectedValue();
        if (profile == null) {
            return;
        }
        refreshing = true;
        try {
            nameField.setText(profile.name());
            nameField.setEnabled(!profile.isGeneral());
            enabledCheck.setSelected(profile.enabled());
            AuthSourceMode sourceMode = profile.linkedMode()
                    ? AuthSourceMode.LINKED_AUTH_PROFILE : AuthSourceMode.STANDALONE_FLOW;
            authSourceCombo.setSelectedItem(sourceMode);
            refreshLinkedAuthProfileOptions(profile.linkedAuthProfileId());
            refreshFlowOptions(profile.authConfig().mainAuthFlowId());
            ttlField.setText(Long.toString(profile.authConfig().ttlSeconds()));
            reloginPolicyCombo.setSelectedItem(profile.authConfig().retryPolicy());
            failureRulesTable.setRules(profile.authConfig().failureRules());
            liveResendFields.setPolicy(profile.authConfig().liveResend());
            scopeModeCombo.setSelectedItem(profile.scope().mode());
            schedulerEnabledCheck.setSelected(profile.scheduler().enabled());
            schedulerIntervalField.setText(Long.toString(profile.scheduler().intervalSeconds()));
            schedulerStartupCheck.setSelected(profile.scheduler().runAtStartup());
            fillCriteria(profile);
            fillInjectionRules(profile);
            fillExtractionRules(profile);
            fillState(profile);
            loadedProfileId = profile.id();
            updateAuthSourceControls();
            updateBindStrip();
            updateCriteriaEditingState();
            setStatus(" ");
        } finally {
            refreshing = false;
        }
    }

    private void fillCriteria(SessionProfile profile) {
        criteriaModel.load(profile.scope());
        updateScopeRuleChoices();
        scopeEditor.selectFirstRule();
    }

    private void fillInjectionRules(SessionProfile profile) {
        injectionModel.setRowCount(0);
        profile.injectionRules().forEach(rule -> injectionModel.addRow(new Object[]{
                rule.enabled(),
                rule.target(),
                rule.targetSelector(),
                rule.valueTemplate(),
                rule.writeStrategy(),
                formatTransforms(rule.transformChain()),
                formatTools(rule.allowedToolTypes())}));
    }

    private void fillExtractionRules(SessionProfile profile) {
        extractionModel.setRowCount(0);
        profile.extractionRules().forEach(rule -> extractionModel.addRow(new Object[]{
                rule.enabled(),
                rule.sourceSide(),
                rule.extractorType(),
                rule.sourceSelector(),
                rule.regexSource(),
                rule.regexGroupIndex() == null ? 0 : rule.regexGroupIndex(),
                rule.targetKey(),
                formatTransforms(rule.transformChain()),
                formatTools(rule.allowedToolTypes())}));
    }

    private void fillState(SessionProfile profile) {
        stateModel.setRowCount(0);
        String updated = formatStateUpdatedAt(sessionManager.displayStateUpdatedAt(profile));
        sessionManager.displayStateValues(profile).forEach((key, value) ->
                stateModel.addRow(new Object[]{key, value, updated}));
    }

    static String formatStateUpdatedAt(long epochMillis) {
        if (epochMillis <= 0L) {
            return "";
        }
        return STATE_UPDATED_FORMATTER.format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()));
    }

    private void addProfile() {
        java.util.Set<String> taken = sessionManager.profiles().stream().map(SessionProfile::linkedAuthProfileId)
                .collect(java.util.stream.Collectors.toSet());
        String defaultLinkedProfileId = sessionManager.linkedAuthProfiles().stream()
                .filter(AuthProfile::enabled)
                .filter(p -> !taken.contains(p.id()))
                .map(AuthProfile::id)
                .findFirst()
                .orElse("");
        SessionProfile profile = new SessionProfile(
                UUID.randomUUID().toString(),
                "New Profile",
                true,
                false,
                SessionScope.burpTargetScope(),
                defaultLinkedProfileId,
                SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(),
                SessionState.empty(),
                List.of(),
                List.of());
        sessionManager.saveProfile(profile);
        refreshProfiles(profile.id());
    }

    private void duplicateSelectedProfile() {
        SessionProfile profile = profileList.getSelectedValue();
        if (profile == null || !saveCurrentProfileFromUi()) return; // copy what the editor shows
        try { refreshProfiles(sessionManager.duplicateProfile(profile.id()).id()); }
        catch (IllegalArgumentException e) { MessageDialogs.showMessageDialog(this, e.getMessage(), "Duplicate session profile", JOptionPane.ERROR_MESSAGE); }
    }

    private void focusNameField() {
        if (!nameField.isEnabled()) return;
        nameField.requestFocusInWindow();
        nameField.selectAll();
    }

    private void deleteSelectedProfile() {
        SessionProfile profile = profileList.getSelectedValue();
        if (profile == null) {
            return;
        }
        if (profile.isGeneral()) {
            MessageDialogs.showMessageDialog(this, "The General profile cannot be deleted.",
                    "Session Handler", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        int choice = MessageDialogs.showConfirmDialog(this, "Delete profile \"" + profile.name() + "\"?",
                "Delete Session Profile", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice == JOptionPane.OK_OPTION) {
            sessionManager.deleteProfile(profile.id());
            refreshProfiles(SessionProfile.GENERAL_ID);
        }
    }

    /** Clear all: deletes every profile like Delete profile does; General is kept. */
    void deleteAllProfiles() {
        BulkDelete.each(this, "Session Handler",
                sessionManager.profiles().stream().filter(profile -> !profile.isGeneral()).toList(),
                SessionProfile::name, profile -> sessionManager.deleteProfile(profile.id()));
        refreshProfiles(SessionProfile.GENERAL_ID);
    }

    private boolean saveCurrentProfileFromUi() {
        if (refreshing || saving || loadedProfileId.isBlank()) {
            return true;
        }
        return saveProfileFromUi(loadedProfileId);
    }

    private boolean saveCurrentProfileAfterStoppingEditors() {
        if (refreshing || saving || loadedProfileId.isBlank()) {
            return true;
        }
        saving = true;
        try {
            stopEditing();
        } finally {
            saving = false;
        }
        return saveProfileFromUi(loadedProfileId);
    }

    private boolean saveProfileFromUi(String profileId) {
        if (refreshing || saving || profileId == null || profileId.isBlank()) {
            return true;
        }
        SessionProfile existing = sessionManager.profiles().stream()
                .filter(profile -> profile.id().equals(profileId))
                .findFirst()
                .orElse(null);
        if (existing == null) {
            return true;
        }
        saving = true;
        try {
            SessionProfile saved = new SessionProfile(
                    existing.id(),
                    existing.isGeneral() ? "General" : nameField.getText(),
                    enabledCheck.isSelected(),
                    existing.systemProfile(),
                    readScope(),
                    authSourceCombo.getSelectedItem() == AuthSourceMode.LINKED_AUTH_PROFILE
                            ? SessionAuthSource.LINKED : SessionAuthSource.STANDALONE,
                    selectedLinkedAuthProfileId(),
                    readAuthConfig(existing),
                    readSchedulerConfig(),
                    existing.state(),
                    readInjectionRules(),
                    readExtractionRules());
            sessionManager.saveProfile(saved);
            updateProfileListElement(saved);
            updateBindStrip(); // the list update above fires no selection event, so the strip would keep the old mode
            setStatus(saved.linkedMode() ? "Saved" : AuthProviderFlowAnalyzer
                    .liveResendRisk(saved.authConfig().retryPolicy(), saved.authConfig().liveResend())
                    .map(risk -> "Saved. Warning: " + risk).orElse("Saved"));
            return true;
        } catch (RuntimeException exception) {
            setStatus("Not saved: " + exception.getMessage());
            return false;
        } finally {
            saving = false;
        }
    }

    private SessionScope readScope() {
        SessionScopeMode mode = (SessionScopeMode) scopeModeCombo.getSelectedItem();
        return criteriaModel.scope(mode == null ? SessionScopeMode.BURP_TARGET_SCOPE : mode);
    }

    private SessionAuthConfig readAuthConfig(SessionProfile existing) {
        FlowOption option = (FlowOption) authFlowCombo.getSelectedItem();
        boolean linked = authSourceCombo.getSelectedItem() == AuthSourceMode.LINKED_AUTH_PROFILE;
        return new SessionAuthConfig(option == null ? "" : option.id(), parseLong(ttlField.getText(), 0L), List.of(),
                failureRulesTable.failureRules(), selectedReloginPolicy(),
                // linked profiles use the provider's policy; hidden fields must never block their saves
                linked ? existing.authConfig().liveResend() : liveResendFields.policy());
    }

    private AuthRetryPolicy selectedReloginPolicy() {
        Object selected = reloginPolicyCombo.getSelectedItem();
        return selected instanceof AuthRetryPolicy policy ? policy : SessionAuthConfig.DEFAULT_RETRY_POLICY;
    }

    private String selectedLinkedAuthProfileId() {
        if (authSourceCombo.getSelectedItem() != AuthSourceMode.LINKED_AUTH_PROFILE) {
            return "";
        }
        AuthProfileOption option = (AuthProfileOption) linkedAuthProfileCombo.getSelectedItem();
        return option == null ? "" : option.id(); // blank = idle linked slot
    }

    private SessionSchedulerConfig readSchedulerConfig() {
        return new SessionSchedulerConfig(
                schedulerEnabledCheck.isSelected(),
                parseLong(schedulerIntervalField.getText(), 300L),
                schedulerStartupCheck.isSelected());
    }

    private List<SessionInjectionRule> readInjectionRules() {
        ArrayList<SessionInjectionRule> rules = new ArrayList<>();
        for (int row = 0; row < injectionModel.getRowCount(); row++) {
            rules.add(new SessionInjectionRule(
                    UUID.randomUUID().toString(),
                    boolAt(injectionModel, row, 0),
                    enumValue(InjectRule.Target.class, valueAt(injectionModel, row, 1), InjectRule.Target.REQUEST_HEADER),
                    valueAt(injectionModel, row, 2),
                    valueAt(injectionModel, row, 3),
                    enumValue(InjectRule.WriteStrategy.class, valueAt(injectionModel, row, 4),
                            InjectRule.WriteStrategy.OVERWRITE),
                    splitTools(valueAt(injectionModel, row, 6)),
                    splitTransforms(rawValueAt(injectionModel, row, 5))));
        }
        return List.copyOf(rules);
    }

    private List<SessionExtractionRule> readExtractionRules() {
        ArrayList<SessionExtractionRule> rules = new ArrayList<>();
        for (int row = 0; row < extractionModel.getRowCount(); row++) {
            int rowNumber = row + 1;
            dev.nquangit.corestra.http.transform.ValueTransformService
                    .sendTimeOnlyError(splitTransforms(rawValueAt(extractionModel, row, 7)))
                    .ifPresent(error -> {
                        throw new IllegalArgumentException("Extraction row " + rowNumber + ": " + error);
                    });
            rules.add(new SessionExtractionRule(
                    UUID.randomUUID().toString(),
                    boolAt(extractionModel, row, 0),
                    enumValue(ExtractRule.SourceSide.class, valueAt(extractionModel, row, 1), ExtractRule.SourceSide.RESPONSE),
                    enumValue(ExtractRule.ExtractorType.class, valueAt(extractionModel, row, 2), ExtractRule.ExtractorType.HEADER),
                    valueAt(extractionModel, row, 3),
                    valueAt(extractionModel, row, 6),
                    splitTools(valueAt(extractionModel, row, 8)),
                    splitTransforms(rawValueAt(extractionModel, row, 7)),
                    enumValue(ExtractRule.RegexSource.class, valueAt(extractionModel, row, 4),
                            ExtractRule.RegexSource.BODY),
                    parseNonNegativeInt(valueAt(extractionModel, row, 5), 0)));
        }
        return List.copyOf(rules);
    }

    private void addInjectionRule() {
        injectionModel.addRow(new Object[]{
                true,
                InjectRule.Target.REQUEST_HEADER,
                "Authorization",
                "Bearer {{session.accessToken}}",
                InjectRule.WriteStrategy.OVERWRITE,
                "",
                ""});
    }

    private void removeSelectedInjectionRule() {
        removeSelectedRow(injectionTable, injectionModel);
    }

    private void addExtractionRule() {
        extractionModel.addRow(new Object[]{
                true,
                ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.JSON_PATH,
                "accessToken",
                ExtractRule.RegexSource.BODY,
                0,
                "accessToken",
                "",
                ""});
    }

    private void removeSelectedExtractionRule() {
        removeSelectedRow(extractionTable, extractionModel);
    }

    private void clearSelectedState() {
        SessionProfile profile = profileList.getSelectedValue();
        if (profile == null) {
            return;
        }
        String detail = profile.usesLinkedAuthProfile()
                ? "This clears the linked actor's shared auth state while preserving credentials."
                : "This clears the standalone Session state.";
        int choice = MessageDialogs.showConfirmDialog(this,
                "Clear stored values for \"" + profile.name() + "\"?\n" + detail,
                "Clear Session State", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice == JOptionPane.OK_OPTION) {
            sessionManager.clearState(profile.id());
            refreshProfiles(profile.id());
        }
    }

    private void runSelectedAuthFlow(boolean maintenance) {
        SessionProfile profile = profileList.getSelectedValue();
        if (profile == null) {
            return;
        }
        if (!saveCurrentProfileAfterStoppingEditors()) {
            return;
        }
        runAuthButton.setEnabled(false);
        maintainAuthButton.setEnabled(false);
        setStatus(maintenance ? "Session maintenance is running..." : "Authentication is running...");
        new SwingWorker<SessionAuthenticationResult, Void>() {
            @Override
            protected SessionAuthenticationResult doInBackground() {
                return maintenance ? sessionManager.maintainAuthenticationWithResult(profile.id())
                        : sessionManager.forceAuthenticateWithResult(profile.id());
            }

            @Override
            protected void done() {
                try {
                    SessionAuthenticationResult result = get();
                    refreshProfiles(profile.id());
                    setStatus(formatAuthenticationResult(result));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    setStatus("Authentication was interrupted.");
                } catch (ExecutionException exception) {
                    Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                    String detail = cause.getMessage() == null || cause.getMessage().isBlank()
                            ? cause.getClass().getSimpleName() : cause.getMessage();
                    setStatus("Authentication failed: " + detail);
                } finally {
                    runAuthButton.setEnabled(true);
                    maintainAuthButton.setEnabled(true);
                }
            }
        }.execute();
    }

    static String formatAuthenticationResult(SessionAuthenticationResult result) {
        String prefix = switch (result.outcome()) {
            case SUCCEEDED -> "Authentication succeeded";
            case SKIPPED -> "Authentication not run";
            case FAILED -> "Authentication failed";
        };
        String reason = result.reason().isBlank() ? "No details were provided." : result.reason();
        String warnings = result.warnings().isEmpty()
                ? "" : " Warnings: " + String.join("; ", result.warnings());
        return prefix + ": " + reason + warnings;
    }

    private static FocusAdapter onFocusLost(Runnable action) {
        return new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent event) {
                action.run();
            }
        };
    }

    private void stopEditing() {
        stopEditing(criteriaTable);
        stopEditing(injectionTable);
        stopEditing(extractionTable);
        failureRulesTable.stopEditing();
    }

    private static void stopEditing(JTable table) {
        if (table.isEditing()) {
            table.getCellEditor().stopCellEditing();
        }
    }

    private static void addLabeled(JPanel panel, int row, String label, java.awt.Component component) {
        GridBagConstraints lc = new GridBagConstraints();
        lc.gridx = 0;
        lc.gridy = row;
        lc.anchor = GridBagConstraints.WEST;
        lc.insets = new Insets(4, 0, 4, 8);
        panel.add(new JLabel(label), lc);

        GridBagConstraints fc = new GridBagConstraints();
        fc.gridx = 1;
        fc.gridy = row;
        fc.weightx = 1;
        fc.fill = GridBagConstraints.HORIZONTAL;
        fc.insets = new Insets(4, 0, 4, 0);
        panel.add(component, fc);
    }

    private void addReloginSection(JPanel panel, int row) {
        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        JLabel title = new JLabel("Live re-login on failure match:");
        title.setToolTipText("Any enabled failure rule matching a Session Handler response means the session was lost."
                + " Leave the table empty to rely on TTL only.");
        header.add(title);
        header.add(reloginPolicyCombo);
        JPanel liveResendRow = new JPanel(new BorderLayout(6, 0));
        liveResendRow.add(new JLabel("Live resend:"), BorderLayout.WEST);
        liveResendRow.add(liveResendFields, BorderLayout.CENTER);
        JPanel north = new JPanel(new BorderLayout(0, 4));
        north.add(header, BorderLayout.NORTH);
        north.add(liveResendRow, BorderLayout.CENTER);
        north.add(new WrappedText(LiveResendFields.HINT), BorderLayout.SOUTH);
        standaloneReloginSection.add(north, BorderLayout.NORTH);
        standaloneReloginSection.add(failureRulesTable, BorderLayout.CENTER);

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = row;
        gbc.gridwidth = 2;
        gbc.weightx = 1;
        gbc.weighty = 1;
        gbc.fill = GridBagConstraints.BOTH;
        gbc.anchor = GridBagConstraints.NORTHWEST;
        gbc.insets = new Insets(6, 0, 0, 0);
        panel.add(standaloneReloginSection, gbc);
    }

    private static void duplicateSelectedRow(JTable table) {
        int row = table.getSelectedRow();
        if (row < 0) return;
        DefaultTableModel model = (DefaultTableModel) table.getModel();
        int source = table.convertRowIndexToModel(row);
        Object[] values = new Object[model.getColumnCount()];
        for (int column = 0; column < values.length; column++) values[column] = model.getValueAt(source, column);
        model.insertRow(source + 1, values);
    }

    /** Injection rows: raw body targets have no selector; only named targets use the write strategy. */
    static DefaultTableModel injectionTableModel() {
        return ruleModel(1, SessionHandlerPanel::injectionCellUsed,
                "Enabled", "Target", "Selector", "Value Template", "Write Strategy", "Transforms (→)", "Tools");
    }

    /** Extraction rows: body/status extractors have no selector; Regex Input and Group are REGEX only. */
    static DefaultTableModel extractionTableModel() {
        return ruleModel(2, SessionHandlerPanel::extractionCellUsed,
                "Enabled", "Source", "Extractor", "Selector", "Regex Input", "Group",
                "Target Key", "Transforms (→)", "Tools");
    }

    static boolean injectionCellUsed(TableModel model, int row, int column) {
        InjectRule.Target target = enumValue(InjectRule.Target.class, cellText(model, row, 1), InjectRule.Target.REQUEST_HEADER);
        return switch (column) {
            case 2 -> target.usesTargetSelector();
            case 4 -> target.usesWriteStrategy();
            case 5 -> target != InjectRule.Target.REQUEST_AWS_SIGV4;
            default -> true;
        };
    }

    static boolean extractionCellUsed(TableModel model, int row, int column) {
        ExtractRule.ExtractorType type = enumValue(ExtractRule.ExtractorType.class, cellText(model, row, 2),
                ExtractRule.ExtractorType.HEADER);
        return switch (column) {
            case 3 -> type.usesSourceSelector();
            case 4, 5 -> type == ExtractRule.ExtractorType.REGEX;
            default -> true;
        };
    }

    private interface CellUse {
        boolean used(TableModel model, int row, int column);
    }

    /** Editable rule table whose type column ({@code typeColumn}) decides which other cells apply. */
    private static DefaultTableModel ruleModel(int typeColumn, CellUse use, String... columns) {
        return new DefaultTableModel(columns, 0) {
            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 0 ? Boolean.class : String.class;
            }

            @Override
            public boolean isCellEditable(int row, int column) {
                return use.used(this, row, column);
            }

            @Override
            public void setValueAt(Object value, int row, int column) {
                super.setValueAt(value, row, column);
                if (column != typeColumn) return;
                for (int other = 0; other < getColumnCount(); other++) {
                    if (!use.used(this, row, other) && !cellText(this, row, other).isEmpty()) super.setValueAt("", row, other);
                }
                // A row switched to REGEX shows the defaults it will save with.
                if (typeColumn == 2 && ExtractRule.ExtractorType.REGEX.name().equals(cellText(this, row, 2))) {
                    if (cellText(this, row, 4).isEmpty()) super.setValueAt(ExtractRule.RegexSource.BODY, row, 4);
                    if (cellText(this, row, 5).isEmpty()) super.setValueAt(0, row, 5);
                }
            }
        };
    }

    private static String cellText(TableModel model, int row, int column) {
        Object value = model.getValueAt(row, column);
        return value == null ? "" : value.toString().strip();
    }

    private static DefaultTableModel nonEditableModel(String... columns) {
        return new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    private static void removeSelectedRow(JTable table, DefaultTableModel model) {
        int row = table.getSelectedRow();
        if (row >= 0) {
            model.removeRow(table.convertRowIndexToModel(row));
        }
    }

    private static String valueAt(DefaultTableModel model, int row, int col) {
        return rawValueAt(model, row, col).strip();
    }

    private static String rawValueAt(DefaultTableModel model, int row, int col) {
        Object value = model.getValueAt(row, col);
        return value == null ? "" : value.toString();
    }

    private static boolean boolAt(DefaultTableModel model, int row, int col) {
        Object value = model.getValueAt(row, col);
        return value instanceof Boolean bool ? bool : Boolean.parseBoolean(String.valueOf(value));
    }

    private static long parseLong(String raw, long fallback) {
        try {
            return Long.parseLong(raw == null ? "" : raw.strip());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static int parseNonNegativeInt(String raw, int fallback) {
        try {
            return Math.max(0, Integer.parseInt(raw == null ? "" : raw.strip()));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    static String formatTransforms(List<String> transforms) {
        return transforms == null || transforms.isEmpty() ? "" : String.join("→", transforms);
    }

    static List<String> splitTransforms(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split("→", -1))
                .map(String::stripLeading)
                .filter(value -> !value.isBlank())
                .toList();
    }

    static String formatTools(List<String> tools) {
        if (tools == null || tools.isEmpty()) {
            return "";
        }
        return String.join(",", tools);
    }

    static String displayTools(Object value) {
        String raw = value == null ? "" : value.toString().strip();
        return raw.isBlank() ? "All tools" : raw;
    }

    static List<String> splitTools(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        Arrays.stream(raw.split(","))
                .map(String::strip)
                .filter(value -> !value.isBlank())
                .forEach(value -> values.put(value, value));
        return List.copyOf(values.keySet());
    }

    static List<String> availableSessionVariableTemplates(DefaultTableModel extractionModel) {
        return availableSessionVariableTemplates(extractionModel, List.of(), "session");
    }

    static List<String> availableSessionVariableTemplates(
            DefaultTableModel extractionModel,
            List<String> additionalTemplates,
            String extractionNamespace) {
        LinkedHashMap<String, String> templates = new LinkedHashMap<>();
        if (additionalTemplates != null) {
            additionalTemplates.stream()
                    .filter(Objects::nonNull)
                    .map(String::strip)
                    .filter(value -> !value.isBlank())
                    .forEach(value -> templates.put(value, value));
        }
        for (int row = 0; row < extractionModel.getRowCount(); row++) {
            if (!boolAt(extractionModel, row, 0)) {
                continue;
            }
            String key = valueAt(extractionModel, row, 6);
            if (key.startsWith("session.")) {
                key = key.substring("session.".length());
            }
            if (!key.isBlank()) {
                String namespace = "auth".equals(extractionNamespace) ? "auth" : "session";
                String template = "{{" + namespace + "." + key + "}}";
                templates.put(template, template);
            }
        }
        return List.copyOf(templates.keySet());
    }

    private List<String> selectedInjectionVariableTemplates() {
        SessionProfile profile = profileList.getSelectedValue();
        return profile == null ? List.of() : sessionManager.availableInjectionVariableTemplates(profile);
    }

    private String selectedInjectionVariableNamespace() {
        SessionProfile profile = profileList.getSelectedValue();
        return profile != null && profile.usesLinkedAuthProfile() ? "auth" : "session";
    }

    private static <T extends Enum<T>> T enumValue(Class<T> enumType, String raw, T fallback) {
        if (raw != null && !raw.isBlank()) {
            try {
                return Enum.valueOf(enumType, raw.strip());
            } catch (IllegalArgumentException ignored) {
                // fall through
            }
        }
        return fallback;
    }

    private static final class ToolSourceCellRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(
                JTable table,
                Object value,
                boolean isSelected,
                boolean hasFocus,
                int row,
                int column) {
            Component component = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            setText(displayTools(value));
            return component;
        }
    }

    private static final class InjectionValueCellRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(
                JTable table,
                Object value,
                boolean isSelected,
                boolean hasFocus,
                int row,
                int column) {
            Component component = super.getTableCellRendererComponent(
                    table, value, isSelected, hasFocus, row, column);
            int modelRow = table.convertRowIndexToModel(row);
            InjectRule.Target target = enumValue(InjectRule.Target.class,
                    cellText(table.getModel(), modelRow, 1), InjectRule.Target.REQUEST_HEADER);
            if (target == InjectRule.Target.REQUEST_AWS_SIGV4) {
                WrappedText text = new WrappedText(
                        AwsSigV4Form.displaySummary(value == null ? "" : value.toString()),
                        Math.max(1, table.getColumnModel().getColumn(column).getWidth()));
                text.setOpaque(true);
                text.setBackground(isSelected ? table.getSelectionBackground() : table.getBackground());
                text.setForeground(isSelected ? table.getSelectionForeground() : table.getForeground());
                int height = Math.max(table.getRowHeight(), text.getPreferredSize().height + 4);
                if (table.getRowHeight(row) != height) table.setRowHeight(row, height);
                return text;
            }
            return component;
        }
    }

    private static final class ToolSourceCellEditor extends AbstractCellEditor implements TableCellEditor {
        private final Component parent;
        private final JButton button = new JButton();
        private String value = "";

        private ToolSourceCellEditor(Component parent) {
            this.parent = parent;
            button.addActionListener(event -> chooseTools());
        }

        @Override
        public Object getCellEditorValue() {
            return value;
        }

        @Override
        public Component getTableCellEditorComponent(
                JTable table,
                Object value,
                boolean isSelected,
                int row,
                int column) {
            this.value = value == null ? "" : value.toString();
            button.setText(displayTools(this.value));
            return button;
        }

        private void chooseTools() {
            JCheckBox allTools = new JCheckBox("All tools");
            List<String> selected = splitTools(value);
            allTools.setSelected(selected.isEmpty());
            List<JCheckBox> boxes = new ArrayList<>();
            JPanel panel = new JPanel(new GridLayout(0, 1, 2, 2));
            panel.add(allTools);
            for (String toolType : COMMON_TOOL_TYPES) {
                JCheckBox box = new JCheckBox(toolType, selected.contains(toolType));
                boxes.add(box);
                panel.add(box);
            }
            allTools.addActionListener(event -> boxes.forEach(box -> box.setEnabled(!allTools.isSelected())));
            boxes.forEach(box -> box.setEnabled(!allTools.isSelected()));

            if (FormDialogs.showForm(parent, panel, "Tool sources")) {
                if (allTools.isSelected()) {
                    value = "";
                } else {
                    value = boxes.stream()
                            .filter(JCheckBox::isSelected)
                            .map(JCheckBox::getText)
                            .reduce((left, right) -> left + "," + right)
                            .orElse("");
                }
            }
            fireEditingStopped();
        }
    }

    private static final class SessionVariableTemplateCellEditor extends AbstractCellEditor
            implements TableCellEditor {
        private final DefaultTableModel injectionModel;
        private final DefaultTableModel extractionModel;
        private final Supplier<List<String>> additionalTemplatesSupplier;
        private final Supplier<String> extractionNamespaceSupplier;
        private JComboBox<String> combo;
        private boolean awsSigV4;
        private String value = "";

        private SessionVariableTemplateCellEditor(
                DefaultTableModel injectionModel,
                DefaultTableModel extractionModel,
                Supplier<List<String>> additionalTemplatesSupplier,
                Supplier<String> extractionNamespaceSupplier) {
            this.injectionModel = injectionModel;
            this.extractionModel = extractionModel;
            this.additionalTemplatesSupplier = additionalTemplatesSupplier;
            this.extractionNamespaceSupplier = extractionNamespaceSupplier;
        }

        @Override
        public Object getCellEditorValue() {
            if (awsSigV4) return value;
            Object value = combo == null ? "" : combo.getEditor().getItem();
            return value == null ? "" : value.toString();
        }

        @Override
        public Component getTableCellEditorComponent(
                JTable table,
                Object value,
                boolean isSelected,
                int row,
                int column) {
            int modelRow = table.convertRowIndexToModel(row);
            awsSigV4 = enumValue(InjectRule.Target.class,
                    cellText(injectionModel, modelRow, 1), InjectRule.Target.REQUEST_HEADER)
                    == InjectRule.Target.REQUEST_AWS_SIGV4;
            if (awsSigV4) {
                combo = null;
                this.value = value == null ? "" : value.toString();
                JButton button = new JButton(AwsSigV4Form.displaySummary(this.value));
                SwingUtilities.invokeLater(() -> AwsSigV4Form.edit(table, this.value).ifPresentOrElse(updated -> {
                    this.value = updated;
                    fireEditingStopped();
                }, this::fireEditingCanceled));
                return button;
            }
            combo = new JComboBox<>(availableSessionVariableTemplates(
                    extractionModel,
                    additionalTemplatesSupplier.get(),
                    extractionNamespaceSupplier.get()).toArray(String[]::new));
            combo.setEditable(true);
            combo.getEditor().setItem(value == null ? "" : value.toString());
            return combo;
        }
    }

    private record FlowOption(String id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private enum AuthSourceMode {
        LINKED_AUTH_PROFILE("Linked Auth Profile (recommended)"),
        STANDALONE_FLOW("Standalone Flow (legacy)");

        private final String label;

        AuthSourceMode(String label) {
            this.label = label;
        }

        @Override public String toString() {
            return label;
        }
    }

    private record AuthProfileOption(String id, String label) {
        @Override public String toString() {
            return label;
        }
    }
}
