package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthKeepAliveConfig;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.analysis.AuthFlowVariableMigrator;
import dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer;
import dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer.AuthInjectionSuggestion;
import dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer.AuthProviderFlowAnalysis;
import dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer.AuthProviderFlowIssue;
import dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer.Severity;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.session.SessionAction;
import dev.nquangit.corestra.session.SessionAuthenticationResult;
import dev.nquangit.corestra.ui.component.ActorAvatar;
import dev.nquangit.corestra.ui.component.AwsSigV4Form;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnabledToggle;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.http.csrf.CsrfFields;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.LiveTrafficPanel;
import dev.nquangit.corestra.ui.component.SwitchBox;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.util.UniqueLabels;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

final class AuthProvidersPanel extends JPanel implements AccessTabPanel {
    private final AccessUiController controller;
    private final javax.swing.JComponent tabActions;
    private final DefaultListModel<AuthProvider> listModel = new DefaultListModel<>();
    private final Map<String, ProviderCardRenderer.CardData> cardData = new HashMap<>();
    private final JList<AuthProvider> list;
    private final DefaultListModel<AuthProvider> archivedModel = new DefaultListModel<>();
    private final JList<AuthProvider> archivedList;
    private final JButton archivedToggle = StyledButton.ghost("");
    private final javax.swing.JScrollPane archivedCards;
    private final JPanel archivedSection = new JPanel(new BorderLayout());
    private boolean editingEnabled = true;

    AuthProvidersPanel(AccessUiController controller) {
        super(new BorderLayout(0, 4));
        this.controller = controller;
        list = cardList(listModel);
        archivedList = cardList(archivedModel);
        installHover();
        RowActions actions = RowActions.on(list)
                .add("Add provider", whenEditable(() -> openEditor(null)))
                .add("Create from flow…", whenEditable(this::createFromFlow))
                .add("New provider from template…", whenEditable(this::createFromTemplate))
                .edit(whenEditable(() -> selectedProvider().ifPresent(this::openEditor)))
                .item("Duplicate", whenEditable(() -> selectedProvider().ifPresent(this::duplicate))).group(MenuGroup.CREATE)
                .item("Archive", whenEditable(() -> selectedProvider().ifPresent(provider -> setArchived(provider, true))))
                .remove("Delete", whenEditable(() -> selectedProvider().ifPresent(this::deleteProvider)))
                .clearAll("auth providers", whenEditable(this::deleteAllProviders))
                .install();
        EnabledToggle.install(list, "Auth Provider", () -> editingEnabled, AuthenticationPanel.LOCKED,
                index -> index >= 0 && index < listModel.size() ? java.util.Optional.of(toggleRow(listModel.get(index)))
                        : java.util.Optional.empty(),
                (index, point) -> {
                    Rectangle cell = list.getCellBounds(index, index);
                    int fh = ActorAvatar.geometryFontHeight(list);
                    return ActorAvatar.switchHit(ProviderCardRenderer.toggleBounds(cell.width, cell.height, fh), fh, point);
                },
                this::refresh);
        tabActions = TabActions.of(actions.headerBar("Auth Providers"));
        add(EmptyHint.wrap(list, "No auth providers yet. A provider holds the shared login, refresh and injection.",
                EmptyHint.action("+ Add provider", whenEditable(() -> openEditor(null))),
                EmptyHint.action("Create from flow…", whenEditable(this::createFromFlow)),
                EmptyHint.action("From template…", whenEditable(this::createFromTemplate))), BorderLayout.CENTER);
        RowActions.on(archivedList)
                .edit(whenEditable(() -> selectedArchived().ifPresent(this::openEditor)))
                .item("Restore", whenEditable(() -> selectedArchived().ifPresent(provider -> setArchived(provider, false))))
                .remove("Delete", whenEditable(() -> selectedArchived().ifPresent(this::deleteProvider)))
                .install();
        archivedCards = new javax.swing.JScrollPane(archivedList) {
            @Override public java.awt.Dimension getPreferredSize() { // a row and a half: shows there is more to scroll
                return new java.awt.Dimension(10, archivedList.getFixedCellHeight() * (archivedModel.size() > 1 ? 3 : 2) / 2);
            }
        };
        archivedCards.setBorder(BorderFactory.createEmptyBorder());
        archivedCards.setVisible(false);
        archivedToggle.setHorizontalAlignment(javax.swing.SwingConstants.LEADING);
        archivedToggle.addActionListener(event -> {
            archivedCards.setVisible(!archivedCards.isVisible());
            prefWriter.accept(ARCHIVED_PREF, archivedCards.isVisible() ? "open" : "folded");
            updateArchivedSection();
        });
        archivedSection.add(archivedToggle, BorderLayout.NORTH);
        archivedSection.add(archivedCards, BorderLayout.CENTER);
        add(archivedSection, BorderLayout.SOUTH);
        refresh();
    }

    /** User preference: whether "Archived" is open (absent = folded). */
    static final String ARCHIVED_PREF = "corestra.authProviders.archived";
    private java.util.function.BiConsumer<String, String> prefWriter = (key, value) -> { };

    void usePreferences(java.util.function.Function<String, String> reader, java.util.function.BiConsumer<String, String> writer) {
        prefWriter = writer;
        archivedCards.setVisible("open".equals(reader.apply(ARCHIVED_PREF)));
        updateArchivedSection();
    }

    private JList<AuthProvider> cardList(DefaultListModel<AuthProvider> model) {
        JList<AuthProvider> cards = new JList<>(model) {
            @Override public String getToolTipText(MouseEvent event) {
                return dev.nquangit.corestra.ui.component.PaintedHints.inList(this, event.getPoint());
            }
        };
        cards.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
        cards.setLayoutOrientation(JList.HORIZONTAL_WRAP);
        cards.setVisibleRowCount(-1);
        updateCellSize(cards);
        cards.addPropertyChangeListener("font", event -> updateCellSize(cards));
        cards.setCellRenderer(new ProviderCardRenderer(provider -> cardData.get(provider.id())));
        cards.setToolTipText("");
        return cards;
    }

    private void updateArchivedSection() {
        archivedSection.setVisible(!archivedModel.isEmpty());
        archivedToggle.setText((archivedCards.isVisible() ? "▾" : "▸") + " Archived (" + archivedModel.size() + ")");
        revalidate();
        repaint();
    }

    private java.util.Optional<AuthProvider> selectedArchived() {
        return java.util.Optional.ofNullable(archivedList.getSelectedValue());
    }

    private void setArchived(AuthProvider provider, boolean archived) {
        try {
            controller.setAuthProviderArchived(provider.id(), archived);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), archived ? "Cannot archive Auth Provider"
                    : "Cannot restore Auth Provider", JOptionPane.ERROR_MESSAGE);
            return;
        }
        refresh();
        Toast.success(this, archived
                ? "Archived '" + provider.name() + "' with its Auth Profiles and sessions. Restore it under Archived below."
                : "Restored '" + provider.name() + "'. Profiles archived on their own stay archived.");
    }

    private static void updateCellSize(JList<?> list) {
        int fh = list.getFontMetrics(list.getFont()).getHeight();
        list.setFixedCellWidth(fh * 22);
        list.setFixedCellHeight(Math.round(fh * 8.5f));
    }

    private Runnable whenEditable(Runnable action) {
        return () -> {
            if (editingEnabled) {
                action.run();
            } else {
                Toast.show(list, AuthenticationPanel.LOCKED);
            }
        };
    }

    private EnabledToggle.Row toggleRow(AuthProvider provider) {
        return EnabledToggle.row(provider.name(), provider.enabled(), () -> disableConsequences(controller, provider.id()),
                enabled -> saveEnabled(controller, provider, enabled));
    }

    static List<String> disableConsequences(AccessUiController controller, String providerId) {
        return DisableConsequences.provider(providerId, controller.authProfiles(), controller::linkedSessionNames);
    }

    /** Saves {@code provider} with only Enabled changed; enabling is refused while its Flow Contract has errors (as the drawer). */
    static AuthProvider saveEnabled(AccessUiController controller, AuthProvider listed, boolean enabled) {
        AuthProvider provider = controller.authProvider(listed.id()).orElse(listed); // the card may show an older record
        if (enabled && new AuthProviderFlowAnalyzer().analyze(provider, controller.flows()).hasErrors()) {
            throw new IllegalStateException("its Flow Contract has blocking errors (open it, see Contract)");
        }
        return controller.saveAuthProvider(provider.id(), AuthProviderFormModel.from(provider).withEnabled(enabled));
    }

    private void openEditor(AuthProvider existing) {
        openEditor(list, controller, existing, existing == null ? null : AuthProviderFormModel.from(existing), this::refresh);
    }

    private void createFromFlow() {
        List<FlowDefinition> flows = controller.flows();
        Map<String, String> labels = flowLabels(flows);
        List<ChooserPopup.Option> options = flows.stream().map(flow -> new ChooserPopup.Option(labels.get(flow.id()),
                "", false, false, (Runnable) () -> openEditor(list, controller, null,
                AuthProviderEditor.loginFlowModel(flow), this::refresh))).toList();
        if (options.isEmpty()) {
            Toast.info(list, "No Flowise flows yet: record the login as a flow first.");
            return;
        }
        ChooserPopup.show(list, "Create Auth Provider from flow", "The flow becomes the login flow", options);
    }

    private void createFromTemplate() {
        if (!controller.canAddFlows()) {
            Toast.info(list, "Templates need Flowise, which is not available here.");
            return;
        }
        AuthProviderTemplateDialog.show(list, controller.urlFetcher()).ifPresent(result -> {
            AuthProvider saved;
            try {
                saved = saveTemplate(controller, result);
            } catch (IllegalArgumentException | IllegalStateException exception) {
                MessageDialogs.showMessageDialog(this, exception.getMessage(), "Cannot create Auth Provider", JOptionPane.ERROR_MESSAGE);
                return;
            }
            refresh();
            select(saved.id());
            openEditor(saved);
        });
    }

    /** Adds the template's flows to Flowise, then saves its provider (a new id); logs what was created. */
    static AuthProvider saveTemplate(AccessUiController controller, dev.nquangit.corestra.auth.template.OAuthTemplates.Result result) {
        controller.addFlows(result.flows());
        AuthProvider saved = controller.saveAuthProvider("", AuthProviderFormModel.from(result.provider()));
        dev.nquangit.corestra.diagnostics.CorestraLog.info(dev.nquangit.corestra.diagnostics.CorestraLog.Area.AUTH,
                "Auth Providers", "Created Auth Provider '" + saved.name() + "' from a template with "
                        + result.flows().size() + " Flowise flow(s)", dev.nquangit.corestra.diagnostics.CorestraLog.details(
                        "Flows", String.join(", ", result.flows().stream().map(FlowDefinition::name).toList()),
                        "Description", saved.description()));
        return saved;
    }

    private void duplicate(AuthProvider provider) {
        try {
            AuthProvider copy = controller.duplicateAuthProvider(provider.id());
            refresh();
            select(copy.id());
            openEditor(copy);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(), "Cannot duplicate Auth Provider",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Opens the Auth Provider drawer ({@code initial} null = blank form). Changes are saved when it closes or on the
     * save hotkey; a new provider that is closed without changes is not created.
     */
    static Drawer.Handle openEditor(Component anchor, AccessUiController controller,
                                    AuthProvider existing, AuthProviderFormModel initial, Runnable onSaved) {
        AuthProviderFormPanel form = new AuthProviderFormPanel(initial, controller.flows(),
                controller.canUpdateFlows() ? controller::updateFlow : null);
        String[] savedId = {existing == null ? "" : existing.id()};
        // Compared with the form as opened, so closing an untouched new provider creates nothing.
        RecordBase<AuthProvider> base = new RecordBase<>("Auth Provider", AuthProvider.class,
                provider -> controller.authProvider(provider.id()), existing, snapshot(form, savedId[0]));
        RecordDrawer[] drawer = new RecordDrawer[1];
        drawer[0] = new RecordDrawer(controller, () -> {
            AuthProvider now = snapshot(form, savedId[0]);
            return now == null || !now.equals(base.loaded());
        }, anyway -> {
            try {
                AuthProviderFlowAnalysis analysis = form.analysis();
                if (analysis.hasErrors()) {
                    form.showContract();
                    return "the Flow Contract has blocking errors (see Contract)";
                }
                AuthProvider merged = base.merge(form.toModel().toAuthProvider(savedId[0].isEmpty() ? "new" : savedId[0]), anyway);
                if (base.deleted()) savedId[0] = ""; // the user chose to save it as new
                AuthProvider saved = controller.saveAuthProvider(savedId[0], AuthProviderFormModel.from(merged));
                savedId[0] = saved.id();
                base.saved(saved, snapshot(form, saved.id()));
                form.saved(saved.id(), controller);
                if (onSaved != null) onSaved.run();
                return null;
            } catch (IllegalArgumentException | IllegalStateException exception) {
                return exception.getMessage();
            }
        }, form::setLocked).reloading(base, () -> controller.authProvider(savedId[0]).ifPresent(provider -> openEditor(anchor,
                controller, provider, AuthProviderFormModel.from(provider), onSaved)
                .select(RecordDrawer.shownSection(form.sections()))));
        form.testLogin(controller, savedId, () -> drawer[0].saveIfChanged(form.header()));
        form.checkWhoami(controller, savedId, () -> drawer[0].saveIfChanged(form.header()));
        EnabledToggle.confirmUntick(form.enabled, () -> savedId[0].isEmpty() || !base.stored().enabled() ? null
                : EnabledToggle.disableMessage("Auth Provider", base.stored().name(), disableConsequences(controller, savedId[0])));
        int iconSize = Math.round(anchor.getFontMetrics(anchor.getFont()).getHeight() * 1.5f);
        Drawer.Spec spec = new Drawer.Spec(existing == null ? "New Auth Provider" : existing.name()).key("access.authProvider")
                .icon(existing == null ? null : ProviderCardRenderer.kindIcon(existing, iconSize))
                .header(form.header(), drawer[0].statePill())
                .sections(form.sections())
                .footerText(RecordDrawer.footer())
                .width(0.72, 560, 1200);
        Drawer.Handle[] handle = new Drawer.Handle[1];
        if (existing == null) {
            JButton create = StyledButton.primary("Create");
            create.setToolTipText("Create this Auth Provider and close");
            create.addActionListener(event -> {
                if (savedId[0].isEmpty() && !drawer[0].saveNow(create, true)) return;
                if (handle[0] != null) handle[0].close();
            });
            spec.footerButtons(create);
        }
        handle[0] = drawer[0].open(anchor, spec, form.pages(), null);
        form.setHandle(handle[0]);
        return handle[0];
    }

    /** The provider the form describes, or null while it is invalid. */
    private static AuthProvider snapshot(AuthProviderFormPanel form, String id) {
        try {
            return form.toModel().toAuthProvider(id.isEmpty() ? "new" : id);
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            return null;
        }
    }

    private void deleteProvider(AuthProvider provider) {
        if (!MessageDialogs.confirm(this, AuthProfilesPanel.deleteMessage(provider.name(), "Its rules and settings go; its flows stay in Flowise.",
                        DisableConsequences.provider(provider.id(), controller.authProfiles(), controller::linkedSessionNames, true)),
                "Delete Auth Provider", "Delete provider", "Keep")) return;
        try {
            controller.deleteAuthProvider(provider.id());
            refresh();
        } catch (IllegalArgumentException | IllegalStateException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(),
                    "Cannot delete Auth Provider", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Clear all: the providers in use; archived ones were set aside to keep and may be folded out of sight. */
    void deleteAllProviders() {
        BulkDelete.each(this, "Cannot delete Auth Provider", controller.activeAuthProviders(), AuthProvider::name,
                provider -> controller.deleteAuthProvider(provider.id()));
        refresh();
    }

    private java.util.Optional<AuthProvider> selectedProvider() {
        return java.util.Optional.ofNullable(list.getSelectedValue());
    }

    @Override
    public javax.swing.JComponent tabActions() {
        return tabActions;
    }

    @Override
    public void refreshUi() {
        refresh();
    }

    void setEditingEnabled(boolean enabled) {
        editingEnabled = enabled;
        list.setEnabled(enabled); // greyed while locked; actions explain why they are ignored
        archivedList.setEnabled(enabled);
    }

    private void refresh() {
        String selected = selectedProvider().map(AuthProvider::id).orElse("");
        list.putClientProperty(ProviderCardRenderer.HOVER_KEY, null);
        listModel.clear();
        archivedModel.clear();
        cardData.clear();
        AuthProfilesPanel.assignAvatarColours(controller.authProfiles());
        List<FlowDefinition> flows = controller.flows();
        Map<String, String> flowLabels = flowLabels(flows);
        AuthProviderFlowAnalyzer analyzer = new AuthProviderFlowAnalyzer();
        List<AuthProfile> profiles = controller.authProfiles();
        List<AuthProvider> providers = controller.authProviders();
        List<String> providerLabels = UniqueLabels.of(providers.stream().map(AuthProvider::name).toList());
        for (int index = 0; index < providers.size(); index++) {
            AuthProvider provider = providers.get(index);
            cardData.put(provider.id(), new ProviderCardRenderer.CardData(providerLabels.get(index),
                    health(analyzer, provider, flows),
                    flowLabel(flowLabels, provider.loginFlowId()),
                    flowLabel(flowLabels, provider.refreshFlowId()),
                    flowLabel(flowLabels, provider.validateFlowId()),
                    flowLabel(flowLabels, provider.keepAlive().flowId()),
                    provider.injectionRules().size(), provider.successRules().size(), provider.failureRules().size(),
                    profiles.stream().filter(profile -> !profile.anonymous())
                            .filter(profile -> provider.id().equals(profile.providerId()) && !profile.archived()).toList()));
            (provider.archived() ? archivedModel : listModel).addElement(provider);
        }
        updateArchivedSection();
        if (!selected.isEmpty()) select(selected);
    }

    private void select(String id) {
        for (int index = 0; index < listModel.size(); index++) {
            if (listModel.get(index).id().equals(id)) {
                list.setSelectedIndex(index);
                list.ensureIndexIsVisible(index);
                return;
            }
        }
    }

    private void installHover() {
        MouseMotionAdapter motion = new MouseMotionAdapter() {
            @Override public void mouseMoved(MouseEvent event) {
                int index = list.locationToIndex(event.getPoint());
                Rectangle cell = index < 0 ? null : list.getCellBounds(index, index);
                setHover(cell != null && cell.contains(event.getPoint()) ? index : -1);
            }
        };
        list.addMouseMotionListener(motion);
        list.addMouseListener(new MouseAdapter() {
            @Override public void mouseExited(MouseEvent event) { setHover(-1); }
        });
    }

    private void setHover(int index) {
        Object old = list.getClientProperty(ProviderCardRenderer.HOVER_KEY);
        if (Objects.equals(old, index < 0 ? null : index)) return;
        list.putClientProperty(ProviderCardRenderer.HOVER_KEY, index < 0 ? null : index);
        if (old instanceof Integer previous && previous >= 0 && previous < listModel.size()) {
            list.repaint(list.getCellBounds(previous, previous));
        }
        if (index >= 0) list.repaint(list.getCellBounds(index, index));
    }

    /** Contract status of a stored provider (the analysis is pure: it reads flows, never sends). */
    record Health(String text, UiPalette.Tone tone, String detail) { // detail = what the pill's hint lists
        @Override
        public String toString() {
            return text;
        }
    }

    static Health health(AuthProviderFlowAnalyzer analyzer, AuthProvider provider, List<FlowDefinition> flows) {
        try {
            return health(analyzer.analyze(provider, flows));
        } catch (IllegalArgumentException invalid) {
            return new Health("invalid", UiPalette.Tone.BAD, invalid.getMessage());
        }
    }

    static Health health(AuthProviderFlowAnalysis analysis) {
        long errors = analysis.issues().stream().filter(issue -> issue.severity() == Severity.ERROR).count();
        long warnings = analysis.issues().size() - errors;
        String detail = analysis.issues().stream()
                .sorted(java.util.Comparator.comparing(issue -> issue.severity() != Severity.ERROR)) // errors first
                .map(issue -> (issue.severity() == Severity.ERROR ? "Error: " : "Warning: ") + issue.title())
                .distinct().collect(java.util.stream.Collectors.joining("\n"));
        if (errors > 0) return new Health(errors + (errors == 1 ? " error" : " errors"), UiPalette.Tone.BAD, detail);
        if (warnings > 0) return new Health(warnings + (warnings == 1 ? " warning" : " warnings"), UiPalette.Tone.WARN, detail);
        return new Health("contract OK", UiPalette.Tone.OK, "");
    }

    private static String flowLabel(Map<String, String> flowLabels, String flowId) {
        String normalized = flowId == null ? "" : flowId.strip();
        return normalized.isBlank() ? "" : flowLabels.getOrDefault(normalized, "Missing flow");
    }

    /** Flow id to display name; duplicate names get a position suffix, never the id. */
    static Map<String, String> flowLabels(List<FlowDefinition> flows) {
        List<FlowDefinition> safe = flows == null ? List.of() : flows;
        List<String> labels = UniqueLabels.of(safe.stream().map(dev.nquangit.corestra.flow.FlowGroups::displayName).toList());
        HashMap<String, String> byId = new HashMap<>();
        for (int index = 0; index < safe.size(); index++) {
            byId.put(safe.get(index).id(), labels.get(index));
        }
        return byId;
    }

    /** The drawer's content: one page per nav section, plus the header controls. */
    static final class AuthProviderFormPanel extends JPanel {
        private final JTextField name = new JTextField(28);
        private final JTextField description = new JTextField(28);
        final JCheckBox enabled = new dev.nquangit.corestra.ui.component.SwitchBox("Enabled", true);
        private final JComboBox<FlowOption> loginFlow = new JComboBox<>();
        private final JComboBox<FlowOption> refreshFlow = new JComboBox<>();
        private final JComboBox<FlowOption> validateFlow = new JComboBox<>();
        private final JComboBox<FlowOption> keepAliveFlow = new JComboBox<>();
        private final JComboBox<FlowOption> keepAliveFlowAgain;
        private final JComboBox<AuthFallbackPolicy> fallbackPolicy = EnumLabels.combo(AuthFallbackPolicy.values());
        private final JComboBox<AuthRetryPolicy> targetRetryPolicy = EnumLabels.combo(AuthRetryPolicy.values());
        private final JSpinner stateTtlSeconds = new JSpinner(new SpinnerNumberModel(
                AuthProvider.DEFAULT_STATE_TTL_SECONDS, 0L, AuthProvider.MAX_STATE_TTL_SECONDS, 30L));
        private boolean contractBroken;
        private final JTextArea contractSummary = new JTextArea(8, 60) {
            /** Read at paint time, so the red follows a theme switch. */
            @Override public Color getForeground() {
                return contractBroken ? UiPalette.Tone.BAD.foreground() : super.getForeground();
            }
        };
        private final StatusPill contractPill = new StatusPill("contract OK", UiPalette.Tone.OK);
        private final List<FlowDefinition> flows;
        private final Consumer<FlowDefinition> flowUpdater;
        private final AuthProviderFlowAnalyzer analyzer = new AuthProviderFlowAnalyzer();
        private final AuthFlowVariableMigrator migrator = new AuthFlowVariableMigrator();
        private final InjectionRulesTablePanel injectionRules;
        private final AuthOutcomeRulesTable successRules;
        private final AuthOutcomeRulesTable failureRules;
        private final AuthOutcomeRulesTable keepAliveSuccessRules;
        private final AuthOutcomeRulesTable keepAliveExpiredRules;
        private final LiveExtractRulesTable liveExtractRules;
        private final SwitchBox csrfOn = new SwitchBox("Keep CSRF tokens fresh");
        private final ChipField csrfNames = ChipField.free("field or header name");
        private final JComponent noFailureRule = buildNoFailureRule();
        private final LiveTrafficPanel liveTraffic = new LiveTrafficPanel(this::refreshAnalysis);
        private final JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        private final JComboBox<ProfileOption> testProfile = new JComboBox<>();
        private final JButton testLogin = StyledButton.neutral("▶ Test login as…");
        private final JTextField whoamiTarget = new JTextField(28);
        private final JTextArea whoamiRequest = new JTextArea(6, 60);
        private final AuthOutcomeRulesTable whoamiRules;
        private final JComboBox<ProfileOption> whoamiProfile = new JComboBox<>();
        private final JButton checkNow = StyledButton.neutral("▶ Check now");
        private final StatusPill whoamiPill = new StatusPill("not checked", UiPalette.Tone.MUTED);
        private final JTextArea whoamiBody = new JTextArea(6, 60);
        private final JButton more = StyledButton.icon("⋯", "More");
        private final JButton normalize = StyledButton.neutral("Fix auth.* extractor names");
        private final List<JComponent> pages = new ArrayList<>();
        private List<Drawer.Section> sections = List.of();
        private Drawer.Handle handle;
        private AuthRetryPolicy lastRetryOn;
        private boolean locked;

        AuthProviderFormPanel(AuthProviderFormModel model, List<FlowDefinition> flows) {
            this(model, flows, null);
        }

        AuthProviderFormPanel(
                AuthProviderFormModel model,
                List<FlowDefinition> flows,
                Consumer<FlowDefinition> flowUpdater) {
            super(new BorderLayout());
            this.flows = new ArrayList<>(flows == null ? List.of() : flows);
            this.flowUpdater = flowUpdater;
            AuthProviderFormModel initial = model == null
                    ? new AuthProviderFormModel(
                    "New Auth Provider",
                    "",
                    true,
                    "",
                    "",
                    "",
                    AuthFallbackPolicy.LOGIN_ONLY,
                    AuthRetryPolicy.NO_RETRY,
                    AuthProvider.DEFAULT_STATE_TTL_SECONDS,
                    List.of(),
                    List.of(),
                    List.of())
                    : model;
            populateFlowChoices(this.flows, initial.loginFlowId(), initial.refreshFlowId(), initial.validateFlowId());
            addFlowChoices(keepAliveFlow, this.flows, initial.keepAlive().flowId());
            keepAliveFlowAgain = new JComboBox<>(keepAliveFlow.getModel());
            name.setText(initial.name());
            description.setText(initial.description());
            enabled.setSelected(initial.enabled());
            selectFlow(loginFlow, initial.loginFlowId());
            selectFlow(refreshFlow, initial.refreshFlowId());
            selectFlow(validateFlow, initial.validateFlowId());
            selectFlow(keepAliveFlow, initial.keepAlive().flowId());
            fallbackPolicy.setSelectedItem(initial.fallbackPolicy());
            targetRetryPolicy.setSelectedItem(initial.targetRetryPolicy());
            stateTtlSeconds.setValue(initial.stateTtlSeconds());
            lastRetryOn = initial.targetRetryPolicy() != AuthRetryPolicy.NO_RETRY ? initial.targetRetryPolicy() : null;
            injectionRules = new InjectionRulesTablePanel(initial.injectionRules());
            successRules = new AuthOutcomeRulesTable("Success Rules", initial.successRules(), true);
            failureRules = new AuthOutcomeRulesTable("Failure Rules", initial.failureRules(), false, true)
                    .caption("Session lost when any card matches · all conditions in a card must match");
            keepAliveSuccessRules = new AuthOutcomeRulesTable("Keep-alive Success", initial.keepAlive().successRules(), true)
                    .caption("Keep-alive succeeded when any card matches");
            keepAliveExpiredRules = new AuthOutcomeRulesTable("Session Expired", initial.keepAlive().expiredRules(), false)
                    .caption("Session expired when any card matches (checked first; permits re-authentication)");
            liveExtractRules = new LiveExtractRulesTable(initial.liveExtractRules());
            csrfOn.setSelected(initial.csrf().enabled());
            csrfNames.setValues(initial.csrf().names());
            whoamiRules = new AuthOutcomeRulesTable("Whoami succeeded", initial.whoami() == null ? List.of()
                    : initial.whoami().successRules(), true).caption("Good when any card matches · no card = any 2xx status");
            whoamiTarget.setText(WhoamiRequestText.target(initial.whoami() == null ? null : initial.whoami().request()));
            whoamiRequest.setText(WhoamiRequestText.raw(initial.whoami() == null ? null : initial.whoami().request()));
            liveTraffic.load(initial.targetRetryPolicy() != AuthRetryPolicy.NO_RETRY, initial.liveResend());
            liveTraffic.setModeNote("Off sets Target retry to No retry, which Access Testing and Race runs also use.");

            buildHeader();
            buildSections();
            installAnalysisListeners();
            refreshAnalysis();
        }

        AuthProviderFormModel toModel() {
            return new AuthProviderFormModel(
                    name.getText(),
                    description.getText(),
                    enabled.isSelected(),
                    selectedFlowId(loginFlow),
                    selectedFlowId(refreshFlow),
                    selectedFlowId(validateFlow),
                    selectedFallbackPolicy(),
                    selectedRetryPolicy(),
                    AccessUi.number(stateTtlSeconds, "State TTL").longValue(),
                    injectionRules.rules(),
                    successRules.successRules(),
                    failureRules.failureRules(), keepAliveConfig(), liveExtractRules.rules(), liveTraffic.policy(),
                    whoamiCheck()).withCsrf(new CsrfFields(csrfOn.isSelected(), csrfNames.getValues()));
        }

        private JComponent buildCsrf() {
            JButton common = StyledButton.neutral("Add common names");
            common.addActionListener(event -> csrfNames.setValues(java.util.stream.Stream.concat(csrfNames.getValues().stream(),
                    CsrfFields.COMMON.stream()).distinct().toList()));
            return Section.stack(csrfOn,
                    new WrappedText("Corestra reads tokens from the pages, headers and JSON this user's session receives (and the XSRF-TOKEN and csrftoken "
                            + "cookies), and puts one into requests that already have one of these fields (query, form, JSON, multipart, "
                            + "header). The CSRF cookie of the token's page goes with it. A received token that was not sent yet stays, "
                            + "and a browser's request keeps any token this session received. Otherwise the form that posts to the same "
                            + "path comes first, then the newest."),
                    Section.of("Token fields", "One list for the whole app.", csrfNames),
                    buttonRow(common),
                    new WrappedText("Corestra never requests a page by itself: first open the page, or run the step that brings the token, with the "
                            + "same user's session. Without a known token the field goes out as written, and the Log (live traffic, Manual Testing) says so; a row "
                            + "or a replay says so when it is refused. Any other value "
                            + "in these fields is replaced, Intruder and Scanner payloads included. To send your own (a wrong or another "
                            + "user's token), add the request header " + dev.nquangit.corestra.session.SessionCsrf.KEEP_HEADER + ": keep; an "
                            + "empty value always stays. Works in live traffic, Manual Testing, Access Testing and Shadow replay (in the last two "
                            + "only a field that still has the captured value is replaced), not in Flowise or Auto Trigger steps."));
        }

        /** The whoami check the page describes, or null when its request is empty. */
        private dev.nquangit.corestra.auth.AuthWhoami whoamiCheck() {
            dev.nquangit.corestra.flow.StoredRequestTemplate request = WhoamiRequestText.parse(whoamiTarget.getText(), whoamiRequest.getText());
            return request == null ? null : new dev.nquangit.corestra.auth.AuthWhoami(request, whoamiRules.successRules());
        }

        private JComponent buildWhoami() {
            whoamiRequest.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, whoamiRequest.getFont().getSize()));
            whoamiRequest.setToolTipText(Tooltips.text("Raw request, e.g. GET /api/me HTTP/1.1 then headers. Sent as the actor: "
                    + "this provider's injection and the actor's Auth State are applied; {{auth.*}} and {{credentials.*}} work. "
                    + "Empty = no whoami (the Access actor check runs the validate flow)."));
            whoamiTarget.setToolTipText("https://host[:port]; empty = the URL in the request line or the Host header");
            whoamiRequest.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { refreshBadges(); }
                @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { refreshBadges(); }
                @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { }
            });
            whoamiBody.setEditable(false);
            whoamiBody.setLineWrap(true);
            whoamiBody.setFont(whoamiRequest.getFont());
            JPanel top = new JPanel(new BorderLayout(0, 6));
            top.add(Section.stack(Section.of("Whoami request", "Proves an actor's session works. The Access pre-run actor "
                    + "check sends it (instead of the validate flow) and logs in again once when it fails.",
                    RecordDrawer.form("Target", whoamiTarget))), BorderLayout.NORTH);
            JScrollPane requestScroll = new JScrollPane(whoamiRequest);
            top.add(requestScroll, BorderLayout.CENTER);
            JPanel check = new JPanel(new BorderLayout(0, 4));
            JPanel checkRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            checkRow.add(checkNow);
            checkRow.add(new JLabel("as"));
            checkRow.add(whoamiProfile);
            checkRow.add(whoamiPill);
            check.add(checkRow, BorderLayout.NORTH);
            check.add(new JScrollPane(whoamiBody), BorderLayout.CENTER);
            javax.swing.JSplitPane split = new javax.swing.JSplitPane(javax.swing.JSplitPane.VERTICAL_SPLIT,
                    whoamiRules, check);
            split.setResizeWeight(0.5);
            split.setBorder(BorderFactory.createEmptyBorder());
            JPanel page = new JPanel(new BorderLayout(0, 8));
            page.add(top, BorderLayout.NORTH);
            page.add(split, BorderLayout.CENTER);
            return page;
        }

        /** Wires "▶ Check now": saves first, then logs the chosen Auth Profile in and sends the whoami request off the EDT. */
        void checkWhoami(AccessUiController controller, String[] savedId, java.util.function.BooleanSupplier save) {
            checkNow.addActionListener(event -> {
                if (!(whoamiProfile.getSelectedItem() instanceof ProfileOption option)) return;
                if (!controller.canCheckWhoami()) {
                    Toast.warn(checkNow, "Whoami checks are not available here");
                    return;
                }
                if (whoamiRequest.getText().isBlank()) {
                    Toast.warn(checkNow, "Enter the whoami request first");
                    return;
                }
                if (!save.getAsBoolean()) return;
                AuthProvider provider = controller.authProvider(savedId[0]).orElse(null);
                if (provider == null) return;
                checkNow.setEnabled(false);
                whoamiPill.setText("checking…");
                whoamiPill.setTone(UiPalette.Tone.INFO);
                new SwingWorker<dev.nquangit.corestra.access.runner.SingleAccessTestRunner.WhoamiResult, Void>() {
                    @Override
                    protected dev.nquangit.corestra.access.runner.SingleAccessTestRunner.WhoamiResult doInBackground() {
                        return controller.checkWhoami(option.id(), provider);
                    }

                    @Override
                    protected void done() {
                        checkNow.setEnabled(!locked);
                        dev.nquangit.corestra.access.runner.SingleAccessTestRunner.WhoamiResult result;
                        try {
                            result = get();
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            return;
                        } catch (java.util.concurrent.ExecutionException exception) {
                            Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                            result = new dev.nquangit.corestra.access.runner.SingleAccessTestRunner.WhoamiResult(
                                    false, 0, "check failed: " + cause.getMessage(), "");
                        }
                        whoamiPill.setText(ChooserPopup.clip(result.ok() ? "OK · " + result.reason() : result.reason(), 80));
                        whoamiPill.setTone(result.ok() ? UiPalette.Tone.OK : UiPalette.Tone.BAD);
                        whoamiBody.setText(result.bodySnippet());
                        whoamiBody.setCaretPosition(0);
                        CorestraLog.report(result.ok() ? CorestraLog.Level.INFO : CorestraLog.Level.WARN, CorestraLog.Area.AUTH,
                                "Auth Provider", "Whoami as " + option.label() + " (" + provider.name() + "): "
                                        + (result.ok() ? "OK, " : "failed, ") + result.reason(),
                                CorestraLog.details("Body", result.bodySnippet()));
                    }
                }.execute();
            });
        }

        List<Drawer.Section> sections() {
            return sections;
        }

        /** The section pages (save hotkey targets). */
        List<JComponent> pages() {
            return pages;
        }

        JComponent header() {
            return header;
        }

        void setHandle(Drawer.Handle handle) {
            this.handle = handle;
        }

        void showContract() {
            refreshAnalysis();
            if (handle != null) handle.select("Contract");
        }

        /** After a save: later saves update this provider, and Test login lists its users. */
        void saved(String providerId, AccessUiController controller) {
            fillTestProfiles(controller, providerId);
        }

        void setLocked(boolean value) {
            locked = value;
            for (JComponent page : pages) setTreeEnabled(page, !value);
            enabled.setEnabled(!value);
            liveTraffic.setEditable(!value);
            for (AuthOutcomeRulesTable rules : List.of(successRules, failureRules, keepAliveSuccessRules, keepAliveExpiredRules, whoamiRules)) {
                rules.setEnabled(!value);
            }
            normalize.setEnabled(!value && flowUpdater != null);
        }

        private static void setTreeEnabled(Component root, boolean value) {
            if (root instanceof AuthOutcomeRulesTable || root instanceof LiveTrafficPanel) return; // their own state
            root.setEnabled(value);
            if (root instanceof java.awt.Container container) {
                for (Component child : container.getComponents()) setTreeEnabled(child, value);
            }
        }

        /** Wires "▶ Test login as…": saves first, then runs the login flow for the chosen Auth Profile off the EDT. */
        void testLogin(AccessUiController controller, String[] savedId, java.util.function.BooleanSupplier save) {
            fillTestProfiles(controller, savedId[0]);
            testLogin.addActionListener(event -> {
                if (!(testProfile.getSelectedItem() instanceof ProfileOption option)) return;
                AccessUiController.SessionActions actions = controller.sessionActions().orElse(null);
                if (actions == null) {
                    Toast.warn(testLogin, "Auth actions are not available yet");
                    return;
                }
                if (!save.getAsBoolean()) return;
                testLogin.setEnabled(false);
                CorestraLog.info(CorestraLog.Area.AUTH, "Auth Provider", "Test login as " + option.label() + " started", null);
                new SwingWorker<SessionAuthenticationResult, Void>() {
                    @Override
                    protected SessionAuthenticationResult doInBackground() {
                        return actions.run(option.id(), SessionAction.LOGIN);
                    }

                    @Override
                    protected void done() {
                        testLogin.setEnabled(!locked);
                        String text;
                        boolean ok = false;
                        try {
                            SessionAuthenticationResult result = get();
                            ok = result.outcome() == SessionAuthenticationResult.Outcome.SUCCEEDED;
                            text = "Test login as " + option.label() + ": "
                                    + dev.nquangit.corestra.ui.session.SessionActionMenu.describe(SessionAction.LOGIN, result);
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            text = "Test login as " + option.label() + " was interrupted";
                        } catch (java.util.concurrent.ExecutionException exception) {
                            Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                            text = "Test login as " + option.label() + " failed: " + cause.getMessage();
                        }
                        CorestraLog.report(ok ? CorestraLog.Level.INFO : CorestraLog.Level.WARN, CorestraLog.Area.AUTH,
                                "Auth Provider", text, null);
                        if (ok) Toast.success(testLogin, ChooserPopup.clip(text, 140));
                        else Toast.error(testLogin, ChooserPopup.clip(text, 140) + " (details in Log)");
                    }
                }.execute();
            });
        }

        private void fillTestProfiles(AccessUiController controller, String providerId) {
            Object previous = testProfile.getSelectedItem();
            testProfile.removeAllItems();
            List<AuthProfile> users = providerId == null || providerId.isBlank() ? List.of()
                    : controller.authProfiles().stream().filter(p -> providerId.equals(p.providerId())).toList();
            List<String> labels = UniqueLabels.of(users.stream().map(AuthProfile::label).toList());
            for (int i = 0; i < users.size(); i++) testProfile.addItem(new ProfileOption(users.get(i).id(), labels.get(i)));
            if (previous != null) testProfile.setSelectedItem(previous);
            boolean any = testProfile.getItemCount() > 0;
            testLogin.setEnabled(any && !locked);
            testProfile.setEnabled(any);
            String tip = any ? "Save, then run only the login flow for this Auth Profile; the result goes to a toast and the Log"
                    : "No Auth Profile uses this provider yet (Auth Profiles tab → Provider)";
            testLogin.setToolTipText(Tooltips.text(tip));
            testProfile.setToolTipText(Tooltips.text(tip));
            Object previousWhoami = whoamiProfile.getSelectedItem();
            whoamiProfile.removeAllItems();
            for (int i = 0; i < users.size(); i++) whoamiProfile.addItem(new ProfileOption(users.get(i).id(), labels.get(i)));
            if (previousWhoami != null) whoamiProfile.setSelectedItem(previousWhoami);
            checkNow.setEnabled(any && !locked);
            whoamiProfile.setEnabled(any);
            String whoamiTip = any ? "Save, log this Auth Profile in when needed, then send the whoami request as it"
                    : "No Auth Profile uses this provider yet (Auth Profiles tab → Provider)";
            checkNow.setToolTipText(Tooltips.text(whoamiTip));
        }

        private void buildHeader() {
            header.setOpaque(false);
            enabled.setOpaque(false);
            enabled.setToolTipText("Disabled providers are not used for logins");
            testProfile.setPrototypeDisplayValue(new ProfileOption("", "Auth Profile name"));
            more.addActionListener(event -> {
                List<MenuGroup.Entry> items = new ArrayList<>();
                JMenuItem refresh = new JMenuItem("Refresh analysis");
                refresh.addActionListener(e -> refreshAnalysis());
                items.add(new MenuGroup.Entry(MenuGroup.EDIT, refresh));
                JMenuItem discard = new JMenuItem("Discard changes and close");
                discard.addActionListener(e -> {
                    if (handle != null) handle.dispose();
                });
                items.add(new MenuGroup.Entry(MenuGroup.DELETE, discard));
                MenuGroup.popup(items).show(more, 0, more.getHeight());
            });
            header.add(enabled);
            header.add(contractPill);
            header.add(testLogin);
            header.add(testProfile);
            header.add(more);
        }

        private void buildSections() {
            keepAliveFlow.setToolTipText("Scheduler maintains existing sessions with this flow; None keeps the previous auth behavior.");
            keepAliveFlowAgain.setToolTipText(Tooltips.text(keepAliveFlow.getToolTipText()));
            targetRetryPolicy.setToolTipText(Tooltips.text("When a target response matches a Failure rule: refresh/login, then send it once more. "
                    + "Applies to Access Testing, Race runs and live traffic of Session Handler profiles linked to this provider. "
                    + "No retry leaves the response untouched."));
            stateTtlSeconds.setToolTipText(Tooltips.text("Reuse period when login/refresh does not extract expiresAt, expiresIn or expires_in "
                    + "(an extracted expiry wins). 0 authenticates every target."));
            loginFlow.setToolTipText("Flows come from Flowise.");
            fallbackPolicy.setToolTipText("Which flows run, in order, when the state is missing or stale.");
            dev.nquangit.corestra.ui.component.NumberField.keepsTyped(stateTtlSeconds);
            stateTtlSeconds.setPreferredSize(new java.awt.Dimension(110, stateTtlSeconds.getPreferredSize().height));

            JComponent general = page(Section.stack(Section.of("General", null,
                    RecordDrawer.form("Name", name, "Description", description))), null);
            JComponent flowsPage = page(Section.stack(Section.of("Flows", "Flows come from Flowise. Only the login flow is required; with Fallback 'Manual only' not even that.",
                            RecordDrawer.form("Login flow", loginFlow, "Refresh flow", refreshFlow,
                                    "Validate flow", validateFlow, "Keep-alive flow", keepAliveFlow,
                                    "Fallback", fallbackPolicy)),
                    Section.of("State TTL", "Used when login/refresh extracts no expiry (an extracted expiry wins).",
                            RecordDrawer.form("Reuse state for", withUnit(stateTtlSeconds, "seconds (0 = authenticate every target)"))),
                    Section.of("Keep-alive", "Its success / expired rules are under Outcome → Keep-alive.", null)), null);
            JComponent injection = page(new WrappedText("Applied to every request sent as a user of this provider. "
                    + "Generate from flow adds the rules the Flow Contract suggests."), injectionRules);
            JComponent success = page(new WrappedText("A login/refresh/validate response counts as success when any card matches."),
                    successRules);
            JComponent failure = page(Section.stack(Section.of("Target retry", null,
                            RecordDrawer.form("When a failure rule matches", targetRetryPolicy)),
                    Section.header("Failure rules", "A target or live response means \"session lost\" when any card matches.")),
                    failureRules);
            javax.swing.JSplitPane keepAliveSplit = new javax.swing.JSplitPane(javax.swing.JSplitPane.VERTICAL_SPLIT,
                    titled("Keep-alive succeeded", keepAliveSuccessRules),
                    titled("Session expired", keepAliveExpiredRules));
            keepAliveSplit.setResizeWeight(0.5);
            keepAliveSplit.setBorder(BorderFactory.createEmptyBorder());
            JComponent keepAlive = page(Section.stack(Section.of("Keep-alive flow",
                    "Separate from login/refresh. Timeouts and unknown responses keep the state and retry with backoff"
                            + " (30 s to 5 min).", RecordDrawer.form("Keep-alive flow", keepAliveFlowAgain))), keepAliveSplit);
            JScrollPane liveScroll = new JScrollPane(liveTraffic);
            liveScroll.setBorder(BorderFactory.createEmptyBorder());
            liveScroll.getVerticalScrollBar().setUnitIncrement(16);
            JComponent relogin = page(noFailureRule, liveScroll);
            JComponent liveExtract = page(null, liveExtractRules);
            JComponent csrf = page(null, buildCsrf());
            JComponent contract = page(null, buildContract());
            JComponent whoami = page(null, buildWhoami());

            sections = List.of(
                    new Drawer.Section("Setup", "General", null, general),
                    new Drawer.Section("Setup", "Flows", () -> count(List.of(loginFlow, refreshFlow, validateFlow, keepAliveFlow).stream()
                            .filter(c -> !selectedFlowId(c).isEmpty()).count()), flowsPage),
                    new Drawer.Section("Setup", "Injection", () -> count(injectionRules.rules().size()), injection),
                    new Drawer.Section("Outcome", "Success rules", () -> count(successRules.ruleCount()), success),
                    new Drawer.Section("Outcome", "Failure & retry", () -> count(failureRules.ruleCount()), failure),
                    new Drawer.Section("Outcome", "Keep-alive", () -> selectedFlowId(keepAliveFlow).isEmpty() ? null
                            : count(keepAliveSuccessRules.ruleCount() + keepAliveExpiredRules.ruleCount()), keepAlive),
                    new Drawer.Section("Live traffic", "Re-login & resend", () -> neverTriggers() ? "warning: no failure rule" : switch (liveTraffic.mode()) {
                        case OFF -> "off";
                        case RELOGIN -> "re-login";
                        case RESEND -> "on";
                    }, relogin),
                    new Drawer.Section("Live traffic", "Live extract", () -> count(liveExtractRules.rules().size()), liveExtract),
                    new Drawer.Section("Live traffic", "CSRF tokens", () -> csrfOn.isSelected() ? "on" : null, csrf),
                    new Drawer.Section("Check", "Whoami", () -> whoamiRequest.getText().isBlank() ? null : "on", whoami),
                    new Drawer.Section("Check", "Contract",() -> contractPill.getText().equals("contract OK") ? "OK"
                            : contractPill.getText(), contract));
            pages.clear();
            sections.forEach(section -> pages.add((JComponent) section.component()));
        }

        private static String count(long n) {
            return n == 0 ? null : String.valueOf(n);
        }

        private static JComponent page(JComponent top, JComponent center) {
            return RecordDrawer.page(top, center);
        }

        private static JComponent titled(String title, JComponent content) {
            JPanel panel = new JPanel(new BorderLayout(0, 4));
            panel.add(Section.header(title, null), BorderLayout.NORTH);
            panel.add(content, BorderLayout.CENTER);
            return panel;
        }

        private static JComponent buttonRow(JButton button) {
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            row.setOpaque(false);
            row.add(button);
            return row;
        }

        private static JComponent withUnit(JComponent field, String unit) {
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            row.setOpaque(false);
            row.add(field);
            row.add(new JLabel(unit));
            return row;
        }

        private JComponent buildContract() {
            contractSummary.setEditable(false);
            contractSummary.setLineWrap(true);
            contractSummary.setWrapStyleWord(true);
            contractSummary.setToolTipText("Extractor key accessToken becomes the provider template {{auth.accessToken}}.");
            JButton analyze = StyledButton.neutral("Refresh analysis");
            analyze.addActionListener(event -> refreshAnalysis());
            normalize.setEnabled(flowUpdater != null);
            normalize.setToolTipText(Tooltips.text(flowUpdater == null
                    ? "Flow editing is unavailable in this UI context."
                    : "Rename safe auth.key extractors to key and update later Flowise injection references."));
            normalize.addActionListener(event -> normalizeSelectedFlows());
            JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            controls.add(analyze);
            controls.add(normalize);
            JPanel contract = new JPanel(new BorderLayout(0, 6));
            contract.add(Section.header("Flow Contract", "What the selected flows need and produce. Errors block saving."),
                    BorderLayout.NORTH);
            contract.add(new JScrollPane(contractSummary), BorderLayout.CENTER);
            contract.add(controls, BorderLayout.SOUTH);
            return contract;
        }

        private void normalizeSelectedFlows() {
            if (flowUpdater == null) {
                return;
            }
            LinkedHashSet<String> selectedIds = new LinkedHashSet<>(List.of(
                    selectedFlowId(loginFlow), selectedFlowId(refreshFlow), selectedFlowId(validateFlow),
                    selectedFlowId(keepAliveFlow)));
            selectedIds.remove("");
            int extractors = 0;
            int references = 0;
            ArrayList<String> warnings = new ArrayList<>();
            for (String flowId : selectedIds) {
                FlowDefinition current = flows.stream()
                        .filter(flow -> flow.id().equals(flowId))
                        .findFirst()
                        .orElse(null);
                if (current == null) {
                    continue;
                }
                AuthFlowVariableMigrator.MigrationResult result = migrator.migrate(current);
                warnings.addAll(result.warnings());
                if (result.changed()) {
                    try {
                        flowUpdater.accept(result.flow());
                    } catch (IllegalArgumentException | IllegalStateException exception) {
                        MessageDialogs.showMessageDialog(this, exception.getMessage(),
                                "Cannot update auth flow", JOptionPane.ERROR_MESSAGE);
                        return;
                    }
                    replaceFlow(result.flow());
                    extractors += result.renamedExtractors();
                    references += result.renamedReferences();
                }
            }
            refreshAnalysis();
            String message = "Renamed " + extractors + " extractor(s) and " + references
                    + " later injection reference(s).";
            if (!warnings.isEmpty()) {
                message += "\n\n" + String.join("\n", warnings);
            }
            MessageDialogs.showMessageDialog(contractSummary, message, "Auth flow normalization",
                    warnings.isEmpty() ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.WARNING_MESSAGE);
        }

        private void replaceFlow(FlowDefinition replacement) {
            for (int index = 0; index < flows.size(); index++) {
                if (flows.get(index).id().equals(replacement.id())) {
                    flows.set(index, replacement);
                    return;
                }
            }
        }

        private void installAnalysisListeners() {
            loginFlow.addActionListener(event -> refreshAnalysis());
            refreshFlow.addActionListener(event -> refreshAnalysis());
            validateFlow.addActionListener(event -> refreshAnalysis());
            keepAliveFlow.addActionListener(event -> refreshAnalysis());
            fallbackPolicy.addActionListener(event -> refreshAnalysis());
            targetRetryPolicy.addActionListener(event -> {
                AuthRetryPolicy policy = selectedRetryPolicy();
                if (policy != AuthRetryPolicy.NO_RETRY) lastRetryOn = policy;
                liveTraffic.setReloginOn(policy != AuthRetryPolicy.NO_RETRY);
                refreshAnalysis();
            });
            liveTraffic.addModeListener(mode -> {
                boolean on = mode != LiveTrafficPanel.Mode.OFF;
                if (on == (selectedRetryPolicy() != AuthRetryPolicy.NO_RETRY)) return;
                targetRetryPolicy.setSelectedItem(on ? retryWhenTurnedOn() : AuthRetryPolicy.NO_RETRY);
            });
            stateTtlSeconds.addChangeListener(event -> refreshAnalysis());
            injectionRules.setChangeListener(this::refreshAnalysis);
            for (AuthOutcomeRulesTable rules : List.of(successRules, failureRules, keepAliveSuccessRules, keepAliveExpiredRules, whoamiRules)) {
                rules.addChangeListener(rules == failureRules ? this::refreshAnalysis : this::refreshBadges);
            }
            liveExtractRules.addChangeListener(this::refreshBadges);
            csrfOn.addActionListener(event -> refreshBadges());
        }

        private AuthRetryPolicy retryWhenTurnedOn() {
            if (lastRetryOn != null) return lastRetryOn;
            return selectedFlowId(refreshFlow).isEmpty() ? AuthRetryPolicy.LOGIN_AND_RETRY_ONCE
                    : AuthRetryPolicy.REFRESH_THEN_LOGIN_AND_RETRY_ONCE;
        }

        private boolean neverTriggers() {
            return AuthProviderFlowAnalyzer.reloginNeverTriggers(selectedRetryPolicy(), failureRules.failureRules());
        }

        /** Shown on the Re-login page while nothing can start a re-login; the button adds the usual rule. */
        private JComponent buildNoFailureRule() {
            JButton add = StyledButton.neutral("Add rule: Status 401");
            add.setName("addDefaultFailureRule");
            add.addActionListener(event -> {
                List<dev.nquangit.corestra.auth.AuthFailureRule> rules = new ArrayList<>(failureRules.failureRules());
                rules.addAll(dev.nquangit.corestra.auth.AuthFailureRule.defaultSessionLost());
                failureRules.setRules(rules);
                refreshAnalysis();
            });
            JPanel button = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 4));
            button.setOpaque(false);
            button.add(add);
            JPanel box = new JPanel(new BorderLayout());
            box.setOpaque(false);
            box.add(new WrappedText("Re-login never triggers: no failure rule says what a lost session looks like"
                    + " (Outcome > Failure & retry)."), BorderLayout.CENTER);
            box.add(button, BorderLayout.SOUTH);
            return box;
        }

        private void refreshBadges() {
            noFailureRule.setVisible(!locked && neverTriggers());
            if (handle != null) handle.refresh();
        }

        private void refreshAnalysis() {
            AuthProviderFlowAnalysis analysis;
            try {
                analysis = analysis();
            } catch (IllegalArgumentException exception) {
                contractBroken = true;
                contractSummary.setText("ERROR: " + exception.getMessage());
                contractPill.setText("invalid");
                contractPill.setTone(UiPalette.Tone.BAD);
                contractPill.setToolTipText(Tooltips.text(exception.getMessage()));
                refreshBadges();
                return;
            }
            injectionRules.setSuggestions(analysis.outputKeys(), analysis.suggestions());
            contractBroken = analysis.hasErrors();
            contractSummary.setText(formatAnalysis(analysis));
            contractSummary.setCaretPosition(0);
            Health health = health(analysis);
            contractPill.setText(health.text());
            contractPill.setTone(health.tone());
            contractPill.setToolTipText(Tooltips.text(analysis.issues().isEmpty() ? "The selected flows produce what the rules use"
                    : analysis.issues().stream().map(AuthProviderFlowIssue::title).distinct()
                    .collect(java.util.stream.Collectors.joining("; "))));
            refreshBadges();
        }

        AuthProviderFlowAnalysis analysis() {
            return analyzer.analyze(analysisProvider(), flows);
        }

        private AuthProvider analysisProvider() {
            return new AuthProvider(
                    "analysis-provider",
                    name.getText().isBlank() ? "Auth Provider" : name.getText(),
                    description.getText(),
                    enabled.isSelected(),
                    selectedFlowId(loginFlow),
                    selectedFlowId(refreshFlow),
                    selectedFlowId(validateFlow),
                    injectionRules.rules(),
                    successRules.successRules(),
                    failureRules.failureRules(),
                    selectedFallbackPolicy(),
                    selectedRetryPolicy(),
                    ((Number) stateTtlSeconds.getValue()).longValue(), keepAliveConfig(), List.of(), liveTraffic.policy());
        }

        private String formatAnalysis(AuthProviderFlowAnalysis analysis) {
            StringBuilder text = new StringBuilder();
            text.append("Required inputs: ")
                    .append(analysis.requiredInputs().isEmpty() ? "none" : String.join(", ", analysis.requiredInputs()))
                    .append('\n');
            text.append("Produced Auth State: ");
            if (injectionRules.rules().stream().anyMatch(rule -> rule.enabled() && rule.location() == AuthInjectionLocation.COOKIE_JAR)) {
                text.append("every cookie the login sets").append(analysis.outputs().isEmpty() ? "" : ", and");
            }
            if (analysis.outputs().isEmpty()) {
                text.append(text.toString().endsWith("sets") ? "\n" : "none\n");
            } else {
                text.append('\n');
                analysis.outputs().forEach(output -> text.append("  ")
                        .append(output.key())
                        .append(" → {{auth.").append(output.key()).append("}}")
                        .append("  [").append(output.purpose()).append(" / ").append(output.stepName()).append("]\n"));
            }
            long missing = analysis.suggestions().stream().filter(rule -> !injectionRules.hasRule(rule.location(), rule.target())).count();
            if (missing > 0) text.append("Suggested target rules: ").append(missing).append('\n');
            for (AuthProviderFlowIssue issue : analysis.issues()) {
                text.append(issue.severity() == Severity.ERROR ? "ERROR: " : "WARNING: ")
                        .append(issue.title()).append(" — ").append(issue.detail()).append('\n');
            }
            return text.toString().stripTrailing();
        }

        private void populateFlowChoices(
                List<FlowDefinition> flows,
                String loginFlowId,
                String refreshFlowId,
                String validateFlowId) {
            addFlowChoices(loginFlow, flows, loginFlowId);
            addFlowChoices(refreshFlow, flows, refreshFlowId);
            addFlowChoices(validateFlow, flows, validateFlowId);
        }

        private void addFlowChoices(JComboBox<FlowOption> combo, List<FlowDefinition> flows, String selectedId) {
            combo.removeAllItems();
            combo.addItem(FlowOption.none());
            boolean selectedFound = selectedId == null || selectedId.isBlank();
            if (flows != null) {
                Map<String, String> labels = flowLabels(flows);
                for (FlowDefinition flow : flows) {
                    combo.addItem(new FlowOption(flow.id(), labels.get(flow.id())));
                    if (flow.id().equals(selectedId)) {
                        selectedFound = true;
                    }
                }
            }
            if (!selectedFound) {
                combo.addItem(FlowOption.missing(selectedId));
            }
        }

        private void selectFlow(JComboBox<FlowOption> combo, String id) {
            String normalized = id == null ? "" : id.strip();
            for (int index = 0; index < combo.getItemCount(); index++) {
                if (combo.getItemAt(index).id().equals(normalized)) {
                    combo.setSelectedIndex(index);
                    return;
                }
            }
            combo.setSelectedIndex(0);
        }

        private String selectedFlowId(JComboBox<FlowOption> combo) {
            Object selected = combo.getSelectedItem();
            return selected instanceof FlowOption option ? option.id() : "";
        }

        private AuthKeepAliveConfig keepAliveConfig() {
            return new AuthKeepAliveConfig(selectedFlowId(keepAliveFlow),
                    keepAliveSuccessRules.successRules(), keepAliveExpiredRules.failureRules());
        }

        private AuthFallbackPolicy selectedFallbackPolicy() {
            Object selected = fallbackPolicy.getSelectedItem();
            return selected instanceof AuthFallbackPolicy policy ? policy : AuthFallbackPolicy.MANUAL_ONLY;
        }

        private AuthRetryPolicy selectedRetryPolicy() {
            Object selected = targetRetryPolicy.getSelectedItem();
            return selected instanceof AuthRetryPolicy policy ? policy : AuthRetryPolicy.NO_RETRY;
        }
    }

    private record ProfileOption(String id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private record FlowOption(String id, String label) {
        private static FlowOption none() {
            return new FlowOption("", "None");
        }

        private static FlowOption missing(String id) {
            return new FlowOption(id == null ? "" : id.strip(), "Missing flow");
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static final class InjectionRulesTablePanel extends JPanel {
        private static final int ID_COLUMN = 5;
        /** Each user signs with their own Auth Profile credentials. */
        private static final String SIGV4_TEMPLATE = "accessKey={{credentials.accessKey}}\n"
                + "secretKey={{credentials.secretKey}}\nregion=us-east-1\nservice=execute-api";

        private static final String ALL_COOKIES = "{{auth." + dev.nquangit.corestra.http.cookie.CookieJar.KEY + "}}";

        private final DefaultTableModel model;
        private final JTable table;
        private List<AuthInjectionSuggestion> suggestions = List.of();
        private List<String> valueChoices = List.of();
        private Runnable changeListener = () -> { };

        InjectionRulesTablePanel(List<AuthInjectionRule> rules) {
            super(new BorderLayout(0, 4));
            model = new DefaultTableModel(new Object[]{"Enabled", "Location", "Target", "Value Template", "Mode", "Id"}, 0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return column < 2 || !allCookies(row);
                }

                @Override
                public Class<?> getColumnClass(int columnIndex) {
                    return columnIndex == 0 ? Boolean.class : Object.class;
                }

                @Override
                public void setValueAt(Object value, int row, int column) {
                    boolean was = allCookies(row);
                    int other = allCookiesRow();
                    if (column == 1 && value == AuthInjectionLocation.COOKIE_JAR && other >= 0 && other != row) {
                        showAllCookies(other);
                        return;
                    }
                    super.setValueAt(value, row, column);
                    if (was && !allCookies(row) && ALL_COOKIES.equals(getValueAt(row, 3))) super.setValueAt("", row, 3);
                }
            };
            table = AccessTables.table(model, null);
            for (int column = 2; column < ID_COLUMN; column++) table.getColumnModel().getColumn(column).setCellRenderer(new RuleCell());
            table.getColumnModel().getColumn(1)
                    .setCellEditor(new DefaultCellEditor(EnumLabels.combo(new AuthInjectionLocation[]{
                            AuthInjectionLocation.HEADER,
                            AuthInjectionLocation.COOKIE,
                            AuthInjectionLocation.COOKIE_JAR,
                            AuthInjectionLocation.QUERY,
                            AuthInjectionLocation.AWS_SIGV4})));
            JComboBox<String> values = new JComboBox<>();
            values.setEditable(true);
            // One editor for the table's lifetime: suggestions refresh its items when an edit starts,
            // so analysis updates never swap or orphan an editor that is in use.
            table.getColumnModel().getColumn(3).setCellEditor(new DefaultCellEditor(values) {
                @Override
                public Component getTableCellEditorComponent(JTable owner, Object value, boolean selected, int row, int column) {
                    values.setModel(new DefaultComboBoxModel<>(valueChoices.toArray(String[]::new)));
                    return super.getTableCellEditorComponent(owner, value, selected, row, column);
                }
            });
            table.getColumnModel().getColumn(4)
                    .setCellEditor(new DefaultCellEditor(EnumLabels.combo(AuthInjectionMode.values())));
            table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ID_COLUMN));
            UndoSlot removed = new UndoSlot();
            RowActions actions = RowActions.on(table)
                    .add("Add Bearer header", () -> addPreset(AuthInjectionLocation.HEADER,
                            "Authorization", "Bearer {{auth.accessToken}}"))
                    .add("Add all cookies of the session", this::addAllCookies)
                    .add("Add session cookie", () -> addPreset(AuthInjectionLocation.COOKIE, "SESSION", "{{auth.sessionId}}"))
                    .add("Add CSRF header", () -> addPreset(AuthInjectionLocation.HEADER, "X-CSRF-Token", "{{auth.csrfToken}}"))
                    .add("Generate from flow", this::addSuggestedRules).group(MenuGroup.SUGGEST)
                    .add("Add AWS SigV4 signing…", () -> AwsSigV4Form.edit(this, SIGV4_TEMPLATE)
                            .ifPresent(config -> addPreset(AuthInjectionLocation.AWS_SIGV4, "", config)))
                    .item("Edit AWS SigV4 signing…", this::editSigV4)
                    .remove(() -> AccessTables.removeSelected(table, removed, "rule", 2)).undo(removed)
                    .clearAll("injection rules", this::clearAllRows)
                    .install();

            JButton generate = StyledButton.neutral("Generate from flow");
            generate.setToolTipText("Add the injection rules suggested by the selected flows' extracted values.");
            generate.addActionListener(event -> addSuggestedRules());
            add(actions.headerBar("Injection rules").addTrailing(generate), BorderLayout.NORTH);
            add(EmptyHint.wrap(table, "No injection rules yet.",
                    EmptyHint.action("Generate from flow", this::addSuggestedRules),
                    EmptyHint.action("+ All cookies", this::addAllCookies),
                    EmptyHint.action("+ Bearer header", () -> addPreset(AuthInjectionLocation.HEADER,
                            "Authorization", "Bearer {{auth.accessToken}}"))), BorderLayout.CENTER);
            setRules(rules);
            model.addTableModelListener(event -> changeListener.run());
        }

        private void addAllCookies() {
            if (allCookiesRow() >= 0) showAllCookies(allCookiesRow());
            else {
                addPreset(AuthInjectionLocation.COOKIE_JAR, "", ALL_COOKIES);
                AccessTables.fit(table, 0, 1, 2, 4);
            }
        }

        private boolean allCookies(int row) {
            return model.getValueAt(row, 1) == AuthInjectionLocation.COOKIE_JAR;
        }

        private int allCookiesRow() {
            for (int row = 0; row < model.getRowCount(); row++) if (allCookies(row)) return row;
            return -1;
        }

        /** One such rule is enough: the second says where the first is. */
        private void showAllCookies(int row) {
            int shown = table.convertRowIndexToView(row);
            table.setRowSelectionInterval(shown, shown);
            Toast.info(this, "There is an 'All cookies' rule already" + (Boolean.TRUE.equals(model.getValueAt(row, 0)) ? "" : ", turned off")
                    + ": row " + (shown + 1));
        }

        /** Target, value and mode; an "All cookies" rule has none of them and says what it does instead. */
        private final class RuleCell extends javax.swing.table.DefaultTableCellRenderer {
            @Override
            public Component getTableCellRendererComponent(JTable owner, Object value, boolean selected, boolean focused, int row, int column) {
                int at = owner.convertRowIndexToModel(row), field = owner.convertColumnIndexToModel(column);
                boolean all = allCookies(at);
                String text = !all ? value instanceof Enum<?> constant ? EnumLabels.label(constant) : value == null ? "" : value.toString()
                        : field == 2 ? "each to its own host" : field == 3 ? "the newest values" : "";
                super.getTableCellRendererComponent(owner, text, selected, focused, row, column);
                setToolTipText(!all ? null : field == 2 ? "Each to its own host: a cookie goes to the host and path it was set for, as in a browser"
                        : field == 3 ? "The newest values: the cookies the login sets, kept up to date from later answers" : null);
                if (!selected) setForeground(all ? UiPalette.muted() : owner.getForeground());
                return this;
            }
        }

        private void editSigV4() {
            int row = table.getSelectedRow();
            if (row < 0) return;
            int modelRow = table.convertRowIndexToModel(row);
            if (enumAt(modelRow, 1, AuthInjectionLocation.class, AuthInjectionLocation.HEADER) != AuthInjectionLocation.AWS_SIGV4) {
                MessageDialogs.showMessageDialog(this, "Select an AWS SigV4 row first.", "AWS SigV4",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            AccessTables.commit(table);
            AwsSigV4Form.edit(this, stringAt(modelRow, 3)).ifPresent(config -> model.setValueAt(config, modelRow, 3));
        }

        void setChangeListener(Runnable listener) {
            changeListener = listener == null ? () -> { } : listener;
        }

        void setSuggestions(List<String> outputKeys, List<AuthInjectionSuggestion> suggestions) {
            this.suggestions = List.copyOf(suggestions == null ? List.of() : suggestions);
            ArrayList<String> choices = new ArrayList<>();
            if (outputKeys != null) {
                for (String key : outputKeys) {
                    choices.add("{{auth." + key + "}}");
                    String lower = key.toLowerCase(java.util.Locale.ROOT);
                    if (lower.equals("accesstoken") || lower.equals("token") || lower.contains("jwt")) {
                        choices.add("Bearer {{auth." + key + "}}");
                    }
                }
            }
            valueChoices = List.copyOf(choices);
        }

        /** Current rules, including a value still being typed; never stops the active editor. */
        List<AuthInjectionRule> rules() {
            ArrayList<AuthInjectionRule> rules = new ArrayList<>();
            for (int row = 0; row < model.getRowCount(); row++) {
                if (allCookies(row)) {
                    rules.add(new AuthInjectionRule(idAt(row, "injection"), "All cookies", booleanAt(row, 0), AuthInjectionLocation.COOKIE_JAR,
                            "", ALL_COOKIES, AuthInjectionMode.OVERRIDE));
                    continue;
                }
                String target = stringAt(row, 2);
                String valueTemplate = stringAt(row, 3);
                if (target.isBlank() && valueTemplate.isBlank()) {
                    continue;
                }
                AuthInjectionLocation location = enumAt(row, 1, AuthInjectionLocation.class, AuthInjectionLocation.HEADER);
                rules.add(new AuthInjectionRule(
                        idAt(row, "injection"),
                        // The SigV4 block may hold a hard-coded secret; rule names reach logs and warnings.
                        location == AuthInjectionLocation.AWS_SIGV4 ? "AWS SigV4" : nameFor("Injection", target, valueTemplate),
                        booleanAt(row, 0),
                        location,
                        target,
                        valueTemplate,
                        enumAt(row, 4, AuthInjectionMode.class, AuthInjectionMode.OVERRIDE)));
            }
            return List.copyOf(rules);
        }

        private void setRules(List<AuthInjectionRule> rules) {
            model.setRowCount(0);
            if (rules != null) {
                rules.forEach(rule -> model.addRow(new Object[]{
                        rule.enabled(),
                        rule.location(),
                        rule.target(),
                        rule.valueTemplate(),
                        rule.mode(),
                        rule.id()}));
            }
            if (allCookiesRow() >= 0) AccessTables.fit(table, 0, 1, 2, 4); // what such a rule does is written out in its cells
        }

        private void addPreset(AuthInjectionLocation location, String target, String template) {
            if (!table.isEnabled()) return;
            AccessTables.commit(table);
            // A stable id now, so reading the rules twice (dirty check, save) gives the same rule.
            model.addRow(new Object[]{true, location, target, template, AuthInjectionMode.OVERRIDE, "injection-" + UUID.randomUUID()});
        }

        private void addSuggestedRules() {
            for (AuthInjectionSuggestion suggestion : suggestions) {
                if (!hasRule(suggestion.location(), suggestion.target())) {
                    addPreset(suggestion.location(), suggestion.target(), suggestion.valueTemplate());
                }
            }
        }

        private boolean hasRule(AuthInjectionLocation location, String target) {
            for (int row = 0; row < model.getRowCount(); row++) {
                if (location == enumAt(row, 1, AuthInjectionLocation.class, AuthInjectionLocation.HEADER)
                        && (location == AuthInjectionLocation.COOKIE_JAR || target.equalsIgnoreCase(stringAt(row, 2)))) {
                    return true;
                }
            }
            return false;
        }

        void clearAllRows() {
            AccessTables.commit(table);
            model.setRowCount(0);
        }

        private String stringAt(int row, int column) {
            Object value = AccessTables.liveValue(table, row, column);
            return value == null ? "" : value.toString().strip();
        }

        private boolean booleanAt(int row, int column) {
            Object value = AccessTables.liveValue(table, row, column);
            return value instanceof Boolean bool ? bool : Boolean.parseBoolean(String.valueOf(value));
        }

        private String idAt(int row, String prefix) {
            String id = stringAt(row, ID_COLUMN);
            return id.isBlank() ? prefix + "-" + UUID.randomUUID() : id;
        }

        private <T extends Enum<T>> T enumAt(int row, int column, Class<T> enumType, T defaultValue) {
            Object value = AccessTables.liveValue(table, row, column);
            if (enumType.isInstance(value)) {
                return enumType.cast(value);
            }
            if (value != null) {
                try {
                    return Enum.valueOf(enumType, value.toString());
                } catch (IllegalArgumentException ignored) {
                    return defaultValue;
                }
            }
            return defaultValue;
        }
    }

    private static String nameFor(String prefix, String first, String second) {
        String value = first == null || first.isBlank() ? second : first;
        return value == null || value.isBlank() ? prefix : prefix + " " + value.strip();
    }
}
