package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.AwsSigV4Form;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.UniqueLabels;
import dev.nquangit.corestra.ui.component.LiveResendFields;
import dev.nquangit.corestra.ui.component.WrappedText;

import dev.nquangit.corestra.access.auth.AuthFailureRule;
import dev.nquangit.corestra.access.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.access.auth.AuthInjectionLocation;
import dev.nquangit.corestra.access.auth.AuthInjectionMode;
import dev.nquangit.corestra.access.auth.AuthInjectionRule;
import dev.nquangit.corestra.access.auth.AuthProvider;
import dev.nquangit.corestra.access.auth.AuthKeepAliveConfig;
import dev.nquangit.corestra.access.auth.AuthRetryPolicy;
import dev.nquangit.corestra.access.auth.AuthRuleType;
import dev.nquangit.corestra.access.auth.AuthSuccessRule;
import dev.nquangit.corestra.access.auth.analysis.AuthProviderFlowAnalyzer;
import dev.nquangit.corestra.access.auth.analysis.AuthFlowVariableMigrator;
import dev.nquangit.corestra.access.auth.analysis.AuthProviderFlowAnalyzer.AuthInjectionSuggestion;
import dev.nquangit.corestra.access.auth.analysis.AuthProviderFlowAnalyzer.AuthProviderFlowAnalysis;
import dev.nquangit.corestra.access.auth.analysis.AuthProviderFlowAnalyzer.AuthProviderFlowIssue;
import dev.nquangit.corestra.access.auth.analysis.AuthProviderFlowAnalyzer.Severity;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiTheme;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

final class AuthProvidersPanel extends JPanel implements AccessTabPanel {
    private final AccessUiController controller;
    private final DefaultTableModel tableModel;
    private final JTable table;
    private boolean editingEnabled = true;

    AuthProvidersPanel(AccessUiController controller) {
        super(new BorderLayout(8, 8));
        this.controller = controller;
        tableModel = new DefaultTableModel(new Object[]{
                "Name", "Enabled", "Login Flow", "Refresh Flow", "Validate Flow", "Keep-alive Flow", "Fallback", "Retry", "TTL (s)", "Id"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = AccessTables.table(tableModel, "Right-click to add an auth provider");
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        table.setToolTipText("Provider = shared login behavior; per-user credentials live in Auth Profiles.");
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(9));
        RowActions.on(table)
                .add("Add provider", whenEditable(() -> showEditor(null)))
                .edit(whenEditable(() -> selectedProvider().ifPresent(this::showEditor)))
                .item("Duplicate", whenEditable(() -> selectedProvider().ifPresent(provider -> AccessTables.duplicate(
                        table, 9, "Auth Provider",
                        () -> controller.duplicateAuthProvider(provider.id()).id(), this::refresh))))
                .remove("Delete", whenEditable(() -> selectedProvider().ifPresent(this::deleteProvider)))
                .clearAll("auth providers", whenEditable(this::deleteAllProviders))
                .install();

        add(new JScrollPane(table), BorderLayout.CENTER);
        refresh();
    }

    private Runnable whenEditable(Runnable action) {
        return () -> {
            if (editingEnabled) {
                action.run();
            }
        };
    }

    private void showEditor(AuthProvider existing) {
        if (showEditor(this, controller, existing, existing == null ? null : AuthProviderFormModel.from(existing))) {
            refresh();
        }
    }

    /** Shows the add/edit dialog until saved or cancelled; {@code initial} null = blank form. */
    static boolean showEditor(Component parent, AccessUiController controller,
                              AuthProvider existing, AuthProviderFormModel initial) {
        AuthProviderFormPanel form = new AuthProviderFormPanel(initial,
                controller.flows(),
                controller.canUpdateFlows() ? controller::updateFlow : null);
        while (true) {
            if (!FormDialogs.showForm(parent, form, existing == null ? "Add Auth Provider" : "Edit Auth Provider")) {
                return false;
            }
            try {
                AuthProviderFlowAnalysis analysis = form.analysis();
                if (analysis.hasErrors()) {
                    MessageDialogs.showMessageDialog(
                            parent,
                            form.blockingErrors(analysis),
                            "Auth Provider has blocking errors",
                            JOptionPane.ERROR_MESSAGE);
                    continue;
                }
                controller.saveAuthProvider(existing == null ? "" : existing.id(), form.toModel());
                return true;
            } catch (IllegalArgumentException | IllegalStateException exception) {
                MessageDialogs.showMessageDialog(parent, exception.getMessage(), "Invalid Auth Provider", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void deleteProvider(AuthProvider provider) {
        int result = MessageDialogs.showConfirmDialog(
                this,
                "Delete auth provider \"" + provider.name() + "\"?",
                "Delete Auth Provider",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            try {
                controller.deleteAuthProvider(provider.id());
                refresh();
            } catch (IllegalArgumentException | IllegalStateException exception) {
                MessageDialogs.showMessageDialog(this, exception.getMessage(),
                        "Cannot delete Auth Provider", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    /** Clear all: deletes every provider like Delete does, skipping ones still in use. */
    void deleteAllProviders() {
        BulkDelete.each(this, "Cannot delete Auth Provider", controller.authProviders(), AuthProvider::name,
                provider -> controller.deleteAuthProvider(provider.id()));
        refresh();
    }

    private java.util.Optional<AuthProvider> selectedProvider() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return java.util.Optional.empty();
        }
        int modelRow = table.convertRowIndexToModel(row);
        String id = (String) tableModel.getValueAt(modelRow, 9);
        return controller.authProvider(id);
    }

    @Override
    public void refreshUi() {
        refresh();
    }

    void setEditingEnabled(boolean enabled) {
        editingEnabled = enabled;
    }

    private void refresh() {
        tableModel.setRowCount(0);
        Map<String, String> flowLabels = flowLabels(controller.flows());
        for (AuthProvider provider : controller.authProviders()) {
            tableModel.addRow(new Object[]{
                    provider.name(),
                    provider.enabled(),
                    flowLabel(flowLabels, provider.loginFlowId()),
                    flowLabel(flowLabels, provider.refreshFlowId()),
                    flowLabel(flowLabels, provider.validateFlowId()),
                    flowLabel(flowLabels, provider.keepAlive().flowId()),
                    provider.fallbackPolicy(),
                    provider.targetRetryPolicy(),
                    provider.stateTtlSeconds(),
                    provider.id()});
        }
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

    private static final class AuthProviderFormPanel extends JPanel {
        private final JTextField name = new JTextField();
        private final JTextField description = new JTextField();
        private final JCheckBox enabled = new JCheckBox("Enabled", true);
        private final JComboBox<FlowOption> loginFlow = new JComboBox<>();
        private final JComboBox<FlowOption> refreshFlow = new JComboBox<>();
        private final JComboBox<FlowOption> validateFlow = new JComboBox<>();
        private final JComboBox<FlowOption> keepAliveFlow = new JComboBox<>();
        private final JComboBox<AuthFallbackPolicy> fallbackPolicy = new JComboBox<>(AuthFallbackPolicy.values());
        private final JComboBox<AuthRetryPolicy> targetRetryPolicy = new JComboBox<>(AuthRetryPolicy.values());
        private final JSpinner stateTtlSeconds = new JSpinner(new SpinnerNumberModel(
                AuthProvider.DEFAULT_STATE_TTL_SECONDS, 0L, AuthProvider.MAX_STATE_TTL_SECONDS, 30L));
        private final JTextArea contractSummary = new JTextArea(5, 60);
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
        private final LiveResendFields liveResend = new LiveResendFields(this::refreshAnalysis);

        AuthProviderFormPanel(AuthProviderFormModel model, List<FlowDefinition> flows) {
            this(model, flows, null);
        }

        AuthProviderFormPanel(
                AuthProviderFormModel model,
                List<FlowDefinition> flows,
                Consumer<FlowDefinition> flowUpdater) {
            super(new BorderLayout(8, 8));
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
            injectionRules = new InjectionRulesTablePanel(initial.injectionRules());
            successRules = new AuthOutcomeRulesTable("Success Rules", initial.successRules(), true);
            failureRules = new AuthOutcomeRulesTable("Failure Rules", initial.failureRules(), false, true);
            keepAliveSuccessRules = new AuthOutcomeRulesTable("Keep-alive Success", initial.keepAlive().successRules(), true);
            keepAliveExpiredRules = new AuthOutcomeRulesTable("Session Expired", initial.keepAlive().expiredRules(), false);
            liveExtractRules = new LiveExtractRulesTable(initial.liveExtractRules());
            liveResend.setPolicy(initial.liveResend());

            add(buildTopSection(), BorderLayout.NORTH);
            add(buildRuleTabs(), BorderLayout.CENTER);
            setPreferredSize(new Dimension(880, 580));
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
                    ((Number) stateTtlSeconds.getValue()).longValue(),
                    injectionRules.rules(),
                    successRules.successRules(),
                    failureRules.failureRules(), keepAliveConfig(), liveExtractRules.rules(), liveResend.policy());
        }

        private JPanel buildFields() {
            JPanel fields = new JPanel(new GridBagLayout());
            keepAliveFlow.setToolTipText("Scheduler maintains existing sessions with this flow; None keeps the previous auth behavior.");
            targetRetryPolicy.setToolTipText("When a target response matches a Failure Rule: refresh/login, then send it once more. "
                    + "Applies to Access Testing, Race runs and live traffic of Session Handler profiles linked to this provider. "
                    + "NO_RETRY leaves the response untouched.");
            stateTtlSeconds.setToolTipText("Reuse period when login/refresh does not extract expiresAt, expiresIn or expires_in "
                    + "(an extracted expiry wins). 0 authenticates every target.");
            loginFlow.setToolTipText("Flows come from Flowise.");
            addRow(fields, 0, "Name", name, "", enabled);
            addRow(fields, 1, "Description", description, null, null);
            addRow(fields, 2, "Login flow", loginFlow, "Refresh flow", refreshFlow);
            addRow(fields, 3, "Validate flow", validateFlow, "Keep-alive flow", keepAliveFlow);
            addRow(fields, 4, "Fallback", fallbackPolicy, "Target retry", targetRetryPolicy);
            addRow(fields, 5, "State TTL (s)", stateTtlSeconds, null, null);
            addRow(fields, 6, "Live resend", liveResend, null, null);
            addRow(fields, 7, "", new WrappedText(LiveResendFields.HINT, 700), null, null);
            return fields;
        }

        private static void addRow(JPanel panel, int y, String firstLabel, JComponent first,
                                   String secondLabel, JComponent second) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridy = y;
            c.insets = new Insets(2, 4, 2, 4);
            c.anchor = GridBagConstraints.WEST;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.gridx = 0;
            panel.add(label(firstLabel, first), c);
            c.gridx = 1;
            c.weightx = 1;
            c.gridwidth = second == null ? 3 : 1;
            if (first instanceof JSpinner) {
                c.fill = GridBagConstraints.NONE;
                first.setPreferredSize(new Dimension(110, first.getPreferredSize().height));
            }
            panel.add(first, c);
            if (second != null) {
                c.fill = GridBagConstraints.HORIZONTAL;
                c.gridwidth = 1;
                c.gridx = 2;
                c.weightx = 0;
                panel.add(label(secondLabel, second), c);
                c.gridx = 3;
                c.weightx = 1;
                panel.add(second, c);
            }
        }

        private static JLabel label(String text, JComponent field) {
            JLabel label = new JLabel(text == null ? "" : text);
            label.setToolTipText(field.getToolTipText());
            return label;
        }

        private JPanel buildTopSection() {
            JPanel panel = new JPanel(new BorderLayout(6, 6));
            panel.add(buildFields(), BorderLayout.NORTH);

            JPanel contract = new JPanel(new BorderLayout(6, 4));
            contract.setBorder(BorderFactory.createTitledBorder("Flow Contract"));
            contractSummary.setEditable(false);
            contractSummary.setLineWrap(true);
            contractSummary.setWrapStyleWord(true);
            contractSummary.setBackground(javax.swing.UIManager.getColor("TextArea.background"));
            contractSummary.setToolTipText("Extractor key accessToken becomes the provider template {{auth.accessToken}}.");
            contract.add(new JScrollPane(contractSummary), BorderLayout.CENTER);
            javax.swing.JButton analyze = StyledButton.neutral("Refresh analysis");
            analyze.addActionListener(event -> refreshAnalysis());
            javax.swing.JButton normalize = StyledButton.neutral("Fix auth.* extractor names");
            normalize.setEnabled(flowUpdater != null);
            normalize.setToolTipText(flowUpdater == null
                    ? "Flow editing is unavailable in this UI context."
                    : "Rename safe auth.key extractors to key and update later Flowise injection references.");
            normalize.addActionListener(event -> normalizeSelectedFlows());
            JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            controls.add(analyze);
            controls.add(normalize);
            contract.add(controls, BorderLayout.SOUTH);
            panel.add(contract, BorderLayout.CENTER);
            return panel;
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
            MessageDialogs.showMessageDialog(this, message, "Auth flow normalization",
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
            targetRetryPolicy.addActionListener(event -> refreshAnalysis());
            stateTtlSeconds.addChangeListener(event -> refreshAnalysis());
            injectionRules.setChangeListener(this::refreshAnalysis);
        }

        private void refreshAnalysis() {
            AuthProviderFlowAnalysis analysis;
            try {
                analysis = analysis();
            } catch (IllegalArgumentException exception) {
                contractSummary.setForeground(errorColor());
                contractSummary.setText("ERROR: " + exception.getMessage());
                return;
            }
            injectionRules.setSuggestions(analysis.outputKeys(), analysis.suggestions());
            contractSummary.setForeground(analysis.hasErrors()
                    ? errorColor()
                    : javax.swing.UIManager.getColor("TextArea.foreground"));
            contractSummary.setText(formatAnalysis(analysis));
            contractSummary.setCaretPosition(0);
        }

        private Color errorColor() {
            return UiTheme.pick(new Color(180, 45, 45), new Color(255, 125, 125));
        }

        private AuthProviderFlowAnalysis analysis() {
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
                    ((Number) stateTtlSeconds.getValue()).longValue(), keepAliveConfig(), List.of(), liveResend.policy());
        }

        private String formatAnalysis(AuthProviderFlowAnalysis analysis) {
            StringBuilder text = new StringBuilder();
            text.append("Required inputs: ")
                    .append(analysis.requiredInputs().isEmpty() ? "none" : String.join(", ", analysis.requiredInputs()))
                    .append('\n');
            text.append("Produced Auth State: ");
            if (analysis.outputs().isEmpty()) {
                text.append("none\n");
            } else {
                text.append('\n');
                analysis.outputs().forEach(output -> text.append("  ")
                        .append(output.key())
                        .append(" → {{auth.").append(output.key()).append("}}")
                        .append("  [").append(output.purpose()).append(" / ").append(output.stepName()).append("]\n"));
            }
            if (!analysis.suggestions().isEmpty()) {
                text.append("Suggested target rules: ").append(analysis.suggestions().size()).append('\n');
            }
            for (AuthProviderFlowIssue issue : analysis.issues()) {
                text.append(issue.severity() == Severity.ERROR ? "ERROR: " : "WARNING: ")
                        .append(issue.title()).append(" — ").append(issue.detail()).append('\n');
            }
            return text.toString().stripTrailing();
        }

        private String blockingErrors(AuthProviderFlowAnalysis analysis) {
            return analysis.issues().stream()
                    .filter(issue -> issue.severity() == Severity.ERROR)
                    .map(issue -> "• " + issue.title() + ": " + issue.detail())
                    .collect(java.util.stream.Collectors.joining("\n"));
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

        private JTabbedPane buildRuleTabs() {
            JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP);
            tabs.addTab("Injection", injectionRules);
            tabs.addTab("Success", successRules);
            tabs.addTab("Failure", failureRules);
            JPanel keepAlivePanel = new JPanel(new BorderLayout(6, 6));
            javax.swing.JSplitPane split = new javax.swing.JSplitPane(javax.swing.JSplitPane.HORIZONTAL_SPLIT,
                    keepAliveSuccessRules, keepAliveExpiredRules);
            split.setResizeWeight(0.5);
            keepAliveSuccessRules.setBorder(BorderFactory.createTitledBorder("Keep-alive Success"));
            keepAliveExpiredRules.setBorder(BorderFactory.createTitledBorder("Session Expired"));
            keepAlivePanel.add(split, BorderLayout.CENTER);
            tabs.addTab("Keep-alive", keepAlivePanel);
            tabs.addTab("Live extract", liveExtractRules);
            tabs.setToolTipTextAt(3, "Separate from login/refresh. Any Success rule confirms keep-alive; any Session Expired "
                    + "rule (checked first) permits re-authentication. Timeouts and unknown responses keep the state "
                    + "and retry with backoff (30s to 5min).");
            return tabs;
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

        private final DefaultTableModel model;
        private final JTable table;
        private List<AuthInjectionSuggestion> suggestions = List.of();
        private List<String> valueChoices = List.of();
        private Runnable changeListener = () -> { };

        InjectionRulesTablePanel(List<AuthInjectionRule> rules) {
            super(new BorderLayout(6, 6));
            setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
            model = new DefaultTableModel(new Object[]{"Enabled", "Location", "Target", "Value Template", "Mode", "Id"}, 0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return true;
                }

                @Override
                public Class<?> getColumnClass(int columnIndex) {
                    return columnIndex == 0 ? Boolean.class : Object.class;
                }
            };
            table = AccessTables.table(model, "Right-click to add a rule, or use Generate from flow");
            table.getColumnModel().getColumn(1)
                    .setCellEditor(new DefaultCellEditor(new JComboBox<>(new AuthInjectionLocation[]{
                            AuthInjectionLocation.HEADER,
                            AuthInjectionLocation.COOKIE,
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
                    .setCellEditor(new DefaultCellEditor(new JComboBox<>(AuthInjectionMode.values())));
            table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ID_COLUMN));
            RowActions.on(table)
                    .add("Add Bearer header", () -> addPreset(AuthInjectionLocation.HEADER,
                            "Authorization", "Bearer {{auth.accessToken}}"))
                    .add("Add session cookie", () -> addPreset(AuthInjectionLocation.COOKIE, "SESSION", "{{auth.sessionId}}"))
                    .add("Add CSRF header", () -> addPreset(AuthInjectionLocation.HEADER, "X-CSRF-Token", "{{auth.csrfToken}}"))
                    .add("Generate from flow", this::addSuggestedRules).group(dev.nquangit.corestra.ui.component.MenuGroup.SUGGEST)
                    .add("Add AWS SigV4 signing…", () -> AwsSigV4Form.edit(this, SIGV4_TEMPLATE)
                            .ifPresent(config -> addPreset(AuthInjectionLocation.AWS_SIGV4, "", config)))
                    .item("Edit AWS SigV4 signing…", this::editSigV4)
                    .remove(this::removeSelectedRow)
                    .clearAll("injection rules", this::clearAllRows)
                    .install();

            add(new JScrollPane(table), BorderLayout.CENTER);
            add(buttons(), BorderLayout.SOUTH);
            setRules(rules);
            model.addTableModelListener(event -> changeListener.run());
        }

        private void editSigV4() {
            int row = table.getSelectedRow();
            if (row < 0) return;
            int modelRow = table.convertRowIndexToModel(row);
            if (enumAt(modelRow, 1, AuthInjectionLocation.class, AuthInjectionLocation.HEADER) != AuthInjectionLocation.AWS_SIGV4) {
                MessageDialogs.showMessageDialog(this, "Select an AWS_SIGV4 row first.", "AWS SigV4",
                        javax.swing.JOptionPane.INFORMATION_MESSAGE);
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
        }

        private JPanel buttons() {
            JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            javax.swing.JButton generate = StyledButton.primary("Generate from flow");
            generate.setToolTipText("Add the injection rules suggested by the selected flows' extracted values.");
            generate.addActionListener(event -> addSuggestedRules());
            panel.add(generate);
            panel.add(new JLabel("Right-click the table for presets."));
            return panel;
        }

        private void addPreset(AuthInjectionLocation location, String target, String template) {
            AccessTables.commit(table);
            model.addRow(new Object[]{true, location, target, template, AuthInjectionMode.OVERRIDE, ""});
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
                        && target.equalsIgnoreCase(stringAt(row, 2))) {
                    return true;
                }
            }
            return false;
        }

        private void removeSelectedRow() {
            int row = table.getSelectedRow();
            if (row >= 0) {
                AccessTables.commit(table);
                model.removeRow(table.convertRowIndexToModel(row));
            }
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
