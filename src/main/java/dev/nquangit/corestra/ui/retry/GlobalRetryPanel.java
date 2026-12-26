package dev.nquangit.corestra.ui.retry;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.flow.control.StepConditionOperator;
import dev.nquangit.corestra.http.retry.RetryCondition;
import dev.nquangit.corestra.http.retry.RetryConditionSource;
import dev.nquangit.corestra.http.retry.RetryConfig;
import dev.nquangit.corestra.http.retry.RetryMessage;
import dev.nquangit.corestra.http.retry.RetryPresets;
import dev.nquangit.corestra.http.retry.RetryProfile;
import dev.nquangit.corestra.http.retry.RetryRequestContext;
import dev.nquangit.corestra.http.retry.RetryRule;
import dev.nquangit.corestra.http.retry.RetryRuleTester;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.ChipValues;
import dev.nquangit.corestra.ui.component.ConditionGroups;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EmptyStateCard;
import dev.nquangit.corestra.ui.component.InlineMessage;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RecordTabs;
import dev.nquangit.corestra.util.Duplicates;
import dev.nquangit.corestra.ui.component.RegexEval;
import dev.nquangit.corestra.ui.component.RegexField;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.SaveBar;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.SwitchBox;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.ui.component.NumberField;
import dev.nquangit.corestra.ui.component.UnsavedChanges;
import dev.nquangit.corestra.ui.component.WrapLayout;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.util.stream.Collectors;
import java.awt.*;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.ToIntBiFunction;

/**
 * Root "Global Retry" tab. Edits ordered retry profiles (which requests they cover and how long to
 * wait), each with ordered rules (first match decides RETRY or STOP) whose conditions are grouped:
 * conditions in the same group are AND-ed, groups are OR-ed (edited as cards). Changes stay in the form until
 * Save: a rule is often briefly incomplete while it is edited, and the whole configuration is validated together.
 * All guidance is plain text; Burp's look-and-feel does not render HTML labels reliably.
 */
public final class GlobalRetryPanel extends JPanel implements UnsavedChanges {
    private final ProjectSettingsRepository repository;
    private final RetryRuleTester tester = new RetryRuleTester(Clock.systemUTC());

    private static final String EDITOR = "editor";
    private static final String EMPTY = "empty";

    // Working copy
    private final List<RetryProfile> profiles = new ArrayList<>();
    private final List<RetryRule> rules = new ArrayList<>();
    private int profileIndex = -1;
    private int ruleIndex = -1;
    private boolean updating;

    // Top bar
    private final JCheckBox masterEnabled = new SwitchBox("Enable global retry");

    // Save bar
    private final SaveBar saveBar = new SaveBar(this, this::revert, this::save);
    private final InlineMessage errorMessage = new InlineMessage(UiPalette.Tone.BAD, "", null, null);
    private final UndoSlot ruleUndo = new UndoSlot();

    // Profiles
    private final RecordTabs profileStrip = new RecordTabs("profile");
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final JTabbedPane tabs = new JTabbedPane();

    // Profile form
    private final JTextField profileName = new JTextField(24);
    private final JCheckBox profileEnabled = new SwitchBox("Profile enabled");
    final ChipField tools = ChipField.toggle(RetryProfile.SUPPORTED_TOOLS).casing(ChipValues.Case.UPPER).labels(ChipField::titleCase);
    private final JCheckBox scopeOnly = new SwitchBox("Only requests in Burp's target scope");
    private final RegexField hostPattern = new RegexField(28);
    private final RegexField pathPattern = new RegexField(28);
    private final ChipField methods = ChipField.toggle(List.of("GET", "HEAD", "OPTIONS", "POST", "PUT", "PATCH", "DELETE"))
            .casing(ChipValues.Case.UPPER);
    private final JSpinner maxRetries = new JSpinner(new SpinnerNumberModel(3, 1, RetryProfile.MAX_RETRIES, 1));
    private final JSpinner baseDelay = new JSpinner(new SpinnerNumberModel(1_000L, 0L, RetryProfile.MAX_DELAY_MILLIS, 100L));
    private final JSpinner maxDelay = new JSpinner(new SpinnerNumberModel(30_000L, 0L, RetryProfile.MAX_DELAY_MILLIS, 1_000L));
    private final JSpinner multiplier = new JSpinner(new SpinnerNumberModel(2.0, 1.0, 10.0, 0.5));
    private final JCheckBox retryAfter = new SwitchBox("Honor Retry-After header (when the rule has no fixed delay)");
    private final JSpinner budget = new JSpinner(new SpinnerNumberModel(60, 1, (int) (RetryProfile.MAX_DELAY_MILLIS / 1000), 5));
    private final JCheckBox cooldown = new SwitchBox("Host cooldown: hold other requests to a host while it is being retried");

    // Rules
    private final RuleTableModel ruleTableModel = new RuleTableModel();
    private final JTable ruleTable = EnumLabels.install(EmptyHint.table(ruleTableModel, "Right-click to add a rule"));

    // Rule form
    private final JTextField ruleName = new JTextField(24);
    private final JCheckBox ruleEnabled = new SwitchBox("Rule enabled");
    private final SegmentedControl<RetryRule.Action> ruleAction = new SegmentedControl<RetryRule.Action>()
            .addSegment(RetryRule.Action.RETRY, "Retry", "Wait, then resend the request")
            .addSegment(RetryRule.Action.STOP, "Stop", "Deliver the response as-is and stop evaluating rules");
    private final JCheckBox ownDelay = new SwitchBox("Fixed delay");
    private final JSpinner ruleDelay = new JSpinner(new SpinnerNumberModel(1_000L, 0L, RetryProfile.MAX_DELAY_MILLIS, 100L));
    private final JCheckBox ownMaxRetries = new SwitchBox("Max retries");
    private final JSpinner ruleMaxRetries = new JSpinner(new SpinnerNumberModel(3, 1, RetryProfile.MAX_RETRIES, 1));
    private final JComboBox<RetryRule.Highlight> ruleHighlight = EnumLabels.combo(RetryRule.Highlight.values());
    private final ConditionGroups<ConditionDraft> conditionGroups = new ConditionGroups<>(
            ConditionDraft::group, ConditionDraft::withGroup, RetryConditionEditor::new, ConditionDraft::blank)
            .caption("Retry when any group matches · all conditions in a group must match")
            .maxGroups(RetryCondition.MAX_GROUP)
            .presets(RetryPresets.all().stream().map(preset -> new ConditionGroups.Preset<>(preset.name(),
                    () -> preset.create().conditions().stream().map(ConditionDraft::of).toList())).toList());
    private final WrappedText expression = new WrappedText(" ", 640);
    private final JPanel ruleEditor = new JPanel(new BorderLayout(0, 6));

    // Test
    private final JComboBox<String> testTool = new JComboBox<>(RetryProfile.SUPPORTED_TOOLS.toArray(String[]::new));
    private final JTextField testMethod = new JTextField("GET", 6);
    private final JTextField testHost = new JTextField("example.com", 18);
    private final JTextField testPath = new JTextField("/", 18);
    private final JCheckBox testInScope = new JCheckBox("In Burp scope", true);
    private final JTextArea testResponse = new JTextArea(8, 40);
    private final WrappedText testResult = new WrappedText(" ", 640);

    /**
     * Creates the tab.
     *
     * @param repository project settings store
     */
    public GlobalRetryPanel(ProjectSettingsRepository repository) {
        super(new BorderLayout(0, 6));
        this.repository = Objects.requireNonNull(repository, "repository");
        tools.setToolTipText(Tooltips.text("SCANNER: retry waits add to the measured response time and can cause false positives"
                + " in time-based checks (e.g. blind SQLi)."));
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        add(topBar(), BorderLayout.NORTH);
        JPanel editor = new JPanel(new BorderLayout(0, 4));
        editor.add(profilesStrip(), BorderLayout.NORTH);
        editor.add(profileTabs(), BorderLayout.CENTER);
        JButton create = StyledButton.primary("+ New profile");
        create.addActionListener(event -> addProfile());
        body.add(editor, EDITOR);
        body.add(EmptyStateCard.create("No retry profiles", "Profiles resend rate-limited (429) and failing (5xx) responses"
                + " before Session Handler and Auto Trigger see them.", create), EMPTY);
        add(body, BorderLayout.CENTER);
        errorMessage.setVisible(false);
        saveBar.refreshWhileShown(this::refreshSaveState);
        JPanel south = new JPanel(new BorderLayout(0, 4));
        south.add(errorMessage, BorderLayout.CENTER);
        south.add(saveBar, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);
        load(repository.load().retry());
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) reloadIfChanged();
        });
    }

    /** The stored rules the form was filled from; {@link #hasUnsavedChanges} compares with it. */
    private RetryConfig loaded;
    /** Message and buttons (the last one changes nothing) to the index of the button pressed. */
    private ToIntBiFunction<String, String[]> ask = (message, options) -> MessageDialogs.showOptionDialog(this, message, "Global Retry",
            JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[options.length - 1]);

    void setAsk(ToIntBiFunction<String, String[]> ask) {
        this.ask = Objects.requireNonNull(ask);
    }

    /** Shows rules stored elsewhere (project import, undo, clean-up). Unsaved edits stay; Save then asks. EDT. */
    public void reloadIfChanged() {
        RetryConfig stored = repository.load().retry();
        if (!stored.equals(loaded) && !hasUnsavedChanges()) load(stored);
    }

    /**
     * The form differs from the configuration last loaded or saved (an incomplete rule counts). Reads the editors
     * without committing them, so the drawer can poll it while the user types.
     */
    @Override
    public boolean hasUnsavedChanges() {
        if (profileSpinners().stream().anyMatch(UnsavedChanges::typing) || UnsavedChanges.typing(ruleDelay)
                || UnsavedChanges.typing(ruleMaxRetries)) return true;
        try {
            List<RetryRule> formRules = new ArrayList<>(rules);
            RetryRule rule = formRule();
            if (rule != null) formRules.set(ruleIndex, rule);
            List<RetryProfile> formProfiles = new ArrayList<>(profiles);
            RetryProfile profile = formProfile(formRules);
            if (profile != null) formProfiles.set(profileIndex, profile);
            return !Objects.equals(new RetryConfig(masterEnabled.isSelected(), formProfiles), loaded);
        } catch (IllegalArgumentException invalid) {
            return true;
        }
    }

    /** The drawer save hotkey (Ctrl+S): same as the Save button. */
    @Override
    public boolean saveChanges() {
        return save();
    }

    @Override
    public boolean confirmLeave() {
        if (!hasUnsavedChanges()) return true;
        int choice = ask.applyAsInt("Global Retry has unsaved changes.", new String[]{"Save", "Discard", "Keep editing"});
        if (choice == 0) return save();
        if (choice == 1) revert();
        return choice == 1;
    }

    private void revert() {
        load(repository.load().retry());
    }

    private void refreshSaveState() {
        if (!hasUnsavedChanges()) {
            showError("");
            saveBar.saved("Saved · " + loaded.summary());
        } else if (errorMessage.isVisible()) saveBar.invalid("Not saved: fix the error above");
        else saveBar.edited("Not saved: live traffic still uses the saved rules");
    }

    /** What stopped a save or a switch to another rule or profile; empty = nothing. */
    private void showError(String text) {
        errorMessage.setMessage(text);
        errorMessage.setVisible(!text.isEmpty());
    }

    // ── Layout ──────────────────────────────────────────────────────────────

    private JPanel topBar() {
        JButton defaults = StyledButton.neutral("Load defaults");
        defaults.setToolTipText("Fill the form with the standard profile and rules; Save keeps them");
        defaults.addActionListener(event -> loadDefaults());
        JPanel bar = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 0));
        bar.add(masterEnabled);
        bar.add(defaults);
        return bar;
    }

    private RecordTabs profilesStrip() {
        profileStrip.setStripToolTip("Profiles are tried left to right: the first enabled profile covering the request"
                + " (tool, scope, host, path, method) handles it. Put specific profiles first; drag a tab to reorder.");
        profileStrip.onSelect(this::selectProfile)
                .onAdd(this::addProfile)
                .onRename(this::renameProfile)
                .onDuplicate(index -> mutateProfiles(() -> {
                    RetryProfile source = profiles.get(index);
                    profiles.add(index + 1, source.copyNamed(Duplicates.copyName(source.name(), names())));
                    return index + 1;
                }))
                .onMove(this::moveProfile)
                .onDelete(index -> mutateProfiles(() -> {
                    profiles.remove((int) index);
                    return Math.min(index, profiles.size() - 1);
                }))
                .onClearAll(this::clearAllProfiles);
        return profileStrip;
    }

    /** Adds a standard profile with a unique name and selects it. */
    void addProfile() {
        mutateProfiles(() -> {
            String name = "Profile 1";
            for (int n = 2; names().contains(name); n++) name = "Profile " + n;
            profiles.add(RetryProfile.standard(name));
            return profiles.size() - 1;
        });
    }

    /** Moves a profile to another priority position and keeps it selected. */
    void moveProfile(int from, int to) {
        mutateProfiles(() -> {
            profiles.add(to, profiles.remove(from));
            return to;
        });
    }

    private void renameProfile(int index, String name) {
        selectProfile(index);
        if (profileIndex != index) return;
        profileName.setText(name);
        tryCommit();
    }

    private List<String> names() {
        return profiles.stream().map(RetryProfile::name).toList();
    }

    SaveBar saveBar() {
        return saveBar;
    }

    UndoSlot ruleUndo() {
        return ruleUndo;
    }

    /** Whether the "No retry profiles" card is shown (for tests). */
    boolean showsEmptyState() {
        return profiles.isEmpty();
    }

    /** Index of the selected profile tab (for tests). */
    int selectedProfileTab() {
        return profileStrip.selectedIndex();
    }

    private JTabbedPane profileTabs() {
        tabs.addTab("Rules", rulesTab());
        tabs.addTab("Scope & limits", scrolled(scopeTab()));
        tabs.addTab("Test", testTab());
        tabs.addChangeListener(event -> {
            if (!updating) tryCommit();
        });
        return tabs;
    }

    private JPanel scopeTab() {
        hostPattern.setToolTipText("Regex, full match against the host. Blank = any host.");
        hostPattern.setMode(RegexEval.Mode.MATCHES);
        hostPattern.setSamples(() -> List.of(testHost.getText()));
        pathPattern.setToolTipText("Regex, searched in the path. Blank = any path.");
        pathPattern.setMode(RegexEval.Mode.FIND);
        pathPattern.setSamples(() -> List.of(testPath.getText()));
        methods.setToolTipText("None selected = any method. Retrying POST/PUT/DELETE can repeat a side effect.");
        budget.setToolTipText("The Burp tool's thread waits meanwhile; unloading the extension releases it.");
        Form coverage = new Form();
        coverage.row("Name", inline(profileName, profileEnabled));
        coverage.row("Tools", tools);
        coverage.span(scopeOnly);
        coverage.row("Host regex", hostPattern);
        coverage.row("Path regex", pathPattern);
        JLabel anyMethod = new JLabel("none selected = any");
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(anyMethod, () -> UiPalette.muted());
        coverage.row("Methods", inline(methods, anyMethod));
        Form limits = new Form();
        for (JSpinner spinner : List.of(maxRetries, baseDelay, maxDelay, multiplier, budget, ruleDelay, ruleMaxRetries)) NumberField.keepsTyped(spinner);
        limits.row("Max retries", inline(maxRetries, new JLabel("Max total wait (s)"), budget));
        limits.row("Base delay (ms)", inline(baseDelay, new JLabel("Max per wait (ms)"), maxDelay,
                new JLabel("Multiplier"), multiplier));
        limits.span(retryAfter);
        limits.span(cooldown);
        limits.span(new WrappedText("No response at all (timeouts) cannot be retried. Signature blocks, challenges"
                + " and IP bans repeat on resend: STOP them instead.", 600));
        JPanel page = new JPanel(new BorderLayout());
        page.add(Section.stack(
                Section.of("Coverage", "Which requests this profile handles. Profiles are tried left to right.",
                        coverage.panel),
                Section.of("Waiting", "Used by RETRY rules without their own delay or limit.", limits.panel)),
                BorderLayout.NORTH);
        return page;
    }

    private JPanel rulesTab() {
        ruleTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        ruleTable.getColumnModel().getColumn(0).setMaxWidth(40);
        ruleTable.getColumnModel().getColumn(2).setMaxWidth(70);
        ruleTable.getColumnModel().getColumn(3).setMaxWidth(90);
        ruleTable.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && !updating) selectRule(ruleTable.getSelectedRow());
        });
        ruleTable.getTableHeader().setToolTipText(Tooltips.text("Tried top to bottom on every response: the first match decides RETRY (wait, resend)"
                + " or STOP (deliver as-is). No match = delivered unchanged."));
        ruleTable.setPreferredScrollableViewportSize(new Dimension(320, 110));
        RowActions ruleActions = RowActions.on(ruleTable)
                .add("Add rule", () -> mutateRules(() -> {
                    rules.add(RetryRule.of("New rule", RetryRule.Action.RETRY, List.of(RetryCondition.of(
                            RetryConditionSource.STATUS, "", StepConditionOperator.EQUALS, "429"))));
                    return rules.size() - 1;
                }))
                .edit(ruleName::requestFocusInWindow)
                .item("Duplicate", () -> mutateRules(() -> {
                    if (ruleIndex < 0) return ruleIndex;
                    rules.add(ruleIndex + 1, rules.get(ruleIndex).withNewId());
                    return ruleIndex + 1;
                }))
                .item("Move up", () -> mutateRules(() -> move(rules, ruleIndex, -1)))
                .item("Move down", () -> mutateRules(() -> move(rules, ruleIndex, 1)))
                .remove(() -> mutateRules(() -> {
                    if (ruleIndex < 0) return ruleIndex;
                    rules.remove(ruleIndex);
                    return Math.min(ruleIndex, rules.size() - 1);
                }))
                .add("Clear all rules", this::clearAllRules).group(MenuGroup.DELETE).hiddenWhen(rules::isEmpty)
                .undo(ruleUndo)
                .install();
        JButton addPreset = StyledButton.neutral("Add preset…");
        addPreset.setToolTipText("Insert a ready-made rule below the selected one");
        addPreset.addActionListener(event -> presetMenu().show(addPreset, 0, addPreset.getHeight()));

        JPanel top = new JPanel(new BorderLayout(0, 2));
        top.add(ruleActions.headerBar("Rules · first match decides").addTrailing(addPreset), BorderLayout.NORTH);
        top.add(new JScrollPane(ruleTable), BorderLayout.CENTER);

        buildRuleEditor();
        top.setMinimumSize(new Dimension(0, 110)); // two rules stay in sight on a low window, the editor scrolls
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, scrolled(ruleEditor));
        split.setResizeWeight(0.35);
        split.setBorder(BorderFactory.createEmptyBorder());
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(split, BorderLayout.CENTER);
        return panel;
    }

    private void buildRuleEditor() {
        ownDelay.setToolTipText(Tooltips.text("Wait this long before each retry, overriding Retry-After and the profile's backoff."
                + " Off = the profile's backoff."));
        ownMaxRetries.setToolTipText("Resend limit while this rule matches. Off = the profile's max retries.");
        ownDelay.addItemListener(event -> ruleDelay.setEnabled(ownDelay.isSelected() && ownDelay.isEnabled()));
        ownMaxRetries.addItemListener(event -> ruleMaxRetries.setEnabled(ownMaxRetries.isSelected() && ownMaxRetries.isEnabled()));
        JPanel fields = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 2));
        fields.add(new JLabel("Name")); fields.add(ruleName);
        fields.add(ruleEnabled);
        fields.add(ruleAction);
        fields.add(ownDelay); fields.add(ruleDelay); fields.add(new JLabel("ms"));
        fields.add(ownMaxRetries); fields.add(ruleMaxRetries);
        fields.add(new JLabel("Highlight")); fields.add(ruleHighlight);

        conditionGroups.addChangeListener(rows -> refreshExpression());
        JPanel conditions = new JPanel(new BorderLayout(0, 4));
        conditions.add(conditionGroups, BorderLayout.CENTER);
        conditions.add(expression, BorderLayout.SOUTH);

        ruleEditor.add(Section.of("Selected rule", null, fields), BorderLayout.NORTH);
        ruleEditor.add(Section.of("Conditions", null, conditions), BorderLayout.CENTER);
    }

    private JPanel testTab() {
        testResponse.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        testResponse.setText("HTTP/1.1 429 Too Many Requests\nRetry-After: 5\nContent-Type: text/plain\n\nslow down");
        testResponse.setToolTipText("Raw response: status line, headers, blank line, body");
        JButton evaluate = StyledButton.neutral("Evaluate");
        evaluate.setToolTipText(Tooltips.text("Shows which profile and rule would handle the pasted response, using the current"
                + " form (saved or not). Nothing is sent."));
        evaluate.addActionListener(event -> runTest());
        JPanel request = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 2));
        request.add(new JLabel("Tool")); request.add(testTool);
        request.add(new JLabel("Method")); request.add(testMethod);
        request.add(new JLabel("Host")); request.add(testHost);
        request.add(new JLabel("Path")); request.add(testPath);
        request.add(testInScope);
        request.add(evaluate);
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        panel.add(request, BorderLayout.NORTH);
        panel.add(new JScrollPane(testResponse), BorderLayout.CENTER);
        panel.add(testResult, BorderLayout.SOUTH);
        return panel;
    }

    // ── Loading and committing ──────────────────────────────────────────────

    /** Fills the form with the defaults; like any edit, they are stored by Save only. */
    void loadDefaults() {
        if (hasUnsavedChanges() && ask.applyAsInt("Global Retry has unsaved changes. Loading the defaults replaces them.",
                new String[]{"Load defaults", "Keep editing"}) != 0) return;
        fill(RetryConfig.defaults());
    }

    /** Shows a stored configuration: the form has no unsaved edits afterwards. */
    void load(RetryConfig config) {
        loaded = config;
        fill(config);
    }

    /** Replaces the working copy with a configuration. */
    private void fill(RetryConfig config) {
        updating = true;
        try {
            masterEnabled.setSelected(config.enabled());
            profiles.clear();
            profiles.addAll(config.profiles());
            profileIndex = -1;
            ruleIndex = -1;
            refreshProfileList();
        } finally {
            updating = false;
        }
        selectProfile(profiles.isEmpty() ? -1 : 0);
        showError("");
        refreshSaveState();
    }

    /** Validates the form and saves it; returns whether it was saved. */
    boolean save() {
        try {
            RetryConfig config = currentConfig();
            RetryConfig stored = repository.load().retry();
            if (!stored.equals(loaded) && !stored.equals(config)) {
                int choice = ask.applyAsInt("The saved rules changed since you opened this view (project import, undo or clean-up)."
                        + " Saving replaces them with yours.", new String[]{"Save mine", "Use the saved rules", "Cancel"});
                if (choice == 1) {
                    load(stored);
                    return true;
                }
                if (choice != 0) return false;
            }
            repository.save(repository.load().withRetry(config));
            loaded = config;
            refreshSaveState();
            return true;
        } catch (IllegalArgumentException invalid) {
            tabs.setSelectedIndex(tryCommitRule() ? 1 : 0); // the tab holding the error
            showError(message(invalid));
        } catch (RuntimeException failed) {
            showError("The project store refused the change: " + message(failed) + " Save tries again.");
        }
        refreshSaveState();
        return false;
    }

    /** Commits the open editors and returns the configuration shown in the form. */
    RetryConfig currentConfig() {
        commitProfile();
        return new RetryConfig(masterEnabled.isSelected(), profiles);
    }

    /** Returns the profiles in the working copy (for tests). */
    List<RetryProfile> workingProfiles() {
        commitProfile();
        return List.copyOf(profiles);
    }

    /** Adds a preset to the selected profile (for tests and the preset button). */
    void addPreset(String name) {
        addPreset(RetryPresets.all().stream().filter(preset -> preset.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown preset " + name)));
    }

    private void addPreset(RetryPresets.Preset preset) {
        mutateRules(() -> {
            int at = ruleIndex < 0 ? rules.size() : ruleIndex + 1;
            rules.add(at, preset.create());
            return at;
        });
    }

    private JPopupMenu presetMenu() {
        JPopupMenu menu = new JPopupMenu();
        for (RetryPresets.Preset preset : RetryPresets.all()) {
            JMenuItem item = new JMenuItem(preset.name());
            item.setToolTipText(Tooltips.text(preset.description()));
            item.addActionListener(event -> addPreset(preset));
            menu.add(item);
        }
        return menu;
    }

    private void selectProfile(int index) {
        if (index == profileIndex && index >= 0) return;
        if (!tryCommit()) {
            updating = true;
            try {
                profileStrip.setSelectedIndex(profileIndex);
            } finally {
                updating = false;
            }
            return;
        }
        profileIndex = index;
        ruleUndo.clear(); // its rules belong to the profile left
        updating = true;
        try {
            profileStrip.setSelectedIndex(index);
            RetryProfile profile = index < 0 ? null : profiles.get(index);
            setProfileFormEnabled(profile != null);
            rules.clear();
            if (profile != null) {
                profileName.setText(profile.name());
                profileEnabled.setSelected(profile.enabled());
                tools.setValues(profile.toolTypes());
                scopeOnly.setSelected(profile.burpScopeOnly());
                hostPattern.setText(profile.hostPattern());
                pathPattern.setText(profile.pathPattern());
                methods.setValues(profile.methods());
                UnsavedChanges.show(maxRetries, profile.maxRetries());
                UnsavedChanges.show(baseDelay, profile.baseDelayMillis());
                UnsavedChanges.show(maxDelay, profile.maxDelayMillis());
                UnsavedChanges.show(multiplier, profile.backoffMultiplier());
                retryAfter.setSelected(profile.respectRetryAfter());
                UnsavedChanges.show(budget, profile.maxTotalWaitSeconds());
                cooldown.setSelected(profile.hostCooldown());
                rules.addAll(profile.rules());
            }
            ruleIndex = -1;
            ruleTableModel.fireTableDataChanged();
        } finally {
            updating = false;
        }
        selectRule(rules.isEmpty() ? -1 : 0);
    }

    private void selectRule(int index) {
        if (index == ruleIndex && index >= 0) return;
        if (!tryCommitRule()) {
            updating = true;
            try {
                if (ruleIndex >= 0) ruleTable.setRowSelectionInterval(ruleIndex, ruleIndex);
            } finally {
                updating = false;
            }
            return;
        }
        ruleIndex = index;
        updating = true;
        try {
            if (index >= 0 && ruleTable.getSelectedRow() != index) ruleTable.setRowSelectionInterval(index, index);
            if (index < 0) ruleTable.clearSelection();
            RetryRule rule = index < 0 ? null : rules.get(index);
            setEnabledDeep(ruleEditor, rule != null);
            ruleName.setText(rule == null ? "" : rule.name());
            ruleEnabled.setSelected(rule != null && rule.enabled());
            ruleAction.setSelected(rule == null ? RetryRule.Action.RETRY : rule.action());
            ownDelay.setSelected(rule != null && rule.delayMillis() != null);
            UnsavedChanges.show(ruleDelay, rule == null || rule.delayMillis() == null ? (Object) 1_000L : rule.delayMillis());
            ruleDelay.setEnabled(ownDelay.isSelected() && rule != null);
            ownMaxRetries.setSelected(rule != null && rule.maxRetries() != null);
            UnsavedChanges.show(ruleMaxRetries, rule == null || rule.maxRetries() == null ? (Object) 3 : rule.maxRetries());
            ruleMaxRetries.setEnabled(ownMaxRetries.isSelected() && rule != null);
            ruleHighlight.setSelectedItem(rule == null ? RetryRule.Highlight.NONE : rule.highlight());
            conditionGroups.setRows(rule == null ? List.of()
                    : rule.conditions().stream().map(ConditionDraft::of).toList());
        } finally {
            updating = false;
        }
        refreshExpression();
    }

    private boolean tryCommit() {
        try {
            commitProfile();
            showError("");
            return true;
        } catch (IllegalArgumentException exception) {
            showError(message(exception));
            return false;
        }
    }

    private boolean tryCommitRule() {
        try {
            commitRule();
            showError("");
            return true;
        } catch (IllegalArgumentException exception) {
            showError(message(exception));
            return false;
        }
    }

    private List<JSpinner> profileSpinners() {
        return List.of(maxRetries, baseDelay, maxDelay, multiplier, budget);
    }

    private void commitProfile() {
        commitRule();
        if (profileIndex < 0 || profileIndex >= profiles.size()) return;
        NumberField.commit(maxRetries, "Max retries");
        NumberField.commit(budget, "Max total wait (s)");
        NumberField.commit(baseDelay, "Base delay (ms)");
        NumberField.commit(maxDelay, "Max per wait (ms)");
        NumberField.commit(multiplier, "Multiplier");
        profiles.set(profileIndex, formProfile(rules));
        updating = true;
        try {
            refreshProfileList();
        } finally {
            updating = false;
        }
    }

    /** The selected profile as the form shows it, with {@code profileRules}; null when none is selected. */
    private RetryProfile formProfile(List<RetryRule> profileRules) {
        if (profileIndex < 0 || profileIndex >= profiles.size()) return null;
        RetryProfile current = profiles.get(profileIndex);
        return new RetryProfile(current.id(), profileName.getText(), profileEnabled.isSelected(),
                tools.getValues(),
                scopeOnly.isSelected(), hostPattern.getText(), pathPattern.getText(), methods.getValues(),
                profileRules, ((Number) maxRetries.getValue()).intValue(), ((Number) baseDelay.getValue()).longValue(),
                ((Number) maxDelay.getValue()).longValue(), ((Number) multiplier.getValue()).doubleValue(),
                retryAfter.isSelected(), ((Number) budget.getValue()).intValue(), cooldown.isSelected());
    }

    private void commitRule() {
        if (ruleIndex < 0 || ruleIndex >= rules.size()) return;
        NumberField.commit(ruleDelay, "Rule delay (ms)");
        NumberField.commit(ruleMaxRetries, "Rule max retries");
        rules.set(ruleIndex, formRule());
        ruleTableModel.fireTableRowsUpdated(ruleIndex, ruleIndex);
    }

    /** The selected rule as the form shows it (validated); null when none is selected. */
    private RetryRule formRule() {
        if (ruleIndex < 0 || ruleIndex >= rules.size()) return null;
        RetryRule current = rules.get(ruleIndex);
        return new RetryRule(current.id(), ruleName.getText(), ruleEnabled.isSelected(),
                ruleAction.getSelected(), conditions(conditionGroups.getRows()),
                ownDelay.isSelected() ? ((Number) ruleDelay.getValue()).longValue() : null,
                ownMaxRetries.isSelected() ? ((Number) ruleMaxRetries.getValue()).intValue() : null,
                (RetryRule.Highlight) ruleHighlight.getSelectedItem());
    }

    void clearAllProfiles() {
        mutateProfiles(() -> {
            profiles.clear();
            return -1;
        });
    }

    void clearAllRules() {
        mutateRules(() -> {
            rules.clear();
            return -1;
        });
    }

    void clearAllConditions() {
        conditionGroups.setRows(List.of());
        refreshExpression();
    }

    /** Validated conditions, in card order; the first incomplete one is named. */
    static List<RetryCondition> conditions(List<ConditionDraft> drafts) {
        List<RetryCondition> conditions = new ArrayList<>();
        for (int i = 0; i < drafts.size(); i++) {
            try {
                conditions.add(drafts.get(i).toCondition());
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Condition " + (i + 1) + " (group " + drafts.get(i).group() + "): "
                        + exception.getMessage());
            }
        }
        return conditions;
    }

    private void mutateProfiles(java.util.function.IntSupplier change) {
        if (!tryCommit()) return;
        int target = change.getAsInt();
        profileIndex = -1;
        ruleIndex = -1;
        updating = true;
        try {
            refreshProfileList();
        } finally {
            updating = false;
        }
        selectProfile(Math.min(target, profiles.size() - 1));
        refreshSaveState();
    }

    private void mutateRules(java.util.function.IntSupplier change) {
        if (profileIndex < 0 || !tryCommitRule()) return;
        List<RetryRule> before = List.copyOf(rules);
        int target = change.getAsInt();
        offerUndo(before);
        showRules(target);
    }

    /** Undo: refused while the open rule is invalid, and then offered again. */
    private void mutateRules(List<RetryRule> removedFrom, java.util.function.IntSupplier change) {
        if (tryCommitRule()) showRules(change.getAsInt());
        else offerUndo(removedFrom);
    }

    private void showRules(int target) {
        ruleIndex = -1;
        updating = true;
        try {
            ruleTableModel.fireTableDataChanged();
        } finally {
            updating = false;
        }
        selectRule(Math.min(target, rules.size() - 1));
        refreshSaveState();
    }

    /** Rules missing from the list now can be put back at their place; any other change forgets an older removal. */
    private void offerUndo(List<RetryRule> before) {
        java.util.Set<String> kept = new java.util.HashSet<>(rules.stream().map(RetryRule::id).toList());
        List<RetryRule> removed = before.stream().filter(rule -> !kept.contains(rule.id())).toList();
        ruleUndo.clear();
        if (removed.isEmpty()) return;
        ruleUndo.offer(ruleTable, "Deleted " + (removed.size() == 1 ? "rule \"" + removed.getFirst().name() + "\"" : removed.size() + " rules"),
                () -> mutateRules(before, () -> {
                    for (RetryRule rule : removed) rules.add(Math.min(before.indexOf(rule), rules.size()), rule);
                    return rules.indexOf(removed.getFirst());
                }));
    }

    private void runTest() {
        try {
            commitProfile();
            RetryMessage message = RetryMessage.parse(testResponse.getText(), testMethod.getText().strip(),
                    testPath.getText().strip());
            RetryRequestContext request = new RetryRequestContext((String) testTool.getSelectedItem(),
                    testMethod.getText().strip(), testHost.getText().strip(), testPath.getText().strip(),
                    testInScope.isSelected());
            String result = tester.explain(profiles, request, message);
            testResult.setText(masterEnabled.isSelected() ? result
                    : result + "\nNote: global retry is currently disabled, so nothing happens on live traffic.");
        } catch (IllegalArgumentException exception) {
            testResult.setText(message(exception));
        }
        testResult.revalidate();
    }

    // ── Refresh helpers ─────────────────────────────────────────────────────

    private void refreshProfileList() {
        profileStrip.setTabs(profiles.stream().map(profile -> new RecordTabs.Tab(profile.name(),
                profile.enabled() ? UiPalette.Tone.OK : UiPalette.Tone.MUTED,
                (profile.enabled() ? "" : "Disabled · ") + profile.scopeSummary())).toList());
        cards.show(body, profiles.isEmpty() ? EMPTY : EDITOR);
    }

    private void refreshExpression() {
        if (updating) return;
        try {
            expression.setText("Matches when: " + RetryRule.of("preview", RetryRule.Action.RETRY,
                    conditions(conditionGroups.getRows())).expression().replace("\n", " "));
        } catch (IllegalArgumentException exception) {
            expression.setText("Incomplete condition: " + message(exception));
        }
        expression.revalidate();
    }

    private void setProfileFormEnabled(boolean enabled) {
        for (JComponent component : List.<JComponent>of(profileName, profileEnabled, scopeOnly, hostPattern, pathPattern, methods,
                maxRetries, baseDelay, maxDelay, multiplier, retryAfter, budget, cooldown)) {
            component.setEnabled(enabled);
        }
        tools.setEnabled(enabled);
    }

    private static void setEnabledDeep(Container container, boolean enabled) {
        for (Component child : container.getComponents()) {
            child.setEnabled(enabled);
            if (child instanceof Container nested) setEnabledDeep(nested, enabled);
        }
    }

    private static String message(RuntimeException exception) {
        return exception.getMessage() == null ? "Check the retry settings." : exception.getMessage();
    }

    private static <T> int move(List<T> list, int index, int delta) {
        int target = index + delta;
        if (index < 0 || target < 0 || target >= list.size()) return index;
        T item = list.remove(index);
        list.add(target, item);
        return target;
    }

    /** Fields on one line (for example a value and its related limit). */
    private static JPanel inline(JComponent... parts) {
        JPanel row = new JPanel(new WrapLayout(FlowLayout.LEFT, 0, 0));
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) row.add(Box.createHorizontalStrut(parts[i] instanceof JLabel ? 14 : 6));
            row.add(parts[i]);
        }
        return row;
    }

    private static JScrollPane scrolled(JPanel content) {
        JPanel page = new WidthTrackingPanel();
        page.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        page.add(content, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(page);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    // ── Table models ────────────────────────────────────────────────────────

    private final class RuleTableModel extends AbstractTableModel {
        private final String[] columns = {"On", "Name", "Action", "Highlight", "Matches when"};

        @Override public int getRowCount() { return rules.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Class<?> getColumnClass(int column) { return column == 0 ? Boolean.class : String.class; }

        @Override
        public Object getValueAt(int row, int column) {
            RetryRule rule = rules.get(row);
            return switch (column) {
                case 0 -> rule.enabled();
                case 1 -> rule.name();
                case 2 -> EnumLabels.label(rule.action());
                case 3 -> rule.highlight() == RetryRule.Highlight.NONE ? "" : EnumLabels.label(rule.highlight());
                default -> rule.expression().replace("\n", " ");
            };
        }
    }

    /** Scroll page that follows the viewport width so wrapped guidance reflows. */
    private static final class WidthTrackingPanel extends JPanel implements Scrollable {
        private WidthTrackingPanel() { super(new BorderLayout()); }
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 16; }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(16, visible.height - 32);
        }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    /** Two-column label/field grid. */
    private static final class Form {
        private final JPanel panel = new JPanel(new GridBagLayout());
        private int row;

        void row(String label, JComponent field) {
            GridBagConstraints lc = new GridBagConstraints();
            lc.gridx = 0; lc.gridy = row; lc.anchor = GridBagConstraints.WEST; lc.insets = new Insets(3, 0, 3, 10);
            GridBagConstraints fc = new GridBagConstraints();
            fc.gridx = 1; fc.gridy = row; fc.anchor = GridBagConstraints.WEST; fc.weightx = 1;
            fc.fill = GridBagConstraints.HORIZONTAL; fc.insets = new Insets(3, 0, 3, 0);
            panel.add(new JLabel(label), lc);
            panel.add(field, fc);
            row++;
        }

        void span(JComponent field) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridx = 0; c.gridy = row; c.gridwidth = 2; c.anchor = GridBagConstraints.WEST; c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL; c.insets = new Insets(3, 0, 3, 0);
            panel.add(field, c);
            row++;
        }
    }
}
