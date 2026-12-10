package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.UniqueLabels;

import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.access.auth.AuthProvider;
import dev.nquangit.corestra.access.auth.TotpReuse;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.RowActions;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

final class AuthProfilesPanel extends JPanel implements AccessTabPanel {
    private static final DateTimeFormatter STATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    private final AccessUiController controller;
    private final DefaultTableModel tableModel;
    private final JTable table;
    private boolean editingEnabled = true;

    AuthProfilesPanel(AccessUiController controller) {
        super(new BorderLayout(8, 8));
        this.controller = controller;
        tableModel = new DefaultTableModel(new Object[]{"Name", "Role", "Provider", "Auth State", "Enabled", "Id"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = AccessTables.table(tableModel, "Right-click to add an auth profile (one per real actor)");
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(5));
        RowActions.on(table)
                .add("Add profile", whenEditable(() -> showEditor(null)))
                .edit(whenEditable(() -> selectedProfile().ifPresent(this::showEditor)))
                .item("Duplicate", whenEditable(() -> duplicate(false)))
                .item("Duplicate as blank template", whenEditable(() -> duplicate(true)))
                .item("Clear auth state", whenEditable(() -> selectedProfile().ifPresent(this::clearState))).group(dev.nquangit.corestra.ui.component.MenuGroup.DELETE)
                .remove("Delete", whenEditable(() -> selectedProfile().ifPresent(this::deleteProfile)))
                .clearAll("auth profiles", whenEditable(this::deleteAllProfiles))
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

    private void duplicate(boolean blankValues) {
        selectedProfile().ifPresent(profile -> AccessTables.duplicate(table, 5, "Auth Profile",
                () -> controller.duplicateAuthProfile(profile.id(), blankValues).id(), this::refresh));
    }

    private void clearState(AuthProfile profile) {
        int result = MessageDialogs.showConfirmDialog(this,
                "Clear cached auth variables, headers, cookies, and expiry for \"" + profile.name()
                        + "\"? Credentials will be preserved.",
                "Clear Auth State", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            try {
                controller.clearAuthProfileState(profile.id());
                refresh();
            } catch (IllegalArgumentException | IllegalStateException exception) {
                showEditError(exception);
            }
        }
    }

    private void showEditor(AuthProfile existing) {
        AuthProfileFormPanel form = new AuthProfileFormPanel(controller.authProviderOptions(), existing == null
                ? null
                : AuthProfileFormModel.from(existing));
        while (FormDialogs.showForm(this, form, existing == null ? "Add Auth Profile" : "Edit Auth Profile")) {
            try {
                controller.saveAuthProfile(existing == null ? "" : existing.id(), form.toModel());
                refresh();
                return;
            } catch (IllegalArgumentException | IllegalStateException exception) {
                MessageDialogs.showMessageDialog(this, exception.getMessage(), "Invalid Auth Profile", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void deleteProfile(AuthProfile profile) {
        int result = MessageDialogs.showConfirmDialog(
                this,
                "Delete auth profile \"" + profile.name() + "\"?",
                "Delete Auth Profile",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            try {
                controller.deleteAuthProfile(profile.id());
                refresh();
            } catch (IllegalArgumentException | IllegalStateException exception) {
                showEditError(exception);
            }
        }
    }

    /** Clear all: deletes every profile like Delete does, skipping refused ones. */
    void deleteAllProfiles() {
        BulkDelete.each(this, "Cannot delete Auth Profile", controller.authProfiles(), AuthProfile::name,
                profile -> controller.deleteAuthProfile(profile.id()));
        refresh();
    }

    private java.util.Optional<AuthProfile> selectedProfile() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return java.util.Optional.empty();
        }
        int modelRow = table.convertRowIndexToModel(row);
        String id = (String) tableModel.getValueAt(modelRow, 5);
        return controller.authProfile(id);
    }

    @Override
    public void refreshUi() {
        refresh();
    }

    void setEditingEnabled(boolean enabled) {
        editingEnabled = enabled;
    }

    private void showEditError(RuntimeException exception) {
        MessageDialogs.showMessageDialog(this, exception.getMessage(),
                "Cannot edit Auth Profile", JOptionPane.ERROR_MESSAGE);
    }

    private void refresh() {
        tableModel.setRowCount(0);
        List<AuthProfile> profiles = controller.authProfiles();
        for (AuthProfile profile : profiles) {
            tableModel.addRow(new Object[]{
                    profile.name(),
                    profile.role(),
                    providerName(profile.providerId()),
                    authStateLabel(profile),
                    profile.enabled(),
                    profile.id()});
        }
    }

    private String providerName(String providerId) {
        if (AuthProfile.MANUAL_PROVIDER_ID.equals(providerId)) return "Manual";
        return controller.authProviders().stream()
                .filter(provider -> provider.id().equals(providerId))
                .map(AuthProvider::name)
                .findFirst()
                .orElse("Missing provider");
    }

    private static String authStateLabel(AuthProfile profile) {
        if (AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId())) return "Manual";
        long expiresAt = profile.state().expiresAtEpochMillis();
        if (profile.state().lastUpdatedAtEpochMillis() == 0L) return "Not acquired";
        if (expiresAt == 0L) return "Expiry unknown";
        String timestamp = STATE_TIME.format(Instant.ofEpochMilli(expiresAt));
        return expiresAt <= System.currentTimeMillis() ? "Expired " + timestamp : "Valid until " + timestamp;
    }

    /** Partitions stored credentials: true → TOTP (otpauth URI values), false → plain values. */
    static java.util.Map<Boolean, java.util.Map<String, String>> splitTotp(java.util.Map<String, String> credentials) {
        java.util.Map<Boolean, java.util.Map<String, String>> split = java.util.Map.of(
                true, new java.util.LinkedHashMap<>(), false, new java.util.LinkedHashMap<>());
        credentials.forEach((key, value) -> split.get(
                dev.nquangit.corestra.http.transform.Totp.isUri(value)).put(key, value));
        return split;
    }

    /** Joins both credential tabs; a key may live in only one of them. */
    static java.util.Map<String, String> mergeCredentials(java.util.Map<String, String> plain,
                                                          java.util.Map<String, String> totp) {
        java.util.LinkedHashMap<String, String> merged = new java.util.LinkedHashMap<>(plain);
        totp.forEach((key, value) -> {
            if (merged.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException("Credential '" + key + "' is defined in both Credentials and TOTP");
            }
        });
        return merged;
    }

    private static final class AuthProfileFormPanel extends JPanel {
        private final JTextField name = new JTextField();
        private final JTextField role = new JTextField();
        private final JComboBox<AuthProviderOption> provider = new JComboBox<>();
        private final JCheckBox enabled = new JCheckBox("Enabled", true);
        private final KeyValueTablePanel credentials;
        private final TotpCredentialsPanel totpCredentials;
        private final KeyValueTablePanel variables;
        private final KeyValueTablePanel headers;
        private final KeyValueTablePanel cookies;
        private final JComboBox<String> totpReuse = new JComboBox<>(new String[]{
                "Project default", "Wait for a fresh code", "Allow reuse"});
        private final long expiresAtEpochMillis;
        private final long lastUpdatedAtEpochMillis;

        AuthProfileFormPanel(List<AuthProviderOption> providerOptions, AuthProfileFormModel model) {
            super(new BorderLayout(8, 8));
            AuthProfileFormModel initial = model == null
                    ? new AuthProfileFormModel("New Auth Profile", "", true, java.util.Map.of(), java.util.Map.of(), java.util.Map.of())
                    : model;
            name.setText(initial.name());
            role.setText(initial.role());
            enabled.setSelected(initial.enabled());
            totpReuse.setSelectedItem(totpReuseLabel(initial.totpReuse()));
            totpReuse.setToolTipText("Wait when a server blocks an already-used code; allow reuse when it accepts "
                    + "the same code within the current time window.");
            configureProviderOptions(providerOptions, initial.providerId());
            java.util.Map<Boolean, java.util.Map<String, String>> split = splitTotp(initial.credentials());
            credentials = new KeyValueTablePanel(split.get(false), "credentials.");
            totpCredentials = new TotpCredentialsPanel(split.get(true));
            variables = new KeyValueTablePanel(initial.variables(), "auth.");
            headers = new KeyValueTablePanel(initial.headers(), "auth.header.");
            cookies = new KeyValueTablePanel(initial.cookies(), "auth.cookie.");
            expiresAtEpochMillis = initial.expiresAtEpochMillis();
            lastUpdatedAtEpochMillis = initial.lastUpdatedAtEpochMillis();

            JPanel fields = new JPanel(new GridLayout(0, 4, 6, 6));
            fields.add(new JLabel("Name"));
            fields.add(name);
            fields.add(new JLabel(""));
            fields.add(enabled);
            fields.add(new JLabel("Role"));
            fields.add(role);
            fields.add(new JLabel("Provider"));
            fields.add(provider);

            add(fields, BorderLayout.NORTH);
            add(buildValueTabs(), BorderLayout.CENTER);
            setPreferredSize(new Dimension(760, 460));
        }

        AuthProfileFormModel toModel() {
            return new AuthProfileFormModel(
                    name.getText(),
                    role.getText(),
                    selectedProviderId(),
                    enabled.isSelected(),
                    mergeCredentials(credentials.values(), totpCredentials.values()),
                    variables.values(),
                    headers.values(),
                    cookies.values(),
                    expiresAtEpochMillis,
                    lastUpdatedAtEpochMillis,
                    selectedTotpReuse());
        }

        private JTabbedPane buildValueTabs() {
            JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP);
            credentials.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
            variables.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
            headers.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
            cookies.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
            tabs.addTab("Credentials", credentials);
            tabs.setToolTipTextAt(0, "Per-user login inputs. Auth flows can read them as credentials.username, credentials.password, and similar keys.");
            totpCredentials.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
            JPanel totpTab = new JPanel(new BorderLayout(0, 6));
            JPanel reuseRow = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
            JLabel reuseLabel = new JLabel("Code reuse");
            reuseLabel.setLabelFor(totpReuse);
            reuseLabel.setToolTipText(totpReuse.getToolTipText());
            reuseRow.add(reuseLabel);
            reuseRow.add(totpReuse);
            totpTab.add(reuseRow, BorderLayout.NORTH);
            totpTab.add(totpCredentials, BorderLayout.CENTER);
            tabs.addTab("TOTP", totpTab);
            tabs.setToolTipTextAt(1, "Time-based one-time password secrets; live codes are shown only while this tab is open.");
            tabs.addChangeListener(event -> totpCredentials.setLive(tabs.getSelectedComponent() == totpTab));
            tabs.addTab("Auth Variables", variables);
            tabs.setToolTipTextAt(2, "Cached/extracted auth state such as accessToken, refreshToken, csrfToken, or sessionId.");
            tabs.addTab("Headers", headers);
            tabs.addTab("Cookies", cookies);
            return tabs;
        }

        private TotpReuse selectedTotpReuse() {
            String selected = (String) totpReuse.getSelectedItem();
            if ("Wait for a fresh code".equals(selected)) return TotpReuse.WAIT_FOR_FRESH;
            if ("Allow reuse".equals(selected)) return TotpReuse.ALLOW_REUSE;
            return TotpReuse.PROJECT_DEFAULT;
        }

        private static String totpReuseLabel(TotpReuse value) {
            return switch (value) {
                case WAIT_FOR_FRESH -> "Wait for a fresh code";
                case ALLOW_REUSE -> "Allow reuse";
                case PROJECT_DEFAULT -> "Project default";
            };
        }

        private void configureProviderOptions(List<AuthProviderOption> providerOptions, String selectedProviderId) {
            ArrayList<AuthProviderOption> options = new ArrayList<>(
                    providerOptions == null || providerOptions.isEmpty()
                            ? List.of(AuthProviderOption.manual())
                            : providerOptions);
            boolean hasSelected = options.stream().anyMatch(option -> option.id().equals(selectedProviderId));
            if (!hasSelected && selectedProviderId != null && !selectedProviderId.isBlank()) {
                options.add(new AuthProviderOption(selectedProviderId, "Missing provider"));
            }
            List<String> labels = UniqueLabels.of(options.stream().map(AuthProviderOption::label).toList());
            for (int index = 0; index < options.size(); index++) {
                provider.addItem(new AuthProviderOption(options.get(index).id(), labels.get(index)));
            }
            for (int index = 0; index < provider.getItemCount(); index++) {
                if (provider.getItemAt(index).id().equals(selectedProviderId)) {
                    provider.setSelectedIndex(index);
                    return;
                }
            }
        }

        private String selectedProviderId() {
            Object selected = provider.getSelectedItem();
            return selected instanceof AuthProviderOption option
                    ? option.id()
                    : dev.nquangit.corestra.access.auth.AuthProfile.MANUAL_PROVIDER_ID;
        }
    }
}
