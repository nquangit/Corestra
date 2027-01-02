package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.ConditionalCells;
import dev.nquangit.corestra.ui.component.AwsSigV4Form;
import dev.nquangit.corestra.integration.SessionTake;
import dev.nquangit.corestra.ui.component.EmptyHint;

import dev.nquangit.corestra.util.UniqueLabels;

import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.WrapLayout;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.LiveTrafficPanel;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.EnabledToggle;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.InlineMessage;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.PathPatterns;
import dev.nquangit.corestra.ui.component.RowMore;
import dev.nquangit.corestra.ui.component.SaveBar;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UnsavedChanges;
import dev.nquangit.corestra.ui.component.ActorAvatar;
import dev.nquangit.corestra.session.SessionScheduledJob;
import dev.nquangit.corestra.session.SessionSchedulerSnapshot;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.Scrollable;
import java.awt.CardLayout;
import java.awt.Rectangle;
import dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer;
import dev.nquangit.corestra.ui.component.StableSidebarSplitPane;

import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.session.SessionAction;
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
import dev.nquangit.corestra.session.StateEntry;
import dev.nquangit.corestra.session.StateSnapshot;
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
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthFailureRule;
import dev.nquangit.corestra.auth.AuthRuleType;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.http.json.JsonPathSelector;
import dev.nquangit.corestra.http.transform.ValueTransformService;
import dev.nquangit.corestra.session.SessionScopeCriterion;
import dev.nquangit.corestra.ui.access.AccessTables;
import dev.nquangit.corestra.ui.access.AuthOutcomeRulesTable;
import dev.nquangit.corestra.ui.component.UiTheme;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.awt.GridBagConstraints;
import java.awt.Insets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Swing editor for project-level Session Handler profiles and global state. The form is saved explicitly (live traffic
 * keeps using the stored profile until then); the Enabled switch, binds, login actions, the State tab and the list's
 * order act at once and leave open edits alone.
 */
public final class SessionHandlerPanel extends JPanel implements UnsavedChanges {
    private static final int GENERAL_TAB = 0, SCOPE_TAB = 1, INJECTION_TAB = 2, EXTRACTION_TAB = 3, SCHEDULER_TAB = 4;
    private static final int FIELD_WIDTH = 480;
    private static final int MAX_ERRORS = 5;
    private static final String STILL_SAVED = " · live traffic still uses the saved version";
    private static final String[] COMMON_TOOL_TYPES = {"PROXY", "REPEATER", "SCANNER", "INTRUDER", "EXTENSIONS"};
    private static final int INJECTION_TOOLS_COLUMN = 6;
    private static final int INJECTION_VALUE_COLUMN = 3;
    private static final int EXTRACTION_TOOLS_COLUMN = 8;
    /** Hidden column of the State table: tells its rows apart, so that a refresh keeps the selection. */
    private static final int STATE_ID = 4;
    private static final DateTimeFormatter STATE_UPDATED_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z");

    private static final String INJECTION_TAB_TIP =
            "Rules that write this profile's session into matching requests.";
    private static final String EXTRACTION_TAB_TIP =
            "Rules that update this profile's session state from live traffic.";

    private final SessionManager sessionManager;
    private final Supplier<List<FlowDefinition>> flowsSupplier;
    private final DefaultListModel<Object> profileListModel = new DefaultListModel<>();
    private final JList<Object> profileList = new JList<>(profileListModel) {
        @Override public String getToolTipText(java.awt.event.MouseEvent event) {
            return dev.nquangit.corestra.ui.component.PaintedHints.inList(this, event.getPoint());
        }

        private boolean onHeading;

        @Override public void setFixedCellHeight(int height) {
            super.setFixedCellHeight(-1); // headings are lower than sessions
        }

        /** With unsaved edits a click on another row's switch only toggles it: selecting the row would ask to leave. */
        @Override protected void processMouseEvent(java.awt.event.MouseEvent event) {
            int index = locationToIndex(event.getPoint());
            java.awt.Rectangle cell = index < 0 ? null : getCellBounds(index, index);
            if (event.getID() == java.awt.event.MouseEvent.MOUSE_PRESSED) onHeading = false;
            // the rows moved under the pointer when the press folded the group: what follows is not meant for the row there now
            if (onHeading && (event.getID() == java.awt.event.MouseEvent.MOUSE_RELEASED || event.getID() == java.awt.event.MouseEvent.MOUSE_CLICKED)) return;
            if (cell != null && cell.contains(event.getPoint()) && profileListModel.get(index) instanceof SessionGroups.Heading heading) {
                if (event.isPopupTrigger()) {
                    if (!filtered()) SessionGroups.menu(heading, () -> bringTogether(heading.group()),
                            () -> foldAllGroups(true), () -> foldAllGroups(false)).show(this, event.getX(), event.getY());
                } else if (event.getID() == java.awt.event.MouseEvent.MOUSE_PRESSED && SwingUtilities.isLeftMouseButton(event)) {
                    onHeading = true;
                    foldGroup(heading.group(), !heading.folded());
                }
                return;
            }
            boolean pressOrRelease = event.getID() == java.awt.event.MouseEvent.MOUSE_PRESSED
                    || event.getID() == java.awt.event.MouseEvent.MOUSE_RELEASED;
            if (pressOrRelease && SwingUtilities.isLeftMouseButton(event) && onSwitch(event.getPoint()) && hasUnsavedChanges()) return;
            super.processMouseEvent(event);
        }

        @Override protected void processMouseMotionEvent(java.awt.event.MouseEvent event) {
            if (onHeading && event.getID() == java.awt.event.MouseEvent.MOUSE_DRAGGED) return; // it selects no row on the way
            super.processMouseMotionEvent(event);
        }
    };
    private volatile java.util.function.Consumer<String> authProfileOpener;
    private final JTextField nameField = new JTextField();
    private final JCheckBox enabledCheck = new dev.nquangit.corestra.ui.component.SwitchBox("Enabled");
    private final JComboBox<AuthSourceMode> authSourceCombo = EnumLabels.combo(AuthSourceMode.values());
    private final JComboBox<AuthProfileOption> linkedAuthProfileCombo = new JComboBox<>();
    private final JComboBox<FlowOption> authFlowCombo = new JComboBox<>();
    private final JSpinner ttlSpinner = new JSpinner(new SpinnerNumberModel(0L, 0L, Long.MAX_VALUE, 60L));
    private final AuthOutcomeRulesTable failureRulesTable = new AuthOutcomeRulesTable("Failure Rules", List.of(), false, true)
            .caption("Session lost when any card matches · all conditions in a card must match");
    private final LiveTrafficPanel liveTraffic = new LiveTrafficPanel(this::formChanged);
    private final JPanel standaloneReloginSection = new JPanel(new BorderLayout(0, 6));
    private final JPanel linkedReloginSection = new JPanel(new BorderLayout(0, 4));
    private final WrappedText linkedReloginHint = new WrappedText("");
    private final JButton openProviderButton = StyledButton.neutral("Open Auth Provider →");
    private final JComboBox<SessionScopeMode> scopeModeCombo = EnumLabels.combo(SessionScopeMode.values());
    private final JCheckBox schedulerEnabledCheck = new dev.nquangit.corestra.ui.component.SwitchBox("Scheduled re-auth");
    private final JSpinner schedulerIntervalSpinner = new JSpinner(new SpinnerNumberModel(300L, 1L, Long.MAX_VALUE, 30L));
    private final JCheckBox schedulerStartupCheck = new dev.nquangit.corestra.ui.component.SwitchBox("Run at startup");
    private final JLabel nextRunLabel = new JLabel(" ");
    private Supplier<SessionSchedulerSnapshot> schedulerSnapshot = () -> null;
    private Consumer<String> providerOpener;
    private final SessionScopeTableModel criteriaModel = new SessionScopeTableModel();
    private final JLabel scopeLogicHint = new JLabel();
    private final SessionToolSourcesPanel toolSourcesPanel = new SessionToolSourcesPanel(this::toolSourcesChanged);
    private ProjectSettingsRepository settingsRepository;
    private final DefaultTableModel injectionModel = injectionTableModel();
    private final DefaultTableModel extractionModel = extractionTableModel();
    private final DefaultTableModel stateModel = nonEditableModel("Key", "Value", "Updated", "Type", "Id");
    private final JLabel stateInfo = new JLabel(" ");
    private final WrappedText stateSharedNote = new WrappedText("");
    private StateSnapshot stateSnapshot = new StateSnapshot(List.of(), 0L, 0L);
    private StateEdit lastEdit;
    private final JTable criteriaTable = EnumLabels.install(new JTable(criteriaModel));
    private final UndoSlot scopeUndo = new UndoSlot();
    private final UndoSlot injectionUndo = new UndoSlot();
    private final UndoSlot extractionUndo = new UndoSlot();
    private final SessionScopeEditorPanel scopeEditor = new SessionScopeEditorPanel(
            criteriaModel, criteriaTable, this::changeScopeRows, scopeUndo);
    private final JTable injectionTable = EnumLabels.install(new JTable(injectionModel));
    private final JTable extractionTable = EnumLabels.install(new JTable(extractionModel));
    private final JTable stateTable = new JTable(stateModel);
    private final JTabbedPane editorTabs = new JTabbedPane();
    private final JComboBox<SessionBinds.Choice> bindCombo = new JComboBox<>();
    private final JButton resetBindButton = new JButton(new ResetIcon());
    private final JButton releaseButton = StyledButton.neutral("Release");
    private final JLabel bindLabel = new JLabel("Session");
    private final JLabel bindStatus = new JLabel(" ");
    private final JPanel bindStrip = new JPanel(new BorderLayout(8, 0));
    private boolean bindUpdating;
    private JPanel injectionTab;
    private JPanel extractionTab;
    private final StatusPill statePill = new StatusPill("no session", UiPalette.Tone.MUTED) {
        @Override public Dimension getMinimumSize() { return getPreferredSize(); } // a long name is cut, never the state
    };
    private String statusText = " ";
    /** What the pill says while an action runs, by profile id: the list menu can start one next to another. */
    private final Map<String, String> running = new HashMap<>();
    /** While shown: minutes left and retry countdowns pass, and a user or provider may be switched off elsewhere. */
    private final javax.swing.Timer pillClock = new javax.swing.Timer(5_000, event -> refreshPills());
    /** At most four state refreshes a second under traffic, none while hidden. */
    private final javax.swing.Timer stateRefresh = new javax.swing.Timer(250, event -> refreshSelectedState());
    /** The shown profile's stored state changed since the last refresh. */
    private volatile boolean stateOutdated;
    private final JPanel injectionCards = new JPanel(new CardLayout());
    private final JPanel extractionCards = new JPanel(new CardLayout());
    private final List<WrappedText> linkedRuleNotes = new ArrayList<>();
    private final List<JButton> linkedRuleButtons = new ArrayList<>();
    private final JSpinner expirySeconds = new JSpinner(new SpinnerNumberModel(3600L, 1L, 31_536_000L, 60L));
    private final JButton undoButton = StyledButton.ghost("↶ Undo");
    private final JButton runAuthButton = StyledButton.neutral("Run Auth Now");
    private final JButton actionsButton = StyledButton.neutral("▾");
    private final Consumer<SessionProfileChangeEvent> profileChangeListener = this::handleProfileChange;
    private boolean refreshing;
    private final WrappedText archivedNote = new WrappedText("");
    private final WrappedText orderHint = new WrappedText("");
    private final FilterField filterField = new FilterField("Filter by name, group, provider or host", this, text -> filterChanged());
    private final JLabel pageName = new JLabel();
    private final JLabel savedVersionNote = muted("uses the saved version");
    private final JLabel linkedOffNote = muted("Off: Source is Standalone Flow");
    private final JLabel flowOffNote = muted("Off: Source is Linked Auth Profile");
    private final JPanel errorHolder = new JPanel(new BorderLayout());
    private final InlineMessage errorMessage = new InlineMessage(UiPalette.Tone.BAD, " ", null, null);
    private final SaveBar saveBar;
    private final List<JComponent> outlined = new ArrayList<>();
    /** After a Save that found errors: the marks follow the typing until none is left. */
    private boolean checkErrors;
    /** Why the store refused the last Save, until the next edit. */
    private String refused = "";
    /** The parts edited now ("Name, Scope"), or empty: painted on the list row. */
    private String unsavedParts = "";
    /** The same with the profile's name, read when the extension unloads (not on the EDT). */
    private volatile String unsavedNote = "";
    private ToIntBiFunction<String, String[]> ask = this::askUser;
    private volatile String loadedProfileId = "";
    private final FormField nameForm = new FormField("Name", SessionProfile::name, nameField::getText,
            profile -> nameField.setText(profile.name()));
    private final FormField linkForm = new FormField("Auth source",
            profile -> List.of(profile.linkedMode(), profile.linkedAuthProfileId()),
            () -> List.of(linkedSource(), selectedLinkedAuthProfileId()), profile -> {
                authSourceCombo.setSelectedItem(profile.linkedMode()
                        ? AuthSourceMode.LINKED_AUTH_PROFILE : AuthSourceMode.STANDALONE_FLOW);
                refreshLinkedAuthProfileOptions(profile.linkedAuthProfileId());
            });
    private final FormField flowForm = new FormField("Auth flow", profile -> profile.authConfig().mainAuthFlowId(),
            this::selectedFlowId, profile -> refreshFlowOptions(profile.authConfig().mainAuthFlowId()));
    private final FormField ttlForm = new FormField("TTL", profile -> profile.authConfig().ttlSeconds(), () -> number(ttlSpinner),
            profile -> showNumber(ttlSpinner, profile.authConfig().ttlSeconds()), () -> UnsavedChanges.typing(ttlSpinner));
    private final FormField failureRulesForm = new FormField("Failure rules", profile -> profile.authConfig().failureRules(),
            failureRulesTable::failureRules, profile -> failureRulesTable.setRules(profile.authConfig().failureRules()));
    private final FormField liveForm = new FormField("Live re-login",
            profile -> List.of(profile.authConfig().retryPolicy(), profile.authConfig().liveResend()), this::liveTrafficValue,
            profile -> liveTraffic.load(profile.authConfig().retryPolicy() != AuthRetryPolicy.NO_RETRY,
                    profile.authConfig().liveResend()));
    private final FormField scopeModeForm = new FormField("Scope", profile -> profile.scope().mode(),
            scopeModeCombo::getSelectedItem, profile -> scopeModeCombo.setSelectedItem(profile.scope().mode()));
    private final FormField criteriaForm = new FormField("Scope",
            profile -> List.of(profile.scope().criteria(), profile.scope().rules()), () -> cells(criteriaTable),
            this::fillCriteria, criteriaTable::isEditing);
    private final FormField toolsForm = new FormField("Requests from", profile -> profile.scope().tools(),
            toolSourcesPanel::sources, profile -> {
        toolSourcesPanel.setSources(profile.scope().tools());
        scopeEditor.setSources(profile.scope().tools());
    });
    private final FormField schedulerForm = new FormField("Scheduler", profile -> profile.scheduler().enabled(),
            schedulerEnabledCheck::isSelected, profile -> schedulerEnabledCheck.setSelected(profile.scheduler().enabled()));
    private final FormField intervalForm = new FormField("Scheduler", profile -> profile.scheduler().intervalSeconds(),
            () -> number(schedulerIntervalSpinner),
            profile -> showNumber(schedulerIntervalSpinner, profile.scheduler().intervalSeconds()),
            () -> UnsavedChanges.typing(schedulerIntervalSpinner));
    private final FormField startupForm = new FormField("Scheduler", profile -> profile.scheduler().runAtStartup(),
            schedulerStartupCheck::isSelected, profile -> schedulerStartupCheck.setSelected(profile.scheduler().runAtStartup()));
    private final FormField injectionForm = new FormField("Injection", SessionProfile::injectionRules,
            () -> cells(injectionTable), this::fillInjectionRules, injectionTable::isEditing);
    private final FormField extractionForm = new FormField("Extraction", SessionProfile::extractionRules,
            () -> cells(extractionTable), this::fillExtractionRules, extractionTable::isEditing);
    private final List<FormField> formFields = List.of(nameForm, linkForm, flowForm, ttlForm, failureRulesForm,
            liveForm, scopeModeForm, criteriaForm, toolsForm, injectionForm, extractionForm, schedulerForm, intervalForm,
            startupForm);
    /** Hidden while linked (the provider's rules and policy apply): they never block a save, and a save drops them. */
    private final List<FormField> standaloneOnly = List.of(liveForm, failureRulesForm, injectionForm, extractionForm);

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
        saveBar = new SaveBar(this, this::revert, this::save);
        installTableEditors();
        add(new StableSidebarSplitPane(buildProfileSide(), buildEditor(), 300).rememberWidth("sidebar.sessionHandler"),
                BorderLayout.CENTER);
        wireListeners();
        sessionManager.addProfileChangeListener(profileChangeListener);
        refreshProfiles(SessionProfile.GENERAL_ID);
    }

    /** Opens the Auth Provider drawer by provider id (installed by bootstrap); without it the "Open" buttons stay off. */
    public void setAuthProviderOpener(Consumer<String> opener) {
        providerOpener = opener;
        updateLinkedNotes();
    }

    /** Source of the scheduler's runtime view, for "Next run at" on the Scheduler tab (installed by bootstrap). */
    public void setSchedulerSnapshot(Supplier<SessionSchedulerSnapshot> snapshot) {
        schedulerSnapshot = snapshot == null ? () -> null : snapshot;
        updateNextRun();
    }

    /**
     * Reloads profiles and flow options from the backing manager. Parts with unsaved edits keep them.
     */
    public void refreshProfiles() {
        refreshProfiles(loadedProfileId.isBlank() ? SessionProfile.GENERAL_ID : loadedProfileId);
    }

    @Override
    public boolean hasUnsavedChanges() {
        return !loadedProfileId.isBlank() && formFields.stream().anyMatch(FormField::edited);
    }

    @Override
    public boolean saveChanges() {
        return save();
    }

    /**
     * Refuses an action that would replace or delete the stored profiles under an open edit.
     *
     * @throws IllegalStateException naming the profile and the unsaved parts
     */
    public void requireSaved() {
        if (!hasUnsavedChanges()) return;
        updateSaveState();
        throw new IllegalStateException("Session Handler has unsaved changes in " + unsavedNote + ". Save or revert them first");
    }

    /** The extension unloads and cannot ask: says in the Log what was not saved. */
    public void logUnsavedOnUnload() {
        if (!unsavedNote.isEmpty()) CorestraLog.warn(CorestraLog.Area.SESSION, "Session Handler",
                "Unloaded with unsaved changes in " + unsavedNote + ": they are lost, the saved version is kept", "");
    }

    private void installTableEditors() {
        criteriaTable.getColumnModel().getColumn(0)
                .setCellEditor(new DefaultCellEditor(EnumLabels.combo(SessionCriterionType.values())));
        injectionTable.getColumnModel().getColumn(1)
                .setCellEditor(new DefaultCellEditor(EnumLabels.combo(InjectRule.Target.editable())));
        injectionTable.getColumnModel().getColumn(4)
                .setCellEditor(new DefaultCellEditor(EnumLabels.combo(InjectRule.WriteStrategy.values())));
        injectionTable.getColumnModel().getColumn(INJECTION_VALUE_COLUMN)
                .setCellEditor(new SessionVariableTemplateCellEditor(
                        injectionModel,
                        extractionModel,
                        this::selectedInjectionVariableTemplates,
                        this::selectedInjectionVariableNamespace));
        injectionTable.getColumnModel().getColumn(INJECTION_VALUE_COLUMN)
                .setCellRenderer(new InjectionValueCellRenderer());
        extractionTable.getColumnModel().getColumn(1)
                .setCellEditor(new DefaultCellEditor(EnumLabels.combo(ExtractRule.SourceSide.values())));
        extractionTable.getColumnModel().getColumn(2)
                .setCellEditor(new DefaultCellEditor(EnumLabels.combo(ExtractRule.ExtractorType.selectableValues())));
        extractionTable.getColumnModel().getColumn(4)
                .setCellEditor(new DefaultCellEditor(EnumLabels.combo(ExtractRule.RegexSource.values())));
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
        profileList.setCellRenderer(new ProfileCellRenderer());
        profileList.setSelectionModel(new SessionGroups.Selection(profileListModel));
        profileList.setFixedCellHeight(-1);
        for (boolean fold : new boolean[]{true, false}) {
            profileList.getInputMap().put(javax.swing.KeyStroke.getKeyStroke(fold ? "LEFT" : "RIGHT"), "corestra.fold" + fold);
            profileList.getActionMap().put("corestra.fold" + fold, new javax.swing.AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent event) {
                    if (selectedProfile() != null && headings().anyMatch(heading -> heading.members().contains(selectedProfile()))) {
                        foldGroup(sessionManager.groupOf(selectedProfile()), fold);
                    }
                }
            });
        }
        // TransferHandler, not a mouse listener: a press must keep selecting the profile.
        if (!java.awt.GraphicsEnvironment.isHeadless()) profileList.setDragEnabled(true);
        profileList.setDropMode(DropMode.INSERT);
        profileList.setTransferHandler(new ProfileReorderHandler());
        RowActions.on(profileList)
                .add("Add profile", this::addProfile)
                .edit("Rename", this::focusNameField)
                .item("Duplicate", this::duplicateSelectedProfile)
                .item("Auth actions…", this::showActionMenuOnList).group(MenuGroup.RUN)
                .item("Open Auth Profile", this::openLinkedAuthProfile)
                .hiddenWhen(() -> authProfileOpener == null || linkedAuthProfileOfSelection().isEmpty())
                .item("Bind to session…", this::openBindSelector)
                .item("Unbind / back to own session", this::unbindSelectedProfile)
                .item("Move up", dev.nquangit.corestra.actions.HotkeyAction.MOVE_UP, () -> moveSelectedProfile(-1))
                .item("Move down", dev.nquangit.corestra.actions.HotkeyAction.MOVE_DOWN, () -> moveSelectedProfile(1))
                .item("Bring group together…", () -> bringTogether(sessionManager.groupOf(selectedProfile())))
                .shownAs(() -> SessionGroups.togetherText(sessionManager.groupOf(selectedProfile())))
                .hiddenWhen(() -> filtered() || headings().noneMatch(heading -> heading.split() && heading.members().contains(selectedProfile())))
                .add("Collapse all groups", () -> foldAllGroups(true)).group(MenuGroup.EDIT).hiddenWhen(() -> filtered() || headings().findAny().isEmpty())
                .add("Expand all groups", () -> foldAllGroups(false)).group(MenuGroup.EDIT).hiddenWhen(() -> filtered() || headings().findAny().isEmpty() || !groups.anyFolded())
                .remove("Delete profile", this::deleteSelectedProfile)
                .clearAll("session profiles", () -> listedForDelete().size(), this::deleteAllProfiles)
                .install();
        EnabledToggle.install(profileList, "Session profile", () -> true, "",
                index -> index < 0 || index >= profileListModel.getSize()
                        || !(profileListModel.getElementAt(index) instanceof SessionProfile profile) ? java.util.Optional.empty()
                        : java.util.Optional.of(toggleRow(profile)),
                (index, point) -> {
                    if (!(profileListModel.getElementAt(index) instanceof SessionProfile)) return false;
                    java.awt.Rectangle cell = profileList.getCellBounds(index, index);
                    int fh = ActorAvatar.geometryFontHeight(profileList);
                    return ActorAvatar.switchHit(
                            ProfileCellRenderer.switchBounds(cell.width, profileList.getVisibleRect().width, cell.height, fh), fh, point);
                },
                profileList::repaint);

        JPanel side = new JPanel(new BorderLayout(0, 4));
        side.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 4));
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.add(new JLabel("Session profiles"), BorderLayout.NORTH);
        top.add(filterField, BorderLayout.CENTER);
        side.add(top, BorderLayout.NORTH);
        side.add(new JScrollPane(profileList), BorderLayout.CENTER);
        JPanel notes = new JPanel(new BorderLayout(0, 4));
        notes.add(archivedNote, BorderLayout.NORTH);
        notes.add(orderHint, BorderLayout.CENTER);
        side.add(notes, BorderLayout.SOUTH);
        return side;
    }

    private boolean onSwitch(java.awt.Point point) {
        int index = profileList.locationToIndex(point);
        java.awt.Rectangle cell = index < 0 ? null : profileList.getCellBounds(index, index);
        if (cell == null || !cell.contains(point) || !(profileListModel.get(index) instanceof SessionProfile)) return false;
        int fh = ActorAvatar.geometryFontHeight(profileList);
        return ActorAvatar.switchHit(ProfileCellRenderer.switchBounds(cell.width, profileList.getVisibleRect().width, cell.height, fh),
                fh, new java.awt.Point(point.x - cell.x, point.y - cell.y));
    }

    /** Folded group headings of the list. */
    private final SessionGroups groups = new SessionGroups("corestra.sessionHandler.collapsed");
    /** The listed profiles in priority order, also those in a folded group. */
    private List<SessionProfile> listed = List.of();

    /** Reads and then keeps the folded groups in the user's preferences. */
    public void usePreferences(java.util.function.Function<String, String> reader, java.util.function.BiConsumer<String, String> writer) {
        groups.usePreferences(reader, writer);
        fillList(loadedProfileId);
    }

    private SessionProfile selectedProfile() {
        return profileList.getSelectedValue() instanceof SessionProfile profile ? profile : null;
    }

    private java.util.stream.Stream<SessionGroups.Heading> headings() {
        return java.util.Collections.list(profileListModel.elements()).stream()
                .filter(SessionGroups.Heading.class::isInstance).map(SessionGroups.Heading.class::cast);
    }

    private void foldGroup(String group, boolean fold) {
        if (filtered()) {
            Toast.show(profileList, "Every match is shown while the filter is on; clear it to fold groups.");
            return;
        }
        groups.fold(group, fold);
        fillList(loadedProfileId);
    }

    private void foldAllGroups(boolean fold) {
        if (filtered()) return;
        groups.foldAll(fold ? headings().map(SessionGroups.Heading::group).toList() : List.of());
        fillList(loadedProfileId);
    }

    private void bringTogether(String group) {
        if (!SessionGroups.bringTogether(this, sessionManager, group)) return;
        refreshProfiles(loadedProfileId);
        setStatus("The sessions of " + group + " stand together. The first enabled profile whose scope matches wins.");
    }

    private JPanel buildEditor() {
        JTabbedPane tabs = editorTabs;
        injectionTab = buildRuleTab(injectionTable, injectionModel, this::addInjectionRule,
                () -> removeSelectedRows(injectionTable, injectionUndo), injectionUndo, injectionCards, "Injection rules");
        extractionTab = buildRuleTab(extractionTable, extractionModel, this::addExtractionRule,
                () -> removeSelectedRows(extractionTable, extractionUndo), extractionUndo, extractionCards, "Extraction rules");
        tabs.addTab("General", buildGeneralTab());
        tabs.addTab("Scope", buildScopeTab());
        tabs.addTab("Injection", injectionTab);
        tabs.addTab("Extraction", extractionTab);
        tabs.addTab("Scheduler", buildSchedulerTab());
        tabs.addTab("State", buildStateTab());
        tabs.setToolTipTextAt(2, INJECTION_TAB_TIP);
        tabs.setToolTipTextAt(3, EXTRACTION_TAB_TIP);

        runAuthButton.addActionListener(event -> runSelectedAction(SessionAction.AUTO));
        runAuthButton.setToolTipText("Run the auth policy now (validate, refresh, login), even if the state is still fresh.");
        actionsButton.addActionListener(event -> showActionMenu(actionsButton, 0, actionsButton.getHeight()));
        actionsButton.setToolTipText("Login, refresh, validate, keep-alive or expire this session on demand.");
        statePill.setToolTipText("State of the selected profile's session; results of actions appear as toasts");
        stateRefresh.setRepeats(false);
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) == 0) return;
            stateOutdated = true;
            refreshSelectedState();
        });
        statePill.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) == 0) return;
            if (statePill.isShowing()) { refreshPills(); pillClock.start(); } else pillClock.stop();
        });

        pageName.setFont(pageName.getFont().deriveFont(java.awt.Font.BOLD, pageName.getFont().getSize2D() + 2f));
        pageName.setMinimumSize(new Dimension(0, 0)); // only a name longer than the whole line is cut
        savedVersionNote.setToolTipText("Login actions run the saved profile, not the unsaved changes in the form");
        savedVersionNote.setVisible(false);
        JPanel runAuth = new JPanel();
        runAuth.setLayout(new BoxLayout(runAuth, BoxLayout.X_AXIS));
        runAuth.add(runAuthButton);
        runAuth.add(Box.createHorizontalStrut(2));
        runAuth.add(actionsButton);
        JPanel actions = new JPanel(new WrapLayout(java.awt.FlowLayout.LEFT, 4, 2));
        JPanel facts = new JPanel();
        facts.setLayout(new BoxLayout(facts, BoxLayout.X_AXIS));
        facts.add(pageName);
        facts.add(Box.createHorizontalStrut(12));
        facts.add(enabledCheck); // acts at once, so it does not stand in the form above Save
        facts.add(Box.createHorizontalStrut(12));
        facts.add(statePill);
        JPanel title = new JPanel(new BorderLayout()) {
            /** Pushes the buttons to the right edge, or below when they do not fit beside it. */
            @Override public Dimension getPreferredSize() {
                Dimension own = super.getPreferredSize();
                java.awt.Insets insets = actions.getInsets();
                int line = actions.getWidth() - insets.left - insets.right - 2 * 4;
                if (line <= 0) return own;
                int beside = line;
                for (java.awt.Component part : actions.getComponents()) {
                    if (part != this && part.isVisible()) beside -= part.getPreferredSize().width + 4;
                }
                return new Dimension(facts.getPreferredSize().width <= beside ? beside : line, own.height);
            }

            /** The note takes only room that is left, whole or not at all: the save bar says it too, and an edit moves no button. */
            @Override public void doLayout() {
                int own = Math.min(facts.getPreferredSize().width, getWidth());
                int note = savedVersionNote.getPreferredSize().width;
                facts.setBounds(0, 0, own, getHeight());
                savedVersionNote.setBounds(getWidth() - note, 0, own + 12 + note <= getWidth() ? note : 0, getHeight());
            }
        };
        title.add(facts, BorderLayout.CENTER);
        title.add(savedVersionNote, BorderLayout.EAST);
        actions.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0)); // and the layout's gap of 4
        actions.add(title);
        actions.add(runAuth);
        if (settingsRepository != null) {
            JButton choose = StyledButton.neutral("Send with session…");
            choose.setToolTipText("Project-wide: ask which existing session to use for matching live requests.");
            choose.addActionListener(event -> SessionSelectionSettingsDialog.open(this, settingsRepository));
            actions.add(choose);
            JButton pwnFox = StyledButton.neutral("PwnFox colours…");
            pwnFox.setToolTipText("Project-wide: send requests from a PwnFox container as the Auth Profile mapped to its colour.");
            pwnFox.addActionListener(event -> PwnFoxColoursDialog.open(this, settingsRepository, sessionManager));
            actions.add(pwnFox);
        }

        JPanel north = new JPanel(new BorderLayout(0, 2)); // and 2 of the line above
        north.add(actions, BorderLayout.NORTH);
        north.add(buildBindStrip(), BorderLayout.SOUTH);
        JPanel editor = new JPanel(new BorderLayout(0, 4));
        editor.add(north, BorderLayout.NORTH);
        editor.add(tabs, BorderLayout.CENTER);
        errorHolder.add(errorMessage, BorderLayout.CENTER);
        errorHolder.setVisible(false);
        JPanel south = new JPanel(new BorderLayout(0, 4));
        south.add(errorHolder, BorderLayout.NORTH);
        south.add(saveBar, BorderLayout.SOUTH);
        editor.add(south, BorderLayout.SOUTH);
        return editor;
    }

    private JComponent buildGeneralTab() {
        ttlSpinner.setPreferredSize(new Dimension(110, ttlSpinner.getPreferredSize().height));
        ttlSpinner.setToolTipText("Standalone: auth state counts as stale after this many seconds (0 = no expiry).");
        JComponent authentication = form(
                "Source", authSourceCombo,
                "Auth Profile", buildLinkedAuthProfileSelector(),
                "", linkedOffNote,
                "Auth flow", authFlowCombo,
                "TTL", flow(ttlSpinner, new JLabel("seconds (0 = no expiry)")),
                "", flowOffNote);

        JPanel openRow = flow(openProviderButton);
        openProviderButton.addActionListener(event -> openLinkedProvider());
        linkedReloginSection.setOpaque(false);
        linkedReloginSection.add(Section.stack(Section.of("Live re-login", null, linkedReloginHint), openRow),
                BorderLayout.NORTH);
        standaloneReloginSection.setOpaque(false);
        liveTraffic.setStripIdentityShown(false); // a standalone profile has no user to strip another for
        standaloneReloginSection.add(Section.stack(
                Section.of("Live re-login", "Standalone profiles re-run their auth flow when a failure rule matches.",
                        liveTraffic),
                Section.header("Failure rules", "Any enabled card matching a Session Handler response means the session"
                        + " was lost. Leave empty to rely on TTL only.")), BorderLayout.NORTH);
        standaloneReloginSection.add(failureRulesTable, BorderLayout.CENTER);

        WidthTracking content = new WidthTracking(new BorderLayout(0, 4));
        content.setBorder(BorderFactory.createEmptyBorder(4, 10, 8, 10));
        content.add(Section.stack(
                Section.of("Profile", null, form("Name", nameField)),
                Section.of("Authentication", "Linked: an Auth Profile's credentials, state and provider flows"
                        + " (recommended). Standalone: this profile's own flow and state.", authentication),
                linkedReloginSection), BorderLayout.NORTH);
        content.add(standaloneReloginSection, BorderLayout.CENTER);
        return scrolling(content);
    }

    private static JScrollPane scrolling(WidthTracking content) {
        JScrollPane scroll = new JScrollPane(content);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    /** A panel that fills the scroll pane's width and scrolls vertically. */
    private static final class WidthTracking extends JPanel implements Scrollable {
        WidthTracking(java.awt.LayoutManager layout) {
            super(layout);
        }

        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 16; }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(16, visible.height - 32);
        }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() {
            return getParent() != null && getParent().getHeight() > getPreferredSize().height;
        }
    }

    private JPanel buildLinkedAuthProfileSelector() {
        JButton reload = StyledButton.neutral("Reload");
        reload.setToolTipText("Reload shared profiles from Authentication.");
        reload.addActionListener(event -> {
            AuthProfileOption selected = (AuthProfileOption) linkedAuthProfileCombo.getSelectedItem();
            refreshing = true; // the items are rebuilt: the "None" shown meanwhile is no edit
            try {
                refreshLinkedAuthProfileOptions(selected == null ? "" : selected.id());
            } finally {
                refreshing = false;
            }
            updateAuthSourceControls();
            formChanged();
        });
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.add(linkedAuthProfileCombo, BorderLayout.CENTER);
        row.add(reload, BorderLayout.EAST);
        return row;
    }

    private JComponent buildScopeTab() {
        WidthTracking panel = new WidthTracking(new BorderLayout(0, 6));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        top.add(new JLabel("Scope mode"));
        top.add(scopeModeCombo);
        top.add(scopeLogicHint);
        // Request sources apply in both scope modes, so they sit above the mode selector.
        JPanel north = new JPanel(new BorderLayout(0, 6));
        north.add(toolSourcesPanel, BorderLayout.NORTH);
        north.add(top, BorderLayout.SOUTH);
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        updateScopeRuleChoices();
        panel.add(north, BorderLayout.NORTH);
        panel.add(scopeEditor, BorderLayout.CENTER);
        return scrolling(panel);
    }

    private void changeScopeRows(Runnable mutation) {
        changeRows(criteriaTable, scopeUndo, mutation);
    }

    /** Runs one change of a rule table as a form edit; rows it removes can be put back with Undo. */
    private void changeRows(JTable table, UndoSlot slot, Runnable mutation) {
        stopEditing(table);
        DefaultTableModel model = (DefaultTableModel) table.getModel();
        List<java.util.Vector> before = List.copyOf(model.getDataVector());
        quietly(() -> {
            mutation.run();
            updateScopeRuleChoices();
        });
        java.util.Set<java.util.Vector> kept = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        kept.addAll(model.getDataVector());
        List<Integer> removed = new ArrayList<>();
        for (int i = 0; i < before.size(); i++) if (!kept.contains(before.get(i))) removed.add(i);
        if (!removed.isEmpty()) {
            before.forEach(kept::remove);
            Map<java.util.Vector, List<?>> placeholders = new java.util.IdentityHashMap<>(); // "matches nothing" rows an emptied rule got
            kept.forEach(row -> placeholders.put(row, new ArrayList<Object>(row)));
            String what = table == criteriaTable ? "condition" : "rule";
            slot.offer(table, "Deleted " + removed.size() + " " + what + (removed.size() == 1 ? "" : "s"), () -> {
                stopEditing(table);
                quietly(() -> {
                    for (int row = model.getRowCount() - 1; row >= 0; row--) {
                        Object now = model.getDataVector().get(row);
                        if (now.equals(placeholders.get(now))) model.removeRow(row);
                    }
                    for (int index : removed) model.insertRow(Math.min(index, model.getRowCount()), before.get(index));
                    updateScopeRuleChoices();
                    if (table == criteriaTable) scopeEditor.selectGroup(criteriaModel.ruleAt(Math.min(removed.get(0), model.getRowCount() - 1)));
                });
                formChanged();
            });
        }
        formChanged();
    }

    /** Runs {@code change} without the model listeners taking its steps for edits. */
    private void quietly(Runnable change) {
        boolean wasRefreshing = refreshing;
        refreshing = true;
        try {
            change.run();
        } finally {
            refreshing = wasRefreshing;
        }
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

    private JPanel buildRuleTab(JTable table, DefaultTableModel model, Runnable addAction, Runnable removeAction,
                                UndoSlot undo, JPanel cards, String title) {
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        RowActions actions = RowActions.on(table)
                .add("Add rule", addAction)
                .item("Duplicate", () -> duplicateSelectedRow(table))
                .remove(removeAction)
                .add("Clear all rules", () -> changeRows(table, undo, () -> model.setRowCount(0)))
                .group(MenuGroup.DELETE).hiddenWhen(() -> model.getRowCount() == 0)
                .undo(undo)
                .install();
        JPanel rules = new JPanel(new BorderLayout(0, 4));
        rules.add(actions.headerBar(title), BorderLayout.NORTH);
        rules.add(EmptyHint.wrap(table, "No rules yet.", EmptyHint.action("+ Add rule", addAction)), BorderLayout.CENTER);
        // Linked profiles keep the tab (stable tab order) and say where their rules live instead.
        WrappedText note = new WrappedText("");
        JButton open = StyledButton.neutral("Open Auth Provider →");
        open.addActionListener(event -> openLinkedProvider());
        linkedRuleNotes.add(note);
        linkedRuleButtons.add(open);
        JPanel linked = new JPanel(new BorderLayout(0, 6));
        JPanel openRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        openRow.add(open);
        linked.add(Section.stack(Section.of("Rules come from the Auth Provider", null, note), openRow), BorderLayout.NORTH);
        cards.add(rules, "rules");
        cards.add(linked, "linked");
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(cards, BorderLayout.CENTER);
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        return panel;
    }

    /** Linked profiles take injection/extraction from their Auth Provider: the rule tabs show where, not a table. */
    private void updateRuleTabs() {
        boolean linked = authSourceCombo.getSelectedItem() == AuthSourceMode.LINKED_AUTH_PROFILE;
        ((CardLayout) injectionCards.getLayout()).show(injectionCards, linked ? "linked" : "rules");
        ((CardLayout) extractionCards.getLayout()).show(extractionCards, linked ? "linked" : "rules");
        updateLinkedNotes();
    }

    /** Provider id and name of the selected linked Auth Profile, or null. */
    private String[] linkedProvider() {
        AuthProfileOption option = (AuthProfileOption) linkedAuthProfileCombo.getSelectedItem();
        if (option == null || option.id().isBlank()) return null;
        String providerId = sessionManager.linkedAuthProfiles().stream().filter(p -> p.id().equals(option.id()))
                .map(AuthProfile::providerId).findFirst().orElse("");
        if (providerId.isBlank() || AuthProfile.MANUAL_PROVIDER_ID.equals(providerId)) return null;
        return new String[]{providerId, sessionManager.linkedAuthProviderName(option.id())};
    }

    private void updateLinkedNotes() {
        String[] provider = linkedProvider();
        String text = provider == null
                ? "Linked profiles take injection, extraction, re-login and live resend from the Auth Provider of the"
                + " selected Auth Profile. Pick an Auth Profile on the General tab."
                : "Injection, extraction, failure rules, target retry and live resend come from Auth Provider \""
                + provider[1] + "\". Set per-user values in the Auth Profile.";
        linkedRuleNotes.forEach(note -> note.setText(text));
        linkedReloginHint.setText(text);
        String label = provider == null ? "Open Auth Provider →" : "Open " + dev.nquangit.corestra.ui.component.ChooserPopup.clip(provider[1], 40) + " →";
        for (JButton button : List.of(linkedRuleButtons.toArray(JButton[]::new))) {
            button.setText(label);
            button.setEnabled(provider != null && providerOpener != null);
        }
        openProviderButton.setText(label);
        openProviderButton.setEnabled(provider != null && providerOpener != null);
    }

    private void openLinkedProvider() {
        String[] provider = linkedProvider();
        if (provider != null && providerOpener != null) providerOpener.accept(provider[0]);
    }

    private JPanel buildSchedulerTab() {
        String tip = "With a linked provider's Keep-alive Flow the scheduler maintains the session;"
                + " otherwise it re-runs authentication. Keep the interval below the server timeout."
                + " TTL only marks auth stale and never sends requests.";
        schedulerEnabledCheck.setToolTipText(Tooltips.text(tip));
        schedulerIntervalSpinner.setToolTipText(Tooltips.text(tip));
        schedulerStartupCheck.setToolTipText("Also run once when Burp loads the project");
        schedulerIntervalSpinner.setPreferredSize(new Dimension(110, schedulerIntervalSpinner.getPreferredSize().height));
        JPanel every = flow(schedulerIntervalSpinner, new JLabel("seconds"));
        JComponent form = form("", schedulerEnabledCheck, "Every", every, "", schedulerStartupCheck, "Next run", nextRunLabel);
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        panel.add(Section.stack(Section.of("Scheduled re-auth", tip, form)), BorderLayout.NORTH);
        panel.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentShown(java.awt.event.ComponentEvent e) {
                updateNextRun();
            }
        });
        return panel;
    }

    /** "Next run at …" from the scheduler's runtime view of the loaded profile, as saved. */
    private void updateNextRun() {
        SessionSchedulerSnapshot snapshot;
        try {
            snapshot = schedulerSnapshot.get();
        } catch (RuntimeException unavailable) {
            snapshot = null;
        }
        SessionScheduledJob job = snapshot == null ? null : snapshot.jobs().stream()
                .filter(j -> j.profileId().equals(loadedProfileId)).findFirst().orElse(null);
        String text;
        SessionProfile stored = storedProfile(loadedProfileId);
        if (stored == null || !stored.scheduler().enabled()) text = "Off";
        else if (job == null || job.nextRunAtEpochMillis() <= 0L) text = snapshot == null ? "Shown once the scheduler runs" : "Not scheduled yet";
        else text = DateTimeFormatter.ofPattern("HH:mm:ss").format(Instant.ofEpochMilli(job.nextRunAtEpochMillis())
                .atZone(ZoneId.systemDefault())) + (job.lastOutcome() == null || job.lastOutcome().isBlank() ? ""
                : " · last: " + job.lastOutcome());
        nextRunLabel.setText(text);
    }

    private JPanel buildStateTab() {
        stateTable.setFillsViewportHeight(true);
        stateTable.getColumnModel().removeColumn(stateTable.getColumnModel().getColumn(STATE_ID));
        javax.swing.table.DefaultTableCellRenderer cutText = AccessTables.cutText(false);
        javax.swing.table.TableCellRenderer cells = (table, value, selected, focused, row, column) -> {
            Component cell = cutText.getTableCellRendererComponent(table, value, selected, focused, row, column);
            if (!selected) {
                int at = table.convertRowIndexToModel(row);
                cell.setForeground(table.convertColumnIndexToModel(column) == 1 && isJarCookie(at) && stateEntry(at).deleted() ? UiPalette.muted() : table.getForeground());
            }
            return cell;
        };
        for (int column = 0; column < STATE_ID; column++) stateTable.getColumnModel().getColumn(column).setCellRenderer(cells);
        JButton clearButton = StyledButton.danger("Clear state");
        clearButton.addActionListener(event -> clearSelectedState());
        undoButton.setToolTipText("Undo the last state edit");
        undoButton.addActionListener(event -> undoStateEdit());
        undoButton.setEnabled(false);
        RowActions actions = RowActions.on(stateTable)
                .add("Add value…", this::addStateEntry)
                .edit("Edit…", this::editStateEntry)
                .copy("Copy placeholder", row -> isJarCookie(row) ? stateEntry(row).key() + "=" + stateEntry(row).value() : stateEntry(row).placeholder())
                .shownAs(() -> stateTable.getSelectedRow() >= 0 && isJarCookie(stateTable.convertRowIndexToModel(stateTable.getSelectedRow()))
                        ? "Copy name=value" : "Copy placeholder")
                .copyValue("Copy value", row -> stateEntry(row).value())
                .add("Set expiry…", () -> expirySeconds.requestFocusInWindow()).group(dev.nquangit.corestra.ui.component.MenuGroup.EDIT)
                .add("Undo last edit", this::undoStateEdit).group(dev.nquangit.corestra.ui.component.MenuGroup.EDIT)
                .remove("Delete", this::deleteStateEntries)
                .install();
        expirySeconds.setPreferredSize(new Dimension(100, expirySeconds.getPreferredSize().height));
        JButton setExpiry = StyledButton.ghost("Set");
        setExpiry.setToolTipText("Expire this many seconds from now");
        setExpiry.addActionListener(event -> setStateExpiry(System.currentTimeMillis()
                + ((Number) expirySeconds.getValue()).longValue() * 1_000L));
        JButton never = StyledButton.ghost("Never");
        never.setToolTipText("The values never expire");
        never.addActionListener(event -> setStateExpiry(0L));
        JButton now = StyledButton.ghost("Expire now");
        now.setToolTipText("Keep the values but mark them expired: the next matching request authenticates again (without a flow"
                + " that logs in, they are still sent)");
        now.addActionListener(event -> setStateExpiry(System.currentTimeMillis()));
        JPanel expiry = flow(new JLabel("Expiry"), stateInfo, new JLabel("· expires in"), expirySeconds,
                new JLabel("s"), setExpiry, never, now);

        JPanel north = new JPanel(new BorderLayout(0, 4));
        north.add(actions.headerBar("Stored values").addTrailing(undoButton).addTrailing(clearButton), BorderLayout.NORTH);
        north.add(expiry, BorderLayout.CENTER);
        north.add(stateSharedNote, BorderLayout.SOUTH);
        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        panel.add(north, BorderLayout.NORTH);
        panel.add(EmptyHint.wrap(stateTable, "No stored values yet.", EmptyHint.action("+ Add value", this::addStateEntry)),
                BorderLayout.CENTER);
        return panel;
    }

    private static JPanel flow(Component... parts) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        row.setOpaque(false);
        for (Component part : parts) row.add(part);
        return row;
    }

    /** Label/field grid: labels without colons; buttons and spinners keep their size. */
    private static JPanel form(Object... labelsAndFields) {
        JPanel form = new JPanel(new dev.nquangit.corestra.ui.component.ShrinkingGridBagLayout());
        form.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 0, 3, 8);
        c.anchor = GridBagConstraints.WEST;
        for (int i = 0; i + 1 < labelsAndFields.length; i += 2) {
            Component field = (Component) labelsAndFields[i + 1];
            c.gridy = i / 2;
            c.gridx = 0;
            c.weightx = 0;
            c.fill = GridBagConstraints.NONE;
            JLabel label = new JLabel(String.valueOf(labelsAndFields[i]));
            label.setLabelFor(field);
            form.add(label, c);
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.NONE;
            form.add(field instanceof javax.swing.AbstractButton || field instanceof JSpinner || field instanceof JLabel
                    ? field : fieldWidth(field), c);
        }
        return form;
    }

    /** A field as wide as the form allows, up to {@link #FIELD_WIDTH}; hidden together with the field. */
    private static JPanel fieldWidth(Component field) {
        JPanel holder = new JPanel(new BorderLayout()) {
            @Override public Dimension getPreferredSize() {
                return new Dimension(FIELD_WIDTH, super.getPreferredSize().height);
            }
        };
        holder.setOpaque(false);
        holder.add(field);
        return holder;
    }

    private static JLabel muted(String text) {
        return new JLabel(text) {
            @Override public Color getForeground() {
                return UiPalette.muted();
            }
        };
    }

    private StateEntry stateEntry(int modelRow) {
        return stateSnapshot.entries().get(modelRow);
    }

    private boolean isJarCookie(int modelRow) {
        return modelRow < stateSnapshot.entries().size() && stateEntry(modelRow).bucket() == StateEntry.Bucket.JAR_COOKIE;
    }

    private boolean hasJarCookies() {
        return stateSnapshot.entries().stream().anyMatch(entry -> entry.bucket() == StateEntry.Bucket.JAR_COOKIE);
    }

    /** "session", "until 2026-12-27 15:00" or "ended …". */
    private static String cookieEnd(StateEntry cookie) {
        return cookie.endsAt() == 0L ? "session"
                : (cookie.endsAt() > System.currentTimeMillis() ? "until " : "ended ") + SessionTake.time(cookie.endsAt());
    }

    private void addStateEntry() {
        SessionProfile profile = selectedProfile();
        if (profile == null) return;
        // a new cookie starts at the host of the others: "every host" is a choice, not a default
        StateEntry blank = sessionManager.showsCookies(profile) ? new StateEntry(StateEntry.Bucket.JAR_COOKIE, "", "").cookie("", "",
                stateSnapshot.entries().stream().map(StateEntry::host).filter(host -> !host.isEmpty()).findFirst().orElse(""), "/", 0L)
                : new StateEntry(profile.usesLinkedAuthProfile() ? StateEntry.Bucket.VARIABLE : StateEntry.Bucket.VALUE, "", "");
        showStateEntryDrawer(profile, blank, "Add value", added -> {
            saveState(profile, List.of(new StateChange(null, added)), null, null);
        });
    }

    private void editStateEntry() {
        SessionProfile profile = selectedProfile();
        int row = stateTable.getSelectedRow();
        if (profile == null || row < 0) return;
        int index = stateTable.convertRowIndexToModel(row);
        StateEntry current = stateEntry(index);
        showStateEntryDrawer(profile, current, "Edit value",
                edited -> saveState(profile, List.of(new StateChange(current, edited)), null, null));
    }

    private void deleteStateEntries() {
        SessionProfile profile = selectedProfile();
        if (profile == null || stateTable.getSelectedRowCount() == 0) return;
        saveState(profile, java.util.Arrays.stream(stateTable.getSelectedRows())
                .mapToObj(row -> new StateChange(stateEntry(stateTable.convertRowIndexToModel(row)), null)).toList(), null, null);
    }

    /** One drawer for adding or editing a stored value; Save applies it, closing discards it. */
    private void showStateEntryDrawer(SessionProfile profile, StateEntry current, String title, Consumer<StateEntry> save) {
        JComboBox<StateEntry.Bucket> bucket = new JComboBox<>(new StateEntry.Bucket[]{
                StateEntry.Bucket.VARIABLE, StateEntry.Bucket.HEADER, sessionManager.showsCookies(profile)
                        && current.bucket() != StateEntry.Bucket.COOKIE ? StateEntry.Bucket.JAR_COOKIE : StateEntry.Bucket.COOKIE});
        bucket.setSelectedItem(current.bucket());
        JTextField key = new JTextField(current.key(), 28);
        javax.swing.JTextArea value = new javax.swing.JTextArea(current.value(), 8, 48);
        value.setLineWrap(true);
        JTextField host = new JTextField(current.host(), 28), path = new JTextField(current.path(), 28);
        JComponent fields = profile.usesLinkedAuthProfile() ? form("Type", bucket, "Key", key, "Host", host, "Path", path) : form("Key", key);
        WrappedText about = new WrappedText("Host: app.test, .app.test with its subdomains, or empty for every host."
                + (current.key().isEmpty() ? "" : current.deleted() ? " The server deleted this cookie; Save sends it again."
                : current.endsAt() == 0L ? " It lasts as long as the session." : current.endsAt() > System.currentTimeMillis()
                ? " It is sent until " + SessionTake.time(current.endsAt()) + "." : " It ended " + SessionTake.time(current.endsAt()) + "; Save sends it again."));
        about.setForeground(UiPalette.muted());
        Runnable showCookieFields = () -> {
            boolean cookie = bucket.getSelectedItem() == StateEntry.Bucket.JAR_COOKIE;
            for (Component part : fields.getComponents()) {
                if (part == host.getParent() || part == path.getParent()
                        || part instanceof JLabel label && (label.getLabelFor() == host || label.getLabelFor() == path)) part.setVisible(cookie);
            }
            about.setVisible(cookie);
        };
        showCookieFields.run();
        bucket.addActionListener(event -> showCookieFields.run());
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.setBorder(BorderFactory.createEmptyBorder(8, 12, 10, 12));
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.add(fields, BorderLayout.NORTH);
        top.add(about, BorderLayout.SOUTH);
        body.add(top, BorderLayout.NORTH);
        JPanel valuePanel = new JPanel(new BorderLayout(0, 4));
        valuePanel.add(new JLabel("Value"), BorderLayout.NORTH);
        valuePanel.add(new JScrollPane(value), BorderLayout.CENTER);
        body.add(valuePanel, BorderLayout.CENTER);
        InlineMessage refused = new InlineMessage(UiPalette.Tone.BAD, "", null, null);
        refused.setVisible(false);
        body.add(refused, BorderLayout.SOUTH);
        JButton saveButton = StyledButton.primary("Save");
        Drawer.Handle[] handle = new Drawer.Handle[1];
        saveButton.addActionListener(event -> {
            StateEntry.Bucket chosen = profile.usesLinkedAuthProfile()
                    ? (StateEntry.Bucket) bucket.getSelectedItem() : StateEntry.Bucket.VALUE;
            StateEntry entry;
            try {
                entry = chosen == StateEntry.Bucket.JAR_COOKIE
                        ? (current.bucket() == chosen ? current : new StateEntry(chosen, "", ""))
                        .cookie(key.getText(), value.getText(), host.getText(), path.getText(), System.currentTimeMillis())
                        : new StateEntry(chosen, key.getText().strip(), value.getText());
            } catch (IllegalArgumentException invalid) {
                Toast.error(saveButton, invalid.getMessage());
                return;
            }
            SessionProfile shown = selectedProfile();
            if (shown == null || !shown.id().equals(profile.id())) { // the drawer waited while another profile was opened
                Toast.warn(saveButton, "Select \"" + profile.name() + "\" in the list first, then Save");
                return;
            }
            if (chosen == StateEntry.Bucket.JAR_COOKIE) {
                String problem = entry.key().isEmpty() ? "A cookie needs a name."
                        : stateSnapshot.entries().stream().anyMatch(other -> !other.sameCookie(current) && other.sameCookie(entry))
                        ? "There is a cookie '" + entry.key() + "' for " + entry.place() + " already: edit that one." : entry.cookieProblem();
                refused.setMessage(problem == null ? "" : "Not saved: " + problem);
                refused.setVisible(problem != null);
                body.revalidate();
                if (problem != null) return;
            }
            save.accept(entry);
            if (handle[0] != null) handle[0].dispose();
        });
        handle[0] = Drawer.open(stateTable, new Drawer.Spec(title + (current.key().isEmpty() ? "" : " · " + current.key()) + " · " + profile.name())
                .body(body).footerButtons(saveButton).footerText("Nothing changes until Save")
                .draft("session.state.value", () -> !key.getText().equals(current.key()) || !value.getText().equals(current.value())
                        || !host.getText().equals(current.host()) || !path.getText().equals(current.path())
                        || bucket.getSelectedItem() != current.bucket() && profile.usesLinkedAuthProfile(), "Discard this value? It was not saved.")
                .width(0.45, 420, 760));
    }

    /** Sets the state expiry (0 = never) without touching the values. */
    private void setStateExpiry(long expiresAt) {
        SessionProfile profile = selectedProfile();
        if (profile == null) return;
        saveState(profile, List.of(), expiresAt, null);
    }

    /** One value of a state edit; {@code was} null = added, {@code now} null = deleted. */
    private record StateChange(StateEntry was, StateEntry now) {
        /** Whether {@code entries} still hold {@code was}, so that this change replaces nothing newer. */
        boolean replacesNothingNewer(List<StateEntry> entries) {
            int at = indexOf(entries, was), target = indexOf(entries, now);
            return (target < 0 || target == at) && (was == null
                    || at >= 0 && entries.get(at).value().equals(was.value()) && entries.get(at).deleted() == was.deleted());
        }

        static int indexOf(List<StateEntry> entries, StateEntry wanted) {
            for (int i = 0; wanted != null && i < entries.size(); i++) if (entries.get(i).sameCookie(wanted)) return i;
            return -1;
        }
    }

    /** The last saved edit, for Undo; {@code session} = the stored session it was made in ({@link dev.nquangit.corestra.session.SessionCsrf#epoch}). */
    private record StateEdit(String profileId, List<StateChange> changes, long expiryWas, long expiryNow, long session) { }

    private void undoStateEdit() {
        SessionProfile profile = selectedProfile();
        if (profile == null || lastEdit == null || !profile.id().equals(lastEdit.profileId())) {
            Toast.show(stateTable, "Nothing to undo");
            return;
        }
        saveState(profile, lastEdit.changes().stream().map(change -> new StateChange(change.now(), change.was())).toList(), null, lastEdit);
    }

    /**
     * Makes {@code changes} on top of the state stored now: traffic may have changed other values since the table was read.
     *
     * @param expiresAt new expiry, null = leave it
     * @param undone the edit these changes take back, null for an edit; what changed since that edit stays
     */
    private void saveState(SessionProfile profile, List<StateChange> changes, Long expiresAt, StateEdit undone) {
        setStatus("Saving state...");
        new SwingWorker<SessionAuthenticationResult, Void>() {
            private final List<StateChange> made = new ArrayList<>();
            private final List<String> newer = new ArrayList<>();
            private String overwrote = "";
            private long expiryWas;
            private long expiry;
            private long session;

            /** Null = nothing left to undo. */
            @Override
            protected SessionAuthenticationResult doInBackground() {
                session = sessionManager.csrf().epoch(profile.id());
                if (undone != null && undone.session() != session) {
                    newer.add("the session");
                    return null;
                }
                StateSnapshot stored = sessionManager.stateSnapshot(profile.id()).orElse(new StateSnapshot(List.of(), 0L, 0L));
                List<StateEntry> entries = new ArrayList<>(stored.entries());
                for (StateChange change : changes) {
                    boolean current = change.replacesNothingNewer(entries);
                    if (undone != null && !current) {
                        newer.add(change.was() == null ? change.now().key() : change.was().key());
                        continue;
                    }
                    int at = StateChange.indexOf(entries, change.was());
                    made.add(new StateChange(at < 0 ? null : entries.get(at), change.now()));
                    if (!current && change.was() != null) overwrote = change.now() == null ? "deleted" : "replaced";
                    if (at < 0 && change.now() != null) entries.add(change.now());
                    else if (at >= 0 && change.now() != null) entries.set(at, change.now());
                    else if (at >= 0) entries.remove(at);
                }
                expiryWas = stored.expiresAt();
                expiry = expiresAt != null ? expiresAt : undone != null && expiryWas == undone.expiryNow() ? undone.expiryWas() : expiryWas;
                if (undone != null && made.isEmpty() && (!newer.isEmpty() || expiry == expiryWas)) return null;
                return sessionManager.replaceState(profile.id(), entries, expiry, stored.updatedAt());
            }

            @Override
            protected void done() {
                try {
                    SessionAuthenticationResult result = get();
                    String changed = newer.isEmpty() ? "the expiry" : String.join(", ", newer);
                    if (result == null) {
                        lastEdit = null;
                        setStatus("Nothing undone: " + changed + " changed after the edit.");
                    } else if (result.succeeded()) {
                        long saved = result.profile().map(p -> p.state().expiresAtEpochMillis()).orElse(expiry);
                        lastEdit = undone != null ? null : new StateEdit(profile.id(), made, expiryWas, saved, session);
                        setStatus(undone != null ? "Edit undone" + (newer.isEmpty() ? "." : ", except " + changed + ": changed after the edit.")
                                : (saved == expiry ? "State saved." : "State saved. Expiry of the new values: "
                                + (saved == 0L ? "not known." : dev.nquangit.corestra.integration.SessionTake.time(saved) + "."))
                                + (overwrote.isEmpty() ? "" : " It " + overwrote + " a value that changed meanwhile.")
                                + sessionManager.endedJwtNote(profile).map(note -> " Note: " + note + ".").orElse("")
                                + " Undo reverts it.");
                    } else {
                        setStatus("State not saved: " + result.reason());
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException exception) {
                    Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                    setStatus("State not saved: " + cause.getMessage());
                }
                if (profile.id().equals(loadedProfileId)) {
                    sessionManager.profiles().stream().filter(p -> p.id().equals(profile.id())).findFirst()
                            .ifPresent(SessionHandlerPanel.this::fillState);
                }
            }
        }.execute();
    }

    private void wireListeners() {
        profileList.addListSelectionListener(event -> {
            if (event.getValueIsAdjusting() || refreshing) return;
            SessionProfile selected = selectedProfile();
            if (selected == null || selected.id().equals(loadedProfileId)) return; // loading again would drop open edits
            if (hasUnsavedChanges()) {
                selectProfileWithoutLoading(loadedProfileId); // the form still shows this one while asking
                if (!leave()) return;
                selectProfileWithoutLoading(selected.id());
            }
            loadSelectedProfile();
            // the profile that was open stood in for its folded group: it goes back into it
            if (headings().anyMatch(heading -> heading.folded() && heading.members().stream().noneMatch(p -> p.id().equals(selected.id()))
                    && heading.members().stream().anyMatch(profileListModel::contains))) fillList(selected.id());
        });
        enabledCheck.addActionListener(event -> {
            SessionProfile stored = storedProfile(loadedProfileId);
            if (stored != null) EnabledToggle.toggle(enabledCheck, "Session profile", toggleRow(stored), null);
            showHeader();
        });
        onTyping(nameField);
        for (JSpinner spinner : List.of(ttlSpinner, schedulerIntervalSpinner)) {
            onTyping(((JSpinner.DefaultEditor) dev.nquangit.corestra.ui.component.NumberField.keepsTyped(spinner).getEditor()).getTextField());
            spinner.addChangeListener(event -> formChanged());
        }
        failureRulesTable.addChangeListener(this::formChanged);
        liveTraffic.addTypingListener(this::formChanged);
        authSourceCombo.addActionListener(event -> {
            updateAuthSourceControls();
            formChanged();
        });
        linkedAuthProfileCombo.addActionListener(event -> {
            updateRuleTabs();
            formChanged();
        });
        authFlowCombo.addActionListener(event -> formChanged());
        scopeModeCombo.addActionListener(event -> {
            updateCriteriaEditingState();
            formChanged();
        });
        schedulerEnabledCheck.addActionListener(event -> formChanged());
        schedulerStartupCheck.addActionListener(event -> formChanged());

        criteriaModel.addTableModelListener(event -> {
            if (refreshing) return;
            updateScopeRuleChoices();
            formChanged();
        });
        injectionModel.addTableModelListener(event -> formChanged());
        extractionModel.addTableModelListener(event -> formChanged());
        for (JTable table : List.of(criteriaTable, injectionTable, extractionTable)) {
            table.addPropertyChangeListener("tableCellEditor", event -> {
                if (event.getNewValue() != null) {
                    Component editor = table.getEditorComponent();
                    if (editor instanceof JComboBox<?> combo) editor = combo.getEditor().getEditorComponent();
                    if (editor instanceof javax.swing.text.JTextComponent text) onTyping(text);
                } else { // a table is left alone while a cell is edited: a cancelled edit catches up with the store
                    SwingUtilities.invokeLater(() -> syncSavedElsewhere(loadedProfileId));
                }
            });
        }
    }

    /** Every key in {@code text} counts as an edit; cell editors are reused, so each field is watched once. */
    private void onTyping(javax.swing.text.JTextComponent text) {
        if (text.getClientProperty("corestra.formTyping") != null) return;
        text.putClientProperty("corestra.formTyping", Boolean.TRUE);
        text.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent event) { formChanged(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent event) { formChanged(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent event) { }
        });
    }

    private JPanel buildBindStrip() {
        bindCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof SessionBinds.Choice choice && !choice.problem().isEmpty()) {
                    label.setText(choice.label() + "  — " + choice.problem());
                    if (!isSelected) label.setForeground(UiPalette.muted());
                }
                return label;
            }
        });
        bindCombo.setPrototypeDisplayValue(new SessionBinds.Choice("", "None — own session (Auth Profile)", ""));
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
        SessionProfile source = selectedProfile();
        SessionBinds.Choice choice = (SessionBinds.Choice) bindCombo.getSelectedItem();
        if (source == null || choice == null) return;
        String status = SessionBinds.apply(sessionManager, source, choice);
        if (status == null) return;
        setStatus(status);
        updateBindStrip(); // reverts a refused choice
    }

    private void unbindSelectedProfile() {
        SessionProfile selected = selectedProfile();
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
        SessionProfile selected = selectedProfile();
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
                for (SessionBinds.Choice choice : SessionBinds.choices(sessionManager, selected)) {
                    bindCombo.addItem(choice);
                    if (target != null && choice.id().equals(target.id())) bindCombo.setSelectedItem(choice);
                }
                bindCombo.setEnabled(selected.linkedMode());
                resetBindButton.setEnabled(target != null);
                status = !selected.linkedMode() ? "Set Source to Linked Auth Profile and save to bind this profile."
                        : target != null ? "Requests in this profile's scope use " + target.name()
                                + "'s session (login, re-login, injection). Own session kept; runtime only."
                        : selected.idleLinked() ? "No user: requests in this profile's scope pass through unchanged."
                        : "Requests use this profile's own session.";
            }
            bindStatus.setText(status);
            bindStatus.setToolTipText(Tooltips.text(status));
            boolean highlight = usedBy || target != null;
            bindStrip.setOpaque(highlight);
            bindStrip.setBackground(UiPalette.Tone.WARN.background());
            bindStrip.setBorder(highlight
                    ? BorderFactory.createCompoundBorder(
                            BorderFactory.createMatteBorder(0, 4, 0, 0, UiPalette.accent()),
                            BorderFactory.createEmptyBorder(3, 6, 3, 6))
                    : BorderFactory.createEmptyBorder(3, 10, 3, 6));
            bindStrip.revalidate();
            bindStrip.repaint();
        } finally {
            bindUpdating = false;
        }
    }

    private void moveSelectedProfile(int delta) {
        int index = listed.indexOf(selectedProfile());
        if (index >= 0) moveProfile(index, index + delta);
    }

    /** Moves the profile at {@code from} to position {@code to} in {@link #listed}; General stays first. */
    private boolean moveProfile(int from, int to) {
        if (filtered()) {
            setStatus("Cannot reorder a filtered list: clear the filter first.");
            return false;
        }
        if (from <= 0 || from >= listed.size()) return false;
        int target = Math.max(1, Math.min(to, listed.size() - 1));
        if (target == from) return false;
        String id = listed.get(from).id();
        sessionManager.moveProfileNextTo(id, listed.get(target).id(), target > from);
        refreshProfiles(id);
        setStatus("Moved. The first enabled profile whose scope matches wins.");
        return true;
    }

    /** Drag a profile to a new position; the payload is its list index. General cannot move. */
    private final class ProfileReorderHandler extends TransferHandler {
        private String draggedId; // only drags started in this list move a profile; MOVE-only also disables Ctrl+C
        @Override public int getSourceActions(JComponent c) {
            return selectedProfile() != null && !selectedProfile().isGeneral() && !filtered() ? MOVE : NONE; // the hint below says why
        }
        @Override protected java.awt.datatransfer.Transferable createTransferable(JComponent c) {
            SessionProfile selected = selectedProfile();
            if (selected == null || selected.isGeneral()) return null;
            draggedId = selected.id();
            return new java.awt.datatransfer.StringSelection(selected.name());
        }
        @Override protected void exportDone(JComponent source, java.awt.datatransfer.Transferable data, int action) {
            draggedId = null;
            // The drop took the mouse release: end the press here, on the profile the form shows.
            if (hasUnsavedChanges()) selectProfileWithoutLoading(loadedProfileId);
            profileList.setValueIsAdjusting(false);
        }
        @Override public boolean canImport(TransferSupport support) {
            return support.isDrop() && support.getComponent() == profileList && draggedId != null;
        }
        @Override public boolean importData(TransferSupport support) {
            if (!canImport(support)) return false;
            int from = -1; // looked up by id: the list may have been refreshed during the drag
            for (int i = 0; i < listed.size(); i++) if (listed.get(i).id().equals(draggedId)) from = i;
            if (from < 0) return false;
            int drop = SessionGroups.position(java.util.Collections.list(profileListModel.elements()), ((JList.DropLocation) support.getDropLocation()).getIndex());
            return moveProfile(from, drop > from ? drop - 1 : drop);
        }
    }

    /**
     * One two-line session row: the actor avatar (dimmed when off, INFO ring when on only through a bind), name and
     * a chip right after it ("→ Alice" amber = uses Alice's session, or "no user"), then source and the session-state
     * pill (a status dot on the avatar when the row is too narrow for it). Laid out from the visible width: in Burp
     * the cell can be wider than the viewport, so anything right-aligned to the cell never showed.
     */
    /** Avatar of a Session profile (shared by this list and the Sessions view): the linked user, else a glyph. */
    static ActorAvatar avatarOf(SessionManager sessions, SessionProfile profile, int diameter) {
        if (profile.isGeneral()) return ActorAvatar.general(diameter);
        if (profile.idleLinked()) return ActorAvatar.empty(diameter);
        if (!profile.linkedMode()) return ActorAvatar.standalone(diameter);
        AuthProfile actor = sessions.linkedAuthProfiles().stream()
                .filter(candidate -> candidate.id().equals(profile.linkedAuthProfileId())).findFirst().orElse(null);
        if (actor != null && actor.anonymous()) return ActorAvatar.anonymous(diameter);
        return ActorAvatar.person(actor == null ? profile.name() : actor.name(),
                actor == null || actor.role().isBlank() ? profile.name() : actor.role(), diameter);
    }

    /** List switch row: off asks first; the saved profile comes back through the profile event (syncSavedElsewhere). */
    private EnabledToggle.Row toggleRow(SessionProfile shown) {
        SessionProfile current = Optional.ofNullable(storedProfile(shown.id())).orElse(shown);
        return EnabledToggle.row(current.name(), current.enabled(),
                () -> List.of("Live requests in its scope go out without this session",
                        "Scheduled re-authentication for it stops"),
                value -> { // read again: the question may have waited
                    SessionProfile now = storedProfile(shown.id());
                    if (now == null) throw new IllegalStateException("it was deleted meanwhile");
                    sessionManager.saveProfile(now.withEnabled(value));
                });
    }

    final class ProfileCellRenderer extends JComponent implements ListCellRenderer<Object>,
            dev.nquangit.corestra.ui.component.PaintedHints.Source {
        enum State { ON, ON_VIA_BIND, OFF }

        private final SessionGroups.Strip headingStrip = new SessionGroups.Strip(sessionManager);

        private final dev.nquangit.corestra.ui.component.PaintedHints hints = new dev.nquangit.corestra.ui.component.PaintedHints();

        private String nameText = "";
        private String chipText = "";
        private String detailText = "";
        private String statusText = "";
        private UiPalette.Tone statusTone = UiPalette.Tone.MUTED;
        private State state = State.ON;
        private boolean switchOn = true;
        private boolean listEnabled = true;
        private Color nameColor = UiPalette.text();
        private Color chipForeground = UiPalette.muted();
        private Color chipBackground = UiPalette.Tone.MUTED.background();
        private Color background = UiPalette.panel();
        private java.awt.Font chipFont;
        private java.awt.Font detailFont;
        private ActorAvatar avatar = ActorAvatar.empty(1);
        private int visibleWidth = Integer.MAX_VALUE;
        private String unsaved = "";
        private boolean moreButton;

        @Override
        public java.awt.Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
            if (value instanceof SessionGroups.Heading heading) return headingStrip.show(heading, list.getFont(), list.getVisibleRect().width);
            SessionProfile profile = (SessionProfile) value;
            nameText = profile == null ? "" : profile.name();
            String target = profile == null ? "" : sessionManager.boundTarget(profile.id()).map(SessionProfile::name).orElse("");
            switchOn = profile == null || profile.enabled();
            listEnabled = list.isEnabled();
            state = profile == null || profile.enabled() ? State.ON
                    : sessionManager.effectivelyEnabled(profile) ? State.ON_VIA_BIND : State.OFF;
            if (!target.isEmpty()) {
                chipText = "→ " + target;
                chipForeground = UiPalette.Tone.WARN.foreground();
                chipBackground = UiPalette.Tone.WARN.background();
            } else if (profile != null && profile.idleLinked()) {
                chipText = "no user";
                chipForeground = UiPalette.Tone.MUTED.foreground();
                chipBackground = UiPalette.Tone.MUTED.background();
            } else {
                chipText = "";
            }
            background = isSelected ? list.getSelectionBackground() : list.getBackground();
            nameColor = isSelected ? list.getSelectionForeground()
                    : state == State.OFF ? UiPalette.muted() : list.getForeground();
            setFont(list.getFont());
            chipFont = list.getFont().deriveFont(java.awt.Font.BOLD, Math.max(9f, list.getFont().getSize2D() - 1f));
            detailFont = list.getFont().deriveFont(Math.max(9f, list.getFont().getSize2D() - 1f));
            if (profile != null) configureProfile(profile);
            unsaved = profile != null && profile.id().equals(loadedProfileId) ? unsavedParts : "";
            moreButton = RowMore.covers(list, index);
            int visible = list.getVisibleRect().width;
            visibleWidth = visible > 0 ? visible : Integer.MAX_VALUE;
            return this;
        }

        /** Hints only where something is not spelled out: the avatar's on/off/status, the chip, clipped text. */
        @Override
        public String hintAt(java.awt.Point point) {
            return hints.at(this, point, this::paintComponent);
        }

        private void configureProfile(SessionProfile profile) {
            int fh = getFontMetrics(getFont()).getHeight();
            avatar = avatarOf(sessionManager, profile, Math.round(fh * 1.9f));
            if (profile.isGeneral()) {
                detailText = "Default · matched last";
            } else if (profile.idleLinked()) {
                detailText = "Linked · no user";
            } else if (profile.linkedMode()) {
                String provider = sessionManager.linkedAuthProviderName(profile.linkedAuthProfileId());
                detailText = provider.isBlank() ? "Linked" : "Linked · " + provider;
            } else {
                detailText = "Standalone";
            }
            if (state == State.OFF && !profile.idleLinked()) avatar = avatar.dimmed(); // a dimmed dashed slot vanishes
            SessionQuickPanel.Status status = SessionQuickPanel.status(sessionManager, profile, System.currentTimeMillis());
            statusText = profile.idleLinked() ? "" : status.text(); // the "no user" chip already says it
            statusTone = status.tone();
        }

        /** Row as text, e.g. "General  → Alice" or "[off] Bob"; the dot is "[off] " when off. */
        String text() {
            String name = (state == State.OFF ? "[off] " : "") + nameText;
            return chipText.isEmpty() ? name : name + "  " + chipText;
        }

        State state() {
            return state;
        }

        /** The painted switch at the right edge of the visible part of a cell; paint and hit test both use it. */
        static java.awt.Rectangle switchBounds(int cellWidth, int visibleWidth, int cellHeight, int fontHeight) {
            int width = visibleWidth > 0 ? Math.min(cellWidth, visibleWidth) : cellWidth;
            return dev.nquangit.corestra.ui.component.ActorAvatar.switchBounds(width, cellHeight, fontHeight);
        }

        @Override
        public Dimension getPreferredSize() {
            java.awt.FontMetrics name = getFontMetrics(getFont());
            int diameter = Math.round(name.getHeight() * 1.9f);
            int width = name.getHeight() * 3 + diameter + name.stringWidth(nameText);
            if (!chipText.isEmpty()) width += name.getHeight() + getFontMetrics(chipFont).stringWidth(chipText);
            return new Dimension(width, Math.round(name.getHeight() * 2.5f));
        }

        @Override
        protected void paintComponent(java.awt.Graphics graphics) {
            java.awt.Graphics2D g = (java.awt.Graphics2D) graphics.create();
            try {
                UiTheme.smoothText(g);
                g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(background);
                g.fillRect(0, 0, getWidth(), getHeight());
                java.awt.FontMetrics baseMetrics = g.getFontMetrics(getFont());
                int fh = baseMetrics.getHeight();
                int pad = Math.max(4, fh / 3);
                int gap = Math.max(5, fh / 3);
                java.awt.Rectangle toggle = switchBounds(getWidth(), visibleWidth == Integer.MAX_VALUE ? 0 : visibleWidth,
                        getHeight(), fh);
                dev.nquangit.corestra.ui.component.ActorAvatar.paintSwitch(g, switchOn, listEnabled, toggle);
                int limit = toggle.x - gap - (moreButton ? RowMore.ROOM : 0);
                int avatarX = pad;
                int avatarY = (getHeight() - avatar.getIconHeight()) / 2;
                avatar.paintIcon(this, g, avatarX, avatarY);
                if (state == State.ON_VIA_BIND) {
                    g.setColor(UiPalette.Tone.INFO.foreground());
                    g.setStroke(new java.awt.BasicStroke(Math.max(1f, fh / 10f)));
                    g.drawOval(avatarX - 2, avatarY - 2, avatar.getIconWidth() + 3, avatar.getIconHeight() + 3);
                }
                java.util.List<String> avatarHint = new java.util.ArrayList<>();
                if (state == State.OFF) avatarHint.add("Off");
                if (state == State.ON_VIA_BIND) avatarHint.add("Off, but on while another profile uses its session");
                int x = avatarX + avatar.getIconWidth() + gap;
                java.awt.FontMetrics nameMetrics = g.getFontMetrics(getFont());
                java.awt.FontMetrics chipMetrics = g.getFontMetrics(chipFont);
                int textX = x;
                // Line 1 = name + bind chip over the full width (the chip matters most, even in a narrow sidebar);
                // line 2 = the state pill, "Not saved", then the source; too narrow for the pill = a dot on the avatar.
                int room = Math.max(0, limit - x);
                int chipPad = Math.max(4, fh / 3);
                int chipWidth = chipText.isEmpty() ? 0 : chipMetrics.stringWidth(chipText) + chipPad * 2 + gap;
                int nameWidth = nameMetrics.stringWidth(nameText);
                if (nameWidth + chipWidth > room && chipWidth > 0) {
                    chipWidth = Math.min(chipWidth, Math.max(room / 2, room - nameWidth));
                }
                String name = clip(nameText, nameMetrics, room - chipWidth);
                g.setFont(getFont());
                g.setColor(nameColor);
                int firstBaseline = Math.max(nameMetrics.getAscent() + 2, getHeight() / 2 - 1);
                g.drawString(name, x, firstBaseline);
                hints.clipped(nameText, name, x, firstBaseline, nameMetrics);
                x += nameMetrics.stringWidth(name);

                if (chipWidth > gap + chipPad * 2) {
                    String chip = clip(chipText, chipMetrics, chipWidth - gap - chipPad * 2);
                    int chipX = x + gap;
                    int chipW = chipMetrics.stringWidth(chip) + chipPad * 2;
                    int chipH = chipMetrics.getHeight();
                    int chipY = firstBaseline - chipMetrics.getAscent() - 1;
                    g.setColor(chipBackground);
                    g.fillRoundRect(chipX, chipY, chipW, chipH, chipH, chipH);
                    g.setFont(chipFont);
                    g.setColor(chipForeground);
                    g.drawString(chip, chipX + chipPad, firstBaseline);
                    hints.add(chipX, chipY, chipW, chipH, chipText.startsWith("→ ")
                            ? "Requests in its scope use " + chipText.substring(2) + "'s session"
                            : "No Auth Profile: does nothing until bound");
                }

                g.setFont(detailFont);
                java.awt.FontMetrics detailMetrics = g.getFontMetrics();
                int secondBaseline = Math.min(getHeight() - Math.max(2, fh / 5),
                        firstBaseline + detailMetrics.getHeight());
                int detailX = textX;
                g.setFont(chipFont);
                java.awt.FontMetrics statusMetrics = g.getFontMetrics();
                int pillWidth = Math.min(Math.round(fh * 8f), StatusPill.width(statusText, statusMetrics));
                if (!statusText.isEmpty() && limit - textX >= pillWidth) {
                    int pillH = statusMetrics.getHeight() + 2;
                    StatusPill.paint(g, statusText, statusTone, textX, secondBaseline - statusMetrics.getAscent() - 2,
                            pillWidth, pillH, 1f);
                    detailX += pillWidth + gap;
                } else if (!statusText.isEmpty()) { // too narrow for the pill: a status dot on the avatar keeps the tone
                    int dot = Math.max(6, Math.round(fh * 0.55f));
                    int dotX = avatarX + avatar.getIconWidth() - dot + 1;
                    int dotY = avatarY + avatar.getIconHeight() - dot + 1;
                    g.setColor(background);
                    g.fillOval(dotX - 2, dotY - 2, dot + 4, dot + 4);
                    g.setColor(statusTone.foreground());
                    g.fillOval(dotX, dotY, dot, dot);
                    avatarHint.add("Session: " + statusText); // the pill did not fit
                }
                hints.add(avatarX, avatarY, avatar.getIconWidth(), avatar.getIconHeight(), String.join("\n", avatarHint));
                g.setFont(detailFont);
                if (!unsaved.isEmpty()) {
                    String mark = clip("Not saved", detailMetrics, Math.max(0, limit - detailX));
                    g.setColor(UiPalette.Tone.WARN.foreground());
                    g.drawString(mark, detailX, secondBaseline);
                    hints.add(detailX, secondBaseline - detailMetrics.getAscent(), detailMetrics.stringWidth(mark),
                            detailMetrics.getHeight(), "Not saved: " + unsaved + STILL_SAVED);
                    detailX += detailMetrics.stringWidth(mark) + gap;
                }
                g.setColor(UiPalette.muted());
                String detail = clip(detailText, detailMetrics, Math.max(0, limit - detailX));
                g.drawString(detail, detailX, secondBaseline);
                hints.clipped(detailText, detail, detailX, secondBaseline, detailMetrics);
            } finally {
                g.dispose();
            }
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

    /** Counter-clockwise arrow drawn with Java2D, so it does not depend on Burp's font having a glyph. */
    private static final class ResetIcon implements Icon {
        @Override public void paintIcon(java.awt.Component c, java.awt.Graphics g, int x, int y) {
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(c.isEnabled() ? c.getForeground() : UiPalette.muted());
            g2.setStroke(new java.awt.BasicStroke(1.6f));
            g2.drawArc(x + 3, y + 3, 10, 10, 90, 270);
            g2.fillPolygon(new int[]{x + 8, x + 12, x + 8}, new int[]{y + 0, y + 3, y + 6}, 3);
            g2.dispose();
        }
        @Override public int getIconWidth() { return 16; }
        @Override public int getIconHeight() { return 16; }
    }

    private void handleProfileChange(SessionProfileChangeEvent event) {
        if (event != null && (event.type() == SessionProfileChangeType.BINDING_CHANGED
                || event.type() == SessionProfileChangeType.HEALTH_CHANGED)) {
            SwingUtilities.invokeLater(() -> {
                refreshPills();
                updateBindStrip();
            });
            return;
        }
        if (event != null && (event.type() == SessionProfileChangeType.PROFILE_SAVED
                || event.type() == SessionProfileChangeType.PROFILE_DELETED)) {
            String id = event.profileId();
            SwingUtilities.invokeLater(() -> syncSavedElsewhere(id));
            return;
        }
        if (event == null
                || (event.type() != SessionProfileChangeType.STATE_UPDATED
                && event.type() != SessionProfileChangeType.STATE_CLEARED)) {
            return;
        }
        scheduleSelectedStateRefresh(event.profileId());
    }

    private void syncSavedElsewhere(String profileId) {
        if (profileId == null) return;
        SessionProfile latest = storedProfile(profileId);
        if (latest == null) { // deleted: rebuild the list once, for the first event that finds its row
            if (listed.stream().anyMatch(p -> p.id().equals(profileId))) {
                refreshProfiles();
            }
            return;
        }
        List<String> stored = sessionManager.listedProfiles().stream().map(SessionProfile::id).toList();
        List<String> order = listed.stream().map(SessionProfile::id).filter(stored::contains).toList();
        if (!order.equals(stored.stream().filter(order::contains).toList())) { // moved elsewhere: the order is the priority
            refreshProfiles();
            return;
        }
        updateProfileListElement(latest);
        if (profileId.equals(loadedProfileId)) showStored(latest, false);
    }

    private SessionProfile storedProfile(String profileId) {
        return sessionManager.profiles().stream().filter(p -> p.id().equals(profileId)).findFirst().orElse(null);
    }

    /**
     * Shows what the store holds now in every field the user has not edited.
     *
     * @param optionLists also rebuild the flow and Auth Profile choices and the state
     */
    private void showStored(SessionProfile latest, boolean optionLists) {
        boolean wasRefreshing = refreshing;
        boolean changed = optionLists;
        refreshing = true;
        try {
            for (FormField field : formFields) {
                boolean stale = !Objects.equals(field.stored.apply(latest), field.shownStored)
                        || optionLists && (field == linkForm || field == flowForm);
                if (field.typing.getAsBoolean() || field.edited()) {
                    field.outdated = !Objects.equals(field.stored.apply(latest), field.shownStored);
                    continue;
                }
                if (!stale) continue;
                field.load(latest);
                changed = true;
            }
            if (changed) {
                fillState(latest);
                updateFormControls();
            }
        } finally {
            refreshing = wasRefreshing;
        }
        showHeader();
        updateStatePill();
        updateSaveState();
    }

    /** Name and switch of the stored profile: neither shows what is only in the form. */
    private void showHeader() {
        SessionProfile stored = storedProfile(loadedProfileId);
        if (stored == null) return;
        pageName.setText(stored.name());
        pageName.setToolTipText(Tooltips.text(stored.name()));
        enabledCheck.setSelected(stored.enabled());
    }

    private void updateFormControls() {
        updateAuthSourceControls();
        updateBindStrip();
        updateCriteriaEditingState();
        updateNextRun();
    }

    private void scheduleSelectedStateRefresh(String profileId) {
        if (profileId == null || !profileId.equals(loadedProfileId)) return;
        stateOutdated = true;
        if (isShowing()) stateRefresh.start(); // never restart(): steady traffic would starve it
    }

    private void refreshSelectedState() {
        if (refreshing || !stateOutdated || !isShowing()) return;
        stateOutdated = false;
        SessionProfile latest = storedProfile(loadedProfileId);
        if (latest == null) return;
        updateProfileListElement(latest);
        fillState(latest);
    }

    /** Reads the list again and shows {@code selectedId}, unless the open profile has unsaved edits: then it stays. */
    private void refreshProfiles(String selectedId) {
        if (!loadedProfileId.isBlank() && storedProfile(loadedProfileId) == null) forgetDeleted();
        fillList(hasUnsavedChanges() ? loadedProfileId : selectedId);
        SessionProfile selected = selectedProfile();
        if (selected != null && selected.id().equals(loadedProfileId)) showStored(selected, true);
        else loadSelectedProfile();
    }

    /** The open profile was deleted elsewhere: its unsaved edits have nowhere to go, so say which they were. */
    private void forgetDeleted() {
        if (hasUnsavedChanges()) {
            updateSaveState();
            StringBuilder values = new StringBuilder();
            edited().forEach(field -> values.append(field.part).append(": ").append(field.editor.get()).append('\n'));
            CorestraLog.warn(CorestraLog.Area.SESSION, pageName.getText(),
                    "Deleted elsewhere while it had unsaved changes in " + unsavedNote, values.toString().stripTrailing());
            Toast.warn(this, unsavedNote + " was deleted elsewhere; the unsaved values are in the Log");
        }
        loadedProfileId = "";
    }

    private void fillList(String selectedId) {
        String needle = filterField.filter();
        List<SessionProfile> profiles = new ArrayList<>(sessionManager.listedProfiles());
        // Archived elsewhere while it was edited: it stays listed until the edits are saved or dropped.
        if (hasUnsavedChanges() && profiles.stream().noneMatch(p -> p.id().equals(loadedProfileId))) {
            Optional.ofNullable(storedProfile(loadedProfileId)).ifPresent(profiles::add);
        }
        List<SessionProfile> matching = profiles.stream().filter(profile -> matches(profile, needle)).toList();
        List<SessionProfile> shown = profiles.stream()
                .filter(profile -> matching.contains(profile) || profile.id().equals(selectedId)).toList();
        quietly(() -> {
            profileListModel.clear();
            listed = shown;
            List<Object> rows = groups.rows(shown, sessionManager::groupOf, selectedId, !needle.isEmpty());
            profileListModel.addAll(rows);
            int selected = 0;
            for (int i = 0; i < rows.size(); i++) if (rows.get(i) instanceof SessionProfile p && p.id().equals(selectedId)) selected = i;
            if (!rows.isEmpty()) profileList.setSelectedIndex(selected);
        });
        int archived = sessionManager.hiddenByArchive();
        archivedNote.setText(archived + (archived == 1 ? " session is" : " sessions are")
                + " hidden with archived Auth Profiles; restore them in Auth Profiles or Auth Providers.");
        archivedNote.setVisible(archived > 0);
        filterField.setVisible(profiles.size() >= FilterField.FROM || filtered());
        filterField.setCount(matching.size(), profiles.size());
        orderHint.setText("Order = priority: the first enabled profile whose scope matches wins. " + (filtered()
                ? "Clear the filter to reorder." : "Drag or Alt+↑/↓ to reorder; General stays on top as the fallback."));
    }

    private void filterChanged() {
        fillList(loadedProfileId);
        updateStatePill();
    }

    private boolean filtered() {
        return !filterField.filter().isEmpty();
    }

    /** Name, group, provider or a host pattern of the scope (its regex backslashes left out) holds {@code needle}. */
    private boolean matches(SessionProfile profile, String needle) {
        if (needle.isEmpty()) return true;
        java.util.stream.Stream<SessionScopeCriterion> criteria = java.util.stream.Stream.concat(profile.scope().criteria().stream(),
                profile.scope().rules().stream().flatMap(rule -> rule.criteria().stream()));
        return java.util.stream.Stream.concat(
                java.util.stream.Stream.of(sessionManager.groupOf(profile) + " " + profile.name(), profile.linkedMode()
                        ? sessionManager.linkedAuthProviderName(profile.linkedAuthProfileId()) : ""),
                criteria.filter(criterion -> criterion.type() == SessionCriterionType.HOST)
                        .map(criterion -> criterion.pattern().replace("\\", "")))
                .anyMatch(text -> text.toLowerCase(java.util.Locale.ROOT).contains(needle));
    }

    /** Opens an Auth Profile by id (bootstrap: Authentication > Auth Profiles); enables "Open Auth Profile". */
    public void setAuthProfileOpener(java.util.function.Consumer<String> opener) {
        authProfileOpener = opener;
    }

    private java.util.Optional<String> linkedAuthProfileOfSelection() {
        SessionProfile selected = selectedProfile();
        String id = selected == null ? null : selected.linkedAuthProfileId();
        return id == null || id.isBlank() ? java.util.Optional.empty() : java.util.Optional.of(id);
    }

    private void openLinkedAuthProfile() {
        java.util.function.Consumer<String> opener = authProfileOpener;
        if (opener != null) linkedAuthProfileOfSelection().ifPresent(opener);
    }

    /** Selects the profile as a click would (unsaved edits ask first), clearing a filter that hides it; unknown ids are ignored. */
    public void selectProfile(String profileId) {
        if (filtered() && listed.stream().noneMatch(p -> p.id().equals(profileId))) {
            filterField.setText("");
        }
        SessionProfile wanted = listed.stream().filter(p -> p.id().equals(profileId)).findFirst().orElse(null);
        if (wanted != null && !profileListModel.contains(wanted)) { // opening a profile opens its group
            groups.fold(sessionManager.groupOf(wanted), false);
            fillList(loadedProfileId);
        }
        for (int i = 0; i < profileListModel.size(); i++) {
            if (profileListModel.get(i) instanceof SessionProfile p && p.id().equals(profileId)) {
                profileList.setSelectedIndex(i);
                profileList.ensureIndexIsVisible(i);
                return;
            }
        }
    }

    /** Opens the Scheduler tab of a profile; stays where it is when unsaved edits of another one are kept. */
    public void showSchedule(String profileId) {
        selectProfile(profileId);
        if (profileId.equals(loadedProfileId)) editorTabs.setSelectedIndex(SCHEDULER_TAB);
    }

    private void selectProfileWithoutLoading(String profileId) {
        refreshing = true;
        try {
            for (int i = 0; i < profileListModel.size(); i++) {
                if (profileListModel.get(i) instanceof SessionProfile p && p.id().equals(profileId)) {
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
            SessionProfile selected = selectedProfile();
            boolean savedProfileIsSelected = selected != null && selected.id().equals(saved.id());
            listed = listed.stream().map(p -> p.id().equals(saved.id()) ? saved : p).toList();
            for (int i = 0; i < profileListModel.size(); i++) {
                if (profileListModel.get(i) instanceof SessionGroups.Heading heading && heading.members().stream().anyMatch(p -> p.id().equals(saved.id()))) {
                    profileListModel.set(i, new SessionGroups.Heading(heading.group(), heading.members().stream().map(p -> p.id().equals(saved.id()) ? saved : p).toList(),
                            heading.folded(), heading.split()));
                }
                if (profileListModel.get(i) instanceof SessionProfile p && p.id().equals(saved.id())) {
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
            criteriaTable.getCellEditor().stopCellEditing(); // what was typed stays in the form
        }
        scopeEditor.setCustomEnabled(customScope);
        updateScopeRuleChoices();
        criteriaTable.getTableHeader().setToolTipText(Tooltips.text(customScope ? null : "Criteria are ignored while using Burp Target scope."));
    }

    /**
     * Reports the outcome of a user action. Routine notes ("Saved", progress) stay silent; warnings,
     * errors and action results appear as a toast, so long sentences are never cut off in a status line.
     */
    private void setStatus(String message) {
        statusText = message == null || message.isBlank() ? " " : message;
        String text = statusText;
        if (text.isBlank() || text.equals("Saved") || text.endsWith("...")) return;
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("not saved") || lower.contains("failed") || lower.startsWith("cannot")
                || lower.startsWith("state not saved")) {
            Toast.error(this, text);
        } else if (lower.contains("warning") || lower.contains("not run") || lower.contains("interrupted")) {
            Toast.warn(this, text);
        } else if (lower.contains("succeeded") || lower.contains(" done") || lower.startsWith("state saved")
                || lower.startsWith("edit undone")) {
            Toast.success(this, text);
        } else {
            Toast.info(this, text);
        }
    }

    /** Last reported message (tests). */
    String statusText() {
        return statusText;
    }

    /** The state pill: running, or the loaded profile's session validity. */
    private void updateStatePill() {
        SessionProfile shown = selectedProfile();
        if (shown != null && running.containsKey(shown.id())) {
            statePill.setText(running.get(shown.id()));
            statePill.setTone(UiPalette.Tone.INFO);
            return;
        }
        SessionQuickPanel.Status status = shown == null ? new SessionQuickPanel.Status("no session", UiPalette.Tone.MUTED)
                : SessionQuickPanel.status(sessionManager, shown, System.currentTimeMillis()); // the same words as the Sessions view
        statePill.setText(status.text());
        statePill.setTone(status.tone());
    }

    private void refreshPills() {
        profileList.repaint();
        updateStatePill();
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
        authFlowCombo.addItem(new FlowOption(id, "Missing flow (deleted)")); // still stored: "(none)" clears it
        authFlowCombo.setSelectedIndex(authFlowCombo.getItemCount() - 1);
    }

    private void refreshLinkedAuthProfileOptions(String selectedProfileId) {
        linkedAuthProfileCombo.removeAllItems();
        linkedAuthProfileCombo.addItem(new AuthProfileOption("", "None — no user (does nothing until bound)"));
        // One Session profile per Auth Profile: hide Auth Profiles another Session profile already uses.
        SessionProfile editing = selectedProfile(); // set before loadedProfileId while loading
        String owner = editing == null ? loadedProfileId : editing.id();
        java.util.Set<String> taken = sessionManager.profiles().stream()
                .filter(p -> !p.id().equals(owner)).map(SessionProfile::linkedAuthProfileId)
                .collect(java.util.stream.Collectors.toSet());
        List<AuthProfile> inUse = sessionManager.authProfilesInUse();
        List<AuthProfile> profiles = sessionManager.linkedAuthProfiles().stream()
                .filter(p -> inUse.contains(p) && !taken.contains(p.id()) || p.id().equals(selectedProfileId)).toList();
        List<String> labels = UniqueLabels.of(profiles.stream().map(profile -> profile.role() == null
                || profile.role().isBlank() ? profile.label() : profile.label() + " — " + profile.role()).toList());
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
        ttlSpinner.setEnabled(!linked);
        linkedOffNote.setVisible(!linked);
        flowOffNote.setVisible(linked);
        standaloneReloginSection.setVisible(!linked);
        linkedReloginSection.setVisible(linked);
        authSourceCombo.setToolTipText(Tooltips.text(linked
                ? "Uses the selected actor's credentials, auth state, provider flows and injection rules."
                        + " Per-user injection belongs in the Auth Profile."
                : "Uses this profile's own flow, state, TTL and injection rules."));
        injectionTable.getTableHeader().setToolTipText(Tooltips.text(linked
                ? "Injection comes from the linked Auth Provider / Auth Profile."
                : "Use {{session.key}} from standalone Session state or an enabled extractor."));
        updateRuleTabs();
    }

    private void loadSelectedProfile() {
        if (refreshing) {
            return;
        }
        SessionProfile selected = selectedProfile();
        if (selected == null) {
            return;
        }
        SessionProfile stored = storedProfile(selected.id()); // the row may lag behind a save from elsewhere
        SessionProfile profile = stored == null ? selected : stored;
        for (JTable table : List.of(criteriaTable, injectionTable, extractionTable)) {
            if (table.isEditing()) table.getCellEditor().cancelCellEditing();
        }
        quietly(() -> {
            nameField.setEnabled(!profile.isGeneral());
            formFields.forEach(field -> field.load(profile));
            loadedProfileId = profile.id(); // first: an event from now on is about the state read next
            fillState(profile);
            updateFormControls();
            statusText = " ";
        });
        checkErrors = false;
        refused = "";
        showHeader();
        updateSaveState();
    }

    private void fillCriteria(SessionProfile profile) {
        scopeUndo.clear();
        criteriaModel.load(profile.scope());
        updateScopeRuleChoices();
        scopeEditor.selectFirstRule();
    }

    private void fillInjectionRules(SessionProfile profile) {
        injectionUndo.clear();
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
        extractionUndo.clear();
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
        boolean cookiesBefore = hasJarCookies(), other = !profile.id().equals(loadedProfileId);
        if (other) stateModel.setRowCount(0); // a selection is of one profile's values
        stateSnapshot = sessionManager.stateSnapshot(profile.id()).orElse(new StateSnapshot(List.of(), 0L, 0L));
        String updated = formatStateUpdatedAt(stateSnapshot.updatedAt());
        List<Object[]> rows = new ArrayList<>();
        for (StateEntry entry : stateSnapshot.entries()) {
            boolean cookie = entry.bucket() == StateEntry.Bucket.JAR_COOKIE;
            rows.add(new Object[]{
                    cookie || entry.bucket() == StateEntry.Bucket.VALUE ? entry.key()
                            : entry.placeholder().substring(2, entry.placeholder().length() - 2),
                    entry.deleted() ? "deleted by the server" : entry.value(), updated,
                    entry.bucket().label() + (cookie ? " · " + entry.place() + (entry.deleted() ? "" : " · " + cookieEnd(entry)) : ""),
                    entry.bucket() + "\n" + entry.key() + (cookie ? "\n" + entry.place() : "")});
        }
        AccessTables.sync(stateModel, STATE_ID, rows);
        stateModel.setRowCount(rows.size()); // lines of a jar that are no cookie may share an id
        if (hasJarCookies() && (other || !cookiesBefore)) AccessTables.fit(stateTable, 0, 2, 3);
        else if (cookiesBefore && !hasJarCookies()) AccessTables.widths(stateTable, 75, 75, 75, 75);
        long expiresAt = stateSnapshot.expiresAt();
        stateInfo.setText(stateSnapshot.updatedAt() <= 0L && stateSnapshot.entries().isEmpty() ? " "
                : expiresAt == 0L ? "No expiry known"
                : expiresAt <= System.currentTimeMillis() ? "Expired " + formatStateUpdatedAt(expiresAt)
                : "Expires " + formatStateUpdatedAt(expiresAt));
        stateSharedNote.setText(profile.usesLinkedAuthProfile()
                ? "This is the linked Auth Profile's state: edits also apply to its Access Testing runs. The next login,"
                + (sessionManager.showsCookies(profile) ? " refresh or live extract, or an answer that sets the cookie, overwrites edited values."
                : " refresh or live extract overwrites edited values.")
                : "The next login or extraction overwrites edited values.");
        undoButton.setEnabled(lastEdit != null && profile.id().equals(lastEdit.profileId()));
        updateStatePill();
    }

    static String formatStateUpdatedAt(long epochMillis) {
        if (epochMillis <= 0L) {
            return "";
        }
        return STATE_UPDATED_FORMATTER.format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()));
    }

    /** New profiles start as an idle linked slot: Source = Linked Auth Profile, Auth Profile = None. */
    private void addProfile() {
        if (hasUnsavedChanges() && !leave()) return;
        SessionProfile profile = new SessionProfile(
                UUID.randomUUID().toString(),
                "New Profile",
                true,
                false,
                SessionScope.burpTargetScope(),
                dev.nquangit.corestra.session.SessionAuthSource.LINKED,
                "",
                SessionAuthConfig.defaults(),
                SessionSchedulerConfig.disabled(),
                SessionState.empty(),
                List.of(),
                List.of());
        sessionManager.saveProfile(profile);
        refreshProfiles(profile.id());
    }

    /** Copies the stored profile; edits in the form stay where they are. */
    private void duplicateSelectedProfile() {
        SessionProfile profile = selectedProfile();
        if (profile == null) return;
        try {
            SessionProfile copy = sessionManager.duplicateProfile(profile.id());
            refreshProfiles(copy.id());
            if (hasUnsavedChanges()) {
                setStatus("Duplicated the saved version as \"" + copy.name() + "\"; your unsaved changes stay in \"" + profile.name() + "\".");
            }
        } catch (IllegalArgumentException e) {
            MessageDialogs.showMessageDialog(this, e.getMessage(), "Duplicate session profile", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void focusNameField() {
        if (!nameField.isEnabled()) return;
        editorTabs.setSelectedIndex(GENERAL_TAB);
        nameField.requestFocusInWindow();
        nameField.selectAll();
    }

    private void deleteSelectedProfile() {
        SessionProfile profile = selectedProfile();
        if (profile == null) {
            return;
        }
        if (profile.isGeneral()) {
            MessageDialogs.showMessageDialog(this, "The General profile cannot be deleted.",
                    "Session Handler", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (ask.applyAsInt("Delete profile \"" + profile.name() + "\"?" + unsavedWarning(),
                new String[]{"Delete profile", "Keep"}) != 0) return;
        try {
            sessionManager.deleteProfile(profile.id());
        } catch (IllegalArgumentException refusal) {
            MessageDialogs.showMessageDialog(this, refusal.getMessage(), "Session Handler", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (profile.id().equals(loadedProfileId)) loadedProfileId = ""; // its edits went with it, as the question said
        refreshProfiles(SessionProfile.GENERAL_ID);
    }

    /** What Clear all deletes: the listed profiles, so never one the filter hides, nor General; a folded group's are listed. */
    private List<SessionProfile> listedForDelete() {
        return listed.stream().filter(profile -> !profile.isGeneral()).toList();
    }

    /** Clear all: deletes the listed profiles like Delete profile does; General and Anonymous profiles are kept. */
    void deleteAllProfiles() {
        List<SessionProfile> listed = listedForDelete();
        boolean dropsEdits = hasUnsavedChanges() && listed.stream().anyMatch(profile -> profile.id().equals(loadedProfileId));
        if (dropsEdits && ask.applyAsInt("Delete all " + listed.size() + " listed profiles?" + unsavedWarning(),
                new String[]{"Delete all profiles", "Keep"}) != 0) return;
        BulkDelete.each(this, "Session Handler", listed,
                SessionProfile::name, profile -> sessionManager.deleteProfile(profile.id()));
        if (dropsEdits && storedProfile(loadedProfileId) == null) loadedProfileId = "";
        refreshProfiles(SessionProfile.GENERAL_ID);
    }

    private String unsavedWarning() {
        if (!hasUnsavedChanges()) return "";
        updateSaveState();
        return "\nThe unsaved changes in " + unsavedNote + " are lost too.";
    }

    /** Asks before unsaved edits are left; true when they were saved or dropped. */
    private boolean leave() {
        updateSaveState();
        return switch (ask.applyAsInt("Unsaved changes in " + unsavedNote + ".", new String[]{"Save", "Discard", "Keep editing"})) {
            case 0 -> save();
            case 1 -> {
                revert();
                yield true;
            }
            default -> false;
        };
    }

    /** Shows {@code buttons} and returns the index of the pressed one; anything else = closed. */
    private int askUser(String message, String[] buttons) {
        return MessageDialogs.showOptionDialog(this, message, "Session Handler", JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, buttons, "Save".equals(buttons[0]) ? buttons[0] : buttons[buttons.length - 1]);
    }

    /** Replaces the questions (message, buttons → index); for tests. */
    void setAsk(ToIntBiFunction<String, String[]> asker) {
        ask = Objects.requireNonNull(asker, "asker");
    }

    /** Drops every open edit and shows the stored profile. */
    private void revert() {
        selectProfileWithoutLoading(loadedProfileId);
        loadSelectedProfile();
    }

    private List<FormField> edited() {
        return loadedProfileId.isBlank() ? List.of() : formFields.stream().filter(FormField::edited).toList();
    }

    /** Runs after every edit in the form, each key included. Stores nothing. */
    private void formChanged() {
        if (refreshing || loadedProfileId.isBlank()) return;
        refused = "";
        updateSaveState();
    }

    /** Save bar, error marks, the note next to Run Auth Now and the list row. */
    private void updateSaveState() {
        List<FormField> edited = edited();
        String parts = String.join(", ", edited.stream().map(field -> field.part).distinct().toList());
        if (edited.isEmpty()) {
            checkErrors = false;
            refused = "";
        }
        List<Problem> problems = checkErrors ? problems() : List.of();
        if (problems.isEmpty()) checkErrors = false;
        List<String> errors = new ArrayList<>(problems.stream().map(Problem::text).toList());
        if (!refused.isEmpty()) errors.add(refused);
        mark(problems, errors);
        String moved = String.join(", ", edited.stream().filter(field -> field.outdated).map(field -> field.part).distinct().toList());
        if (edited.isEmpty()) saveBar.saved("Saved");
        else if (!errors.isEmpty()) saveBar.invalid("Not saved: fix the "
                + (errors.size() == 1 ? "error" : errors.size() + " errors") + " above" + STILL_SAVED);
        else saveBar.edited("Not saved: " + parts + STILL_SAVED + (moved.isEmpty() ? "" : " · also changed elsewhere: " + moved));
        unsavedNote = parts.isEmpty() ? "" : "\"" + pageName.getText() + "\" (" + parts + ")";
        if (!parts.equals(unsavedParts)) {
            unsavedParts = parts;
            savedVersionNote.setVisible(!parts.isEmpty());
            profileList.repaint();
        }
        // Typed back to the old value, but the store moved on meanwhile: show the stored one.
        if (formFields.stream().anyMatch(field -> field.outdated && !field.edited() && !field.typing.getAsBoolean())) {
            SwingUtilities.invokeLater(() -> syncSavedElsewhere(loadedProfileId));
        }
    }

    private void mark(List<Problem> problems, List<String> errors) {
        outlined.forEach(component -> component.putClientProperty("JComponent.outline", null));
        outlined.clear();
        for (Problem problem : problems) {
            JComponent component = problem.at() instanceof JTable table
                    && SwingUtilities.getAncestorOfClass(JScrollPane.class, table) instanceof JScrollPane scroll ? scroll : problem.at();
            component.putClientProperty("JComponent.outline", "error");
            outlined.add(component);
        }
        for (int tab = 0; tab < editorTabs.getTabCount(); tab++) {
            int index = tab;
            Color color = problems.stream().anyMatch(problem -> problem.tab() == index) ? UiPalette.Tone.BAD.foreground() : null;
            editorTabs.setForegroundAt(tab, color);
        }
        if (!errors.isEmpty()) {
            errorMessage.setMessage(String.join("\n", errors.subList(0, Math.min(MAX_ERRORS, errors.size())))
                    + (errors.size() > MAX_ERRORS ? "\n+" + (errors.size() - MAX_ERRORS) + " more" : ""));
        }
        if (errorHolder.isVisible() == errors.isEmpty()) {
            errorHolder.setVisible(!errors.isEmpty());
            revalidate();
        }
    }

    /** One value Save refuses; {@code row} = model row of a table, or -1. */
    private record Problem(int tab, JComponent at, int row, String text) {
    }

    /** Everything wrong in the edited parts, with text still being typed. Parts not edited or not shown never block. */
    private List<Problem> problems() {
        List<Problem> found = new ArrayList<>();
        if (nameForm.edited() && nameField.getText().isBlank()) found.add(new Problem(GENERAL_TAB, nameField, -1, "Name: enter a name"));
        if (!linkedSource() && unreadable(ttlSpinner)) found.add(new Problem(GENERAL_TAB, ttlSpinner, -1, "TTL: enter a number of seconds, 0 or more"));
        if (!linkedSource()) {
            if (liveForm.edited()) {
                List<PathPatterns.Row> patterns = liveTraffic.patternRows();
                for (int i = 0; i < patterns.size(); i++) {
                    String error = patterns.get(i).enabled() ? PathPatterns.error(patterns.get(i)) : null;
                    if (error != null) found.add(new Problem(GENERAL_TAB, liveTraffic, -1, "Live re-login, path pattern " + (i + 1) + ": " + error));
                }
            }
            if (failureRulesForm.edited()) failureRuleProblems(found);
        }
        if ((scopeModeForm.edited() || criteriaForm.edited()) && scopeModeCombo.getSelectedItem() == SessionScopeMode.CUSTOM) {
            Map<String, Integer> counts = new HashMap<>();
            for (int row = 0; row < criteriaModel.getRowCount(); row++) {
                String group = criteriaModel.ruleAt(row);
                int number = counts.merge(group, 1, Integer::sum);
                String where = "Scope, " + (SessionScopeTableModel.COMMON.equals(group) ? "shared conditions" : "rule " + group)
                        + ", condition " + number + ": ";
                int at = row;
                new SessionScopeCriterion(enumValue(SessionCriterionType.class, shown(criteriaTable, row, 0), SessionCriterionType.HOST),
                        shown(criteriaTable, row, 1), shown(criteriaTable, row, 2)).validationError()
                        .ifPresent(error -> found.add(new Problem(SCOPE_TAB, criteriaTable, at, where + error)));
            }
        }
        if (!linkedSource()) {
            for (int row = 0; injectionForm.edited() && row < injectionModel.getRowCount(); row++) {
                String error = injectionError(row);
                if (error != null) found.add(new Problem(INJECTION_TAB, injectionTable, row, "Injection rule " + (row + 1) + ": " + error));
            }
            for (int row = 0; extractionForm.edited() && row < extractionModel.getRowCount(); row++) {
                String error = extractionError(row);
                if (error != null) found.add(new Problem(EXTRACTION_TAB, extractionTable, row, "Extraction rule " + (row + 1) + ": " + error));
            }
        }
        if (unreadable(schedulerIntervalSpinner)) {
            found.add(new Problem(SCHEDULER_TAB, schedulerIntervalSpinner, -1, "Scheduler, Every: enter a number of seconds, 1 or more"));
        }
        return found;
    }

    private void failureRuleProblems(List<Problem> found) {
        for (AuthFailureRule rule : failureRulesTable.failureRules()) {
            if (!rule.enabled()) continue;
            String error = rule.type() == AuthRuleType.JSON_PATH ? JsonPathSelector.validate(rule.expression()).orElse(null) : null;
            if (error == null && rule.options().operator() == StepConditionOperator.MATCHES_REGEX) error = regexError(rule.expectedValue());
            if (error != null) found.add(new Problem(GENERAL_TAB, failureRulesTable, -1, "Failure rules: " + error));
        }
    }

    /** Why an enabled injection row could not run, or null. A switched-off row may stay unfinished. */
    private String injectionError(int row) {
        if (!Boolean.parseBoolean(shown(injectionTable, row, 0))) return null;
        InjectRule.Target target = enumValue(InjectRule.Target.class, shown(injectionTable, row, 1), InjectRule.Target.REQUEST_HEADER);
        String selector = shown(injectionTable, row, 2).strip();
        if (target.usesTargetSelector() && selector.isEmpty()) return "enter a selector";
        String error = switch (target) {
            case REQUEST_JSON_PATH -> JsonPathSelector.validate(selector).orElse(null);
            case REQUEST_REGEX_REPLACEMENT, REQUEST_FULL_REGEX_REPLACEMENT -> regexError(selector);
            default -> null;
        };
        return error != null ? error : new ValueTransformService().validateTextChain(splitTransforms(shown(injectionTable, row, 5))).orElse(null);
    }

    private String extractionError(int row) {
        SessionExtractionRule rule;
        try {
            rule = extractionRule(row);
        } catch (IllegalArgumentException invalid) {
            return invalid.getMessage();
        }
        if (!rule.enabled()) return null;
        String selector = shown(extractionTable, row, 3).strip();
        if (rule.extractorType().usesSourceSelector() && selector.isEmpty()) return "enter a selector";
        return switch (rule.extractorType()) {
            case JSON_PATH -> JsonPathSelector.validate(selector).orElse(null);
            case REGEX -> regexError(selector);
            default -> null;
        };
    }

    private static String regexError(String regex) {
        try {
            Pattern.compile(regex);
            return null;
        } catch (PatternSyntaxException invalid) {
            return "invalid regex: " + invalid.getDescription();
        }
    }

    /** Typed text that is no number in the spinner's range. */
    private static boolean unreadable(JSpinner spinner) {
        javax.swing.JFormattedTextField text = ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField();
        if (!UnsavedChanges.typing(spinner)) return false;
        try {
            text.getFormatter().stringToValue(text.getText());
            return false;
        } catch (java.text.ParseException noNumber) {
            return true;
        }
    }

    private void goTo(Problem problem) {
        editorTabs.setSelectedIndex(problem.tab());
        if (problem.at() instanceof JTable table) {
            if (table == criteriaTable) scopeEditor.selectGroup(criteriaModel.ruleAt(problem.row()));
            int row = table.convertRowIndexToView(problem.row());
            if (row >= 0) {
                table.setRowSelectionInterval(row, row);
                table.scrollRectToVisible(table.getCellRect(row, 0, true));
            }
            if (SwingUtilities.getAncestorOfClass(JScrollPane.class, table) instanceof JScrollPane scroll) { // the tab scrolls too
                scroll.scrollRectToVisible(new Rectangle(0, 0, 1, scroll.getHeight()));
            }
        } else {
            problem.at().scrollRectToVisible(new Rectangle(0, 0, 1, problem.at().getHeight()));
        }
        JComponent focus = problem.at() instanceof JSpinner spinner ? ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField() : problem.at();
        focus.requestFocusInWindow();
    }

    /** Stores the edited parts on top of the record stored now; false when nothing was stored and the edits stay open. */
    private boolean save() {
        if (loadedProfileId.isBlank()) return true;
        stopEditing();
        SessionProfile latest = storedProfile(loadedProfileId);
        if (latest == null) {
            refreshProfiles(); // deleted elsewhere: says so
            return false;
        }
        showStored(latest, false);
        if (edited().isEmpty()) return true;
        List<Problem> problems = problems();
        if (!problems.isEmpty()) {
            checkErrors = true;
            updateSaveState();
            statusText = "Not saved: " + problems.getFirst().text(); // written out above the bar, no toast needed
            goTo(problems.getFirst());
            return false;
        }
        boolean linked = linkedSource();
        List<FormField> edited = edited().stream().filter(field -> !linked || !standaloneOnly.contains(field)).toList();
        List<FormField> conflicts = edited.stream().filter(field -> field.outdated).toList();
        if (!conflicts.isEmpty()) {
            String parts = String.join(", ", conflicts.stream().map(field -> field.part).distinct().toList());
            int answer = ask.applyAsInt("Also changed elsewhere since you started editing: " + parts + ".\n"
                    + "Your values would replace those; other changes made elsewhere stay.",
                    new String[]{"Keep mine", "Load the stored one", "Keep editing"});
            if (answer == 1) {
                quietly(() -> {
                    conflicts.forEach(field -> field.load(latest));
                    updateFormControls();
                });
                updateSaveState();
                return save(); // the other edited parts
            }
            if (answer != 0) return false;
        }
        if (linked && !confirmDroppedParts()) return false;
        SessionProfile now = storedProfile(loadedProfileId);
        if (now == null || !now.withState(latest.state()).equals(latest)) return save(); // changed while a question was open
        SessionProfile saved;
        try {
            saved = sessionManager.saveProfile(new SessionProfile(
                    latest.id(),
                    nameForm.edited() ? nameField.getText() : latest.name(),
                    latest.enabled(),
                    latest.systemProfile(),
                    readScope(latest.scope()),
                    linkForm.edited() ? (linked ? SessionAuthSource.LINKED : SessionAuthSource.STANDALONE) : latest.authSource(),
                    linkForm.edited() ? selectedLinkedAuthProfileId() : latest.linkedAuthProfileId(),
                    readAuthConfig(latest.authConfig(), linked),
                    readSchedulerConfig(latest.scheduler()),
                    latest.state(),
                    !linked && injectionForm.edited() ? readInjectionRules() : latest.injectionRules(),
                    !linked && extractionForm.edited() ? readExtractionRules() : latest.extractionRules()));
        } catch (RuntimeException exception) {
            refused = String.valueOf(exception.getMessage());
            updateSaveState();
            statusText = "Not saved: " + refused;
            return false;
        }
        edited.forEach(field -> field.accept(saved));
        if (linked) quietly(() -> standaloneOnly.forEach(field -> field.load(saved)));
        updateProfileListElement(saved);
        updateBindStrip(); // the list update above fires no selection event, so the strip would keep the old mode
        updateNextRun();
        showStored(saved, false);
        String done = conflicts.isEmpty() ? "Saved" : "Saved over a newer value set elsewhere";
        if (!conflicts.isEmpty()) CorestraLog.info(CorestraLog.Area.SESSION, saved.name(),
                "The form's value replaced one changed elsewhere while it was open", "");
        setStatus(linked ? done : AuthProviderFlowAnalyzer
                .liveResendRisk(saved.authConfig().retryPolicy(), saved.authConfig().liveResend())
                .map(risk -> done + ". Warning: " + risk).orElse(done));
        return true;
    }

    /** Linked profiles keep no rules or re-login policy of their own: names what this save drops. */
    private boolean confirmDroppedParts() {
        int rules = injectionModel.getRowCount() + extractionModel.getRowCount();
        List<String> lost = new ArrayList<>();
        if (rules > 0) lost.add(rules + (rules == 1 ? " local rule" : " local rules") + " (injection, extraction)");
        for (FormField field : List.of(liveForm, failureRulesForm)) if (field.edited()) lost.add("the unsaved " + field.part);
        if (lost.isEmpty()) return true;
        return ask.applyAsInt("A linked profile takes injection, extraction, failure rules and live re-login from its Auth Provider.\n"
                + "Saving deletes " + String.join(" and ", lost) + ".", new String[]{"Save and delete", "Keep editing"}) == 0;
    }

    /** The stored scope with the edited parts on top; Custom conditions are checked when they or the mode change. */
    private SessionScope readScope(SessionScope stored) {
        SessionScope scope = stored;
        if (scopeModeForm.edited() || criteriaForm.edited()) {
            SessionScope form = criteriaModel.scope((SessionScopeMode) scopeModeCombo.getSelectedItem());
            SessionScope conditions = criteriaForm.edited() ? form : stored;
            scope = new SessionScope(form.mode(), conditions.criteria(), conditions.rules(), stored.tools());
        }
        return toolsForm.edited() ? scope.withTools(toolSourcesPanel.sources()) : scope;
    }

    private void toolSourcesChanged() {
        scopeEditor.setSources(toolSourcesPanel.sources());
        formChanged();
    }

    private SessionAuthConfig readAuthConfig(SessionAuthConfig stored, boolean linked) {
        boolean live = !linked && liveForm.edited();
        return new SessionAuthConfig(
                flowForm.edited() ? selectedFlowId() : stored.mainAuthFlowId(),
                ttlForm.edited() ? ((Number) ttlSpinner.getValue()).longValue() : stored.ttlSeconds(),
                stored.triggerCriteria(),
                !linked && failureRulesForm.edited() ? failureRulesTable.failureRules() : stored.failureRules(),
                live ? selectedReloginPolicy() : stored.retryPolicy(),
                live ? liveTraffic.policy() : stored.liveResend());
    }

    private String selectedFlowId() {
        FlowOption option = (FlowOption) authFlowCombo.getSelectedItem();
        return option == null ? "" : option.id();
    }

    /** The live re-login editor's value; an invalid pattern counts as its error text, so it can be told from a valid one. */
    private Object liveTrafficValue() {
        try {
            return List.of(liveTraffic.mode(), liveTraffic.policy());
        } catch (IllegalArgumentException invalid) {
            return List.of(liveTraffic.mode(), String.valueOf(invalid.getMessage()));
        }
    }

    private boolean linkedSource() {
        return authSourceCombo.getSelectedItem() == AuthSourceMode.LINKED_AUTH_PROFILE;
    }

    /** Standalone profiles have one re-login flow: Off = no retry, otherwise re-login (and resend per methods). */
    private AuthRetryPolicy selectedReloginPolicy() {
        return liveTraffic.mode() == LiveTrafficPanel.Mode.OFF ? AuthRetryPolicy.NO_RETRY : SessionAuthConfig.DEFAULT_RETRY_POLICY;
    }

    private String selectedLinkedAuthProfileId() {
        if (authSourceCombo.getSelectedItem() != AuthSourceMode.LINKED_AUTH_PROFILE) {
            return "";
        }
        AuthProfileOption option = (AuthProfileOption) linkedAuthProfileCombo.getSelectedItem();
        return option == null ? "" : option.id(); // blank = idle linked slot
    }

    private SessionSchedulerConfig readSchedulerConfig(SessionSchedulerConfig stored) {
        return new SessionSchedulerConfig(
                schedulerForm.edited() ? schedulerEnabledCheck.isSelected() : stored.enabled(),
                intervalForm.edited() ? ((Number) schedulerIntervalSpinner.getValue()).longValue() : stored.intervalSeconds(),
                startupForm.edited() ? schedulerStartupCheck.isSelected() : stored.runAtStartup());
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
        return java.util.stream.IntStream.range(0, extractionModel.getRowCount()).mapToObj(this::extractionRule).toList();
    }

    /** One row as a rule, with text still being typed; throws IllegalArgumentException for an unusable one. */
    private SessionExtractionRule extractionRule(int row) {
        List<String> transforms = splitTransforms(shown(extractionTable, row, 7));
        ValueTransformService.sendTimeOnlyError(transforms).ifPresent(error -> { throw new IllegalArgumentException(error); });
        ExtractRule.ExtractorType type = enumValue(ExtractRule.ExtractorType.class, shown(extractionTable, row, 2),
                ExtractRule.ExtractorType.HEADER);
        String group = shown(extractionTable, row, 5).strip();
        if (type == ExtractRule.ExtractorType.REGEX && !group.matches("\\d{0,4}")) {
            throw new IllegalArgumentException("Group must be a number, 0 or more (0 = whole match)");
        }
        return new SessionExtractionRule(
                UUID.randomUUID().toString(),
                Boolean.parseBoolean(shown(extractionTable, row, 0)),
                enumValue(ExtractRule.SourceSide.class, shown(extractionTable, row, 1), ExtractRule.SourceSide.RESPONSE),
                type,
                shown(extractionTable, row, 3).strip(),
                shown(extractionTable, row, 6).strip(),
                splitTools(shown(extractionTable, row, 8)),
                transforms,
                enumValue(ExtractRule.RegexSource.class, shown(extractionTable, row, 4), ExtractRule.RegexSource.BODY),
                parseNonNegativeInt(group, 0));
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

    private void clearSelectedState() {
        SessionProfile profile = selectedProfile();
        if (profile == null) {
            return;
        }
        String detail = profile.usesLinkedAuthProfile()
                ? "This clears the linked actor's shared auth state while preserving credentials."
                : "This clears the standalone Session state.";
        if (MessageDialogs.confirm(this, "Clear stored values for \"" + profile.name() + "\"?\n" + detail,
                "Clear Session State", "Clear values", "Keep")) {
            // Off the EDT: clearing waits for a login holding the profile lock (network, TOTP wait).
            new javax.swing.SwingWorker<Void, Void>() {
                @Override protected Void doInBackground() {
                    sessionManager.run(profile.id(), dev.nquangit.corestra.session.SessionAction.CLEAR);
                    return null;
                }

                @Override protected void done() {
                    try {
                        get();
                    } catch (Exception exception) {
                        if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
                        Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                        dev.nquangit.corestra.diagnostics.CorestraLog.warn(dev.nquangit.corestra.diagnostics.CorestraLog.Area.SESSION, profile.name(),
                                "Clear state failed", dev.nquangit.corestra.diagnostics.CorestraLog.describe(cause));
                        dev.nquangit.corestra.ui.component.Toast.error(SessionHandlerPanel.this, "Clear state failed: " + cause.getMessage());
                    }
                    refreshProfiles(); // the user may have moved to another profile meanwhile
                }
            }.execute();
        }
    }

    private void showActionMenuOnList() {
        int index = profileList.getSelectedIndex();
        java.awt.Rectangle cell = index < 0 ? null : profileList.getCellBounds(index, index);
        if (cell != null) showActionMenu(profileList, cell.x + 16, cell.y + cell.height);
    }

    private void showActionMenu(java.awt.Component anchor, int x, int y) {
        SessionProfile profile = storedProfile(loadedProfileId);
        if (profile == null) {
            return;
        }
        SessionActionMenu.popup(sessionManager.actionProblems(profile.id()), this::runSelectedAction).show(anchor, x, y);
    }

    private void runSelectedAction(SessionAction action) {
        if (action == SessionAction.CLEAR) {
            clearSelectedState();
            return;
        }
        SessionProfile profile = storedProfile(loadedProfileId);
        if (profile == null) {
            return;
        }
        String note = hasUnsavedChanges() ? " (Used the saved version, not your unsaved changes.)" : "";
        runAuthButton.setEnabled(false);
        actionsButton.setEnabled(false);
        setStatus(action.label() + " is running...");
        running.put(profile.id(), action.label() + " running…");
        updateStatePill();
        new SwingWorker<SessionAuthenticationResult, Void>() {
            @Override
            protected SessionAuthenticationResult doInBackground() {
                return sessionManager.run(profile.id(), action);
            }

            @Override
            protected void done() {
                try {
                    SessionAuthenticationResult result = get();
                    refreshProfiles(); // the user may have moved to another profile meanwhile
                    status(action == SessionAction.AUTO ? formatAuthenticationResult(result)
                            : SessionActionMenu.describe(action, result));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    status("Authentication was interrupted.");
                } catch (ExecutionException exception) {
                    Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                    String detail = cause.getMessage() == null || cause.getMessage().isBlank()
                            ? cause.getClass().getSimpleName() : cause.getMessage();
                    status("Authentication failed: " + detail);
                } finally {
                    runAuthButton.setEnabled(true);
                    actionsButton.setEnabled(true);
                    running.remove(profile.id());
                    updateStatePill();
                }
            }

            private void status(String text) {
                setStatus((profile.id().equals(loadedProfileId) ? text : profile.name() + ": " + text) + note);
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

    private void stopEditing() {
        stopEditing(criteriaTable);
        stopEditing(injectionTable);
        stopEditing(extractionTable);
        failureRulesTable.stopEditing();
        for (JSpinner spinner : List.of(ttlSpinner, schedulerIntervalSpinner)) {
            if (!UnsavedChanges.typing(spinner)) continue;
            try {
                spinner.commitEdit();
            } catch (java.text.ParseException notANumber) {
                // stays as typed; Save names it
            }
        }
    }

    /** The rows as text, including a cell being typed: opening an editor and leaving it alone is no edit. */
    private static List<List<String>> cells(JTable table) {
        return java.util.stream.IntStream.range(0, table.getModel().getRowCount()).mapToObj(row ->
                java.util.stream.IntStream.range(0, table.getModel().getColumnCount()).mapToObj(column -> shown(table, row, column)).toList())
                .toList();
    }

    /** What a cell shows now, typed text included; never null. */
    private static String shown(JTable table, int modelRow, int modelColumn) {
        return Objects.toString(AccessTables.liveValue(table, modelRow, modelColumn), "");
    }

    /** The spinner's number, or the text typed over it. */
    private static Object number(JSpinner spinner) {
        return UnsavedChanges.typing(spinner)
                ? ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().getText() : spinner.getValue();
    }

    private static void showNumber(JSpinner spinner, long value) {
        spinner.setValue(value);
        ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().setValue(value); // also over typed text when the number is the same
    }

    /**
     * One part of the form. Edited = the editor no longer holds what it held right after loading; comparing the raw
     * editor value keeps normalised or unreadable stored values from counting as an edit.
     */
    private static final class FormField {
        private final String part;
        private final Function<SessionProfile, Object> stored;
        private final Supplier<Object> editor;
        private final Consumer<SessionProfile> show;
        private final BooleanSupplier typing;
        private Object shownStored;
        private Object shownEditor;
        /** The stored value changed while this part was edited. */
        private boolean outdated;

        /** {@code part} names it in the save bar; several fields may share one name. */
        FormField(String part, Function<SessionProfile, Object> stored, Supplier<Object> editor, Consumer<SessionProfile> show) {
            this(part, stored, editor, show, () -> false);
        }

        /** {@code typing}: text not in the editor's value yet, which showing a stored value would wipe. */
        FormField(String part, Function<SessionProfile, Object> stored, Supplier<Object> editor, Consumer<SessionProfile> show,
                  BooleanSupplier typing) {
            this.part = part;
            this.stored = stored;
            this.editor = editor;
            this.show = show;
            this.typing = typing;
        }

        void load(SessionProfile profile) {
            show.accept(profile);
            accept(profile);
        }

        /** The editor and {@code profile} agree from now on. */
        void accept(SessionProfile profile) {
            shownStored = stored.apply(profile);
            shownEditor = editor.get();
            outdated = false;
        }

        boolean edited() {
            return !Objects.equals(editor.get(), shownEditor);
        }

        /** The stored value moved on since it was shown, and the saved one is another. */
        boolean replaces(SessionProfile latest, SessionProfile saved) {
            Object now = stored.apply(latest);
            return !Objects.equals(now, shownStored) && !Objects.equals(now, stored.apply(saved));
        }
    }

    private static void stopEditing(JTable table) {
        if (table.isEditing()) {
            table.getCellEditor().stopCellEditing();
        }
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

    private void removeSelectedRows(JTable table, UndoSlot undo) {
        changeRows(table, undo, () -> {
            int[] rows = Arrays.stream(table.getSelectedRows()).map(table::convertRowIndexToModel).sorted().toArray();
            for (int i = rows.length - 1; i >= 0; i--) ((DefaultTableModel) table.getModel()).removeRow(rows[i]);
        });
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
        SessionProfile profile = selectedProfile();
        return profile == null ? List.of() : sessionManager.availableInjectionVariableTemplates(profile);
    }

    private String selectedInjectionVariableNamespace() {
        SessionProfile profile = selectedProfile();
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

    /**
     * Tools cell: a popup of tool chips under the cell (no modal dialog). No chip = all tools; the edit ends when
     * the popup closes.
     */
    private static final class ToolSourceCellEditor extends AbstractCellEditor implements TableCellEditor {
        private final JButton button = new JButton();
        private String value = "";

        private ToolSourceCellEditor(Component parent) {
            button.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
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
            SwingUtilities.invokeLater(() -> showChips(table, row, column));
            return button;
        }

        private void showChips(JTable table, int row, int column) {
            if (!table.isShowing() || !table.isEditing()) return;
            List<String> selected = splitTools(value);
            java.util.LinkedHashSet<String> options = new java.util.LinkedHashSet<>(List.of(COMMON_TOOL_TYPES));
            options.addAll(selected);
            ChipField chips = ChipField.toggle(List.copyOf(options)).casing(dev.nquangit.corestra.ui.component.ChipValues.Case.UPPER)
                    .labels(ChipField::titleCase);
            chips.setValues(selected);
            JLabel hint = new JLabel(selected.isEmpty() ? "No tool picked = all tools" : " ");
            chips.addChangeListener(values -> {
                value = String.join(",", values);
                button.setText(displayTools(value));
                hint.setText(values.isEmpty() ? "No tool picked = all tools" : " ");
            });
            JPanel content = new JPanel(new BorderLayout(0, 4));
            content.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
            content.add(chips, BorderLayout.CENTER);
            content.add(hint, BorderLayout.SOUTH);
            content.setPreferredSize(new Dimension(Math.max(320, table.getColumnModel().getColumn(column).getWidth()),
                    content.getPreferredSize().height + 24));
            javax.swing.JPopupMenu popup = new javax.swing.JPopupMenu();
            popup.add(content);
            popup.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
                @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) { }
                @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
                    SwingUtilities.invokeLater(ToolSourceCellEditor.this::fireEditingStopped);
                }
                @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
            });
            Rectangle cell = table.getCellRect(row, column, true);
            popup.show(table, cell.x, cell.y + cell.height);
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
