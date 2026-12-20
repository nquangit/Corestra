package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.TotpReuse;
import dev.nquangit.corestra.session.SessionAction;
import dev.nquangit.corestra.session.SessionAuthenticationResult;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnabledToggle;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UniqueLabels;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.ui.session.SessionActionMenu;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class AuthProfilesPanel extends JPanel implements AccessTabPanel {
    private static final DateTimeFormatter STATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    private static final int ID_COLUMN = 5;
    private final AccessUiController controller;
    private final DefaultTableModel tableModel;
    private final JTable table;
    private boolean editingEnabled = true;

    AuthProfilesPanel(AccessUiController controller) {
        super(new BorderLayout(0, 4));
        this.controller = controller;
        tableModel = new DefaultTableModel(new Object[]{"Name", "Role", "Provider", "Auth State", "Enabled", "Id"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }

            @Override
            public Class<?> getColumnClass(int column) {
                return column == 4 ? Boolean.class : Object.class;
            }
        };
        table = AccessTables.table(tableModel, "Right-click to add an auth profile (one per real actor)");
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        table.getColumnModel().getColumn(3).setCellRenderer(StatusPill.renderer(
                value -> value instanceof AuthStateLabel state ? state.tone() : UiPalette.Tone.MUTED, String::valueOf));
        table.getColumnModel().removeColumn(table.getColumnModel().getColumn(ID_COLUMN));
        RowActions actions = RowActions.on(table)
                .add("Add profile", whenEditable(() -> openEditor(null)))
                .edit(whenEditable(() -> selectedProfile().ifPresent(this::openEditor)))
                .item("Duplicate", whenEditable(() -> duplicate(false))).hiddenWhen(this::anonymousSelected)
                .item("Duplicate as blank template", whenEditable(() -> duplicate(true))).hiddenWhen(this::anonymousSelected)
                .item("Auth actions…", () -> selectedProfile().ifPresent(this::showSessionActions))
                .group(MenuGroup.RUN).hiddenWhen(this::anonymousSelected)
                .item("Clear auth state", whenEditable(() -> selectedProfile().ifPresent(this::clearState))).group(MenuGroup.DELETE)
                .hiddenWhen(this::anonymousSelected)
                .remove("Delete", whenEditable(() -> selectedProfile().ifPresent(this::deleteProfile))).hiddenWhen(this::anonymousSelected)
                .clearAll("auth profiles", whenEditable(this::deleteAllProfiles))
                .install();
        EnabledToggle.install(table, 4, "Auth Profile", () -> editingEnabled, AuthenticationPanel.LOCKED,
                modelRow -> controller.authProfile((String) tableModel.getValueAt(modelRow, ID_COLUMN)).map(this::toggleRow),
                this::refresh);
        add(actions.headerBar("Auth Profiles"), BorderLayout.NORTH);
        add(EmptyHint.wrap(table, "No auth profiles yet. Add one per real user (actor).",
                EmptyHint.action("+ Add profile", whenEditable(() -> openEditor(null)))), BorderLayout.CENTER);
        refresh();
    }

    private EnabledToggle.Row toggleRow(AuthProfile profile) {
        return EnabledToggle.row(profile.name(), profile.enabled(), () -> disableConsequences(controller, profile),
                enabled -> controller.saveAuthProfile(profile.id(), AuthProfileFormModel.from(profile).withEnabled(enabled)));
    }

    static List<String> disableConsequences(AccessUiController controller, AuthProfile profile) {
        return DisableConsequences.profile(profile, controller.dataProfiles(), controller.testCases(),
                controller::linkedSessionNames);
    }

    private boolean anonymousSelected() {
        return selectedProfile().map(AuthProfile::anonymous).orElse(false);
    }

    private Runnable whenEditable(Runnable action) {
        return () -> {
            if (editingEnabled) {
                action.run();
            } else {
                Toast.show(table, AuthenticationPanel.LOCKED);
            }
        };
    }

    private void duplicate(boolean blankValues) {
        selectedProfile().ifPresent(profile -> {
            try {
                AuthProfile copy = controller.duplicateAuthProfile(profile.id(), blankValues);
                refresh();
                AccessTables.selectId(table, ID_COLUMN, copy.id());
                openEditor(copy);
            } catch (IllegalArgumentException | IllegalStateException exception) {
                showEditError(exception);
            }
        });
    }

    private void showSessionActions(AuthProfile profile) {
        java.awt.Rectangle cell = table.getCellRect(table.getSelectedRow(), 0, true);
        actionMenu(profile, () -> clearState(profile), () -> {
        }).ifPresent(menu -> menu.show(table, cell.x + 16, cell.y + cell.height));
    }

    /**
     * The session action menu for {@code profile}; {@code onClear} handles Clear, {@code afterRun} runs on the EDT after
     * an action finished (its result is shown as a toast).
     */
    private java.util.Optional<javax.swing.JPopupMenu> actionMenu(AuthProfile profile, Runnable onClear, Runnable afterRun) {
        AccessUiController.SessionActions actions = controller.sessionActions().orElse(null);
        if (actions == null) return java.util.Optional.empty();
        return java.util.Optional.of(SessionActionMenu.popup(actions.problems(profile.id()), action -> {
            if (action == SessionAction.CLEAR) {
                onClear.run();
                return;
            }
            new SwingWorker<SessionAuthenticationResult, Void>() {
                @Override
                protected SessionAuthenticationResult doInBackground() {
                    return actions.run(profile.id(), action);
                }

                @Override
                protected void done() {
                    String text;
                    try {
                        text = SessionActionMenu.describe(action, get());
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        text = action.label() + " was interrupted";
                    } catch (java.util.concurrent.ExecutionException exception) {
                        Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                        text = action.label() + " failed: " + cause.getMessage();
                    }
                    refresh();
                    Toast.show(table, ChooserPopup.clip(text, 160));
                    afterRun.run();
                }
            }.execute();
        }));
    }

    private boolean clearState(AuthProfile profile) {
        int result = MessageDialogs.showConfirmDialog(this,
                "Clear cached auth variables, headers, cookies, and expiry for \"" + profile.name()
                        + "\"? Credentials will be preserved.",
                "Clear Auth State", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            try {
                controller.clearAuthProfileState(profile.id());
                refresh();
                return true;
            } catch (IllegalArgumentException | IllegalStateException exception) {
                showEditError(exception);
            }
        }
        return false;
    }

    private void openEditor(AuthProfile existing) {
        openEditor(existing, null);
    }

    /** Opens the Auth Profile drawer; saved on close or with the save hotkey. {@code section} null = General. */
    private void openEditor(AuthProfile existing, String section) {
        if (existing != null && existing.anonymous()) {
            openAnonymous(existing);
            return;
        }
        AuthProfileFormPanel form = new AuthProfileFormPanel(controller.authProviderOptions(), existing == null
                ? null
                : AuthProfileFormModel.from(existing));
        String[] savedId = {existing == null ? "" : existing.id()};
        AuthProfileFormModel opened = form.toModelOrNull();
        List<Object> baseline = new ArrayList<>(List.of(fingerprint(opened)));
        RecordDrawer drawer = new RecordDrawer(controller,
                () -> !fingerprint(form.toModelOrNull()).equals(baseline.getFirst()), () -> {
            try {
                AuthProfileFormModel model = form.toModel();
                // State tables the user did not touch take the latest stored state (logins may run meanwhile).
                AuthProfile latest = savedId[0].isEmpty() ? null : controller.authProfile(savedId[0]).orElse(null);
                if (latest != null && opened != null && sameState(model, opened)) model = withStateOf(model, latest);
                AuthProfile saved = controller.saveAuthProfile(savedId[0], model);
                savedId[0] = saved.id();
                baseline.set(0, fingerprint(form.toModelOrNull()));
                refresh();
                return null;
            } catch (IllegalArgumentException | IllegalStateException exception) {
                return exception.getMessage();
            }
        }, form::setLocked);
        Drawer.Handle[] handle = new Drawer.Handle[1];
        JButton authActions = StyledButton.success("Auth actions ▾");
        authActions.setToolTipText("Login, refresh, validate, keep-alive or expire this user's session (saves first)");
        authActions.setEnabled(existing != null);
        authActions.addActionListener(event -> {
            if (!drawer.saveIfChanged(authActions)) return;
            controller.authProfile(savedId[0]).ifPresent(profile -> actionMenu(profile, () -> {
                if (clearState(profile)) reopen(handle[0], savedId[0], "Auth variables");
            }, () -> reopen(handle[0], savedId[0], "Auth variables"))
                    .ifPresentOrElse(menu -> menu.show(authActions, 0, authActions.getHeight()),
                            () -> Toast.warn(authActions, "Auth actions are not available yet")));
        });
        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        header.setOpaque(false);
        EnabledToggle.confirmUntick(form.enabled, () -> savedId[0].isEmpty() ? null : controller.authProfile(savedId[0])
                .filter(AuthProfile::enabled)
                .map(stored -> EnabledToggle.disableMessage("Auth Profile", stored.name(), disableConsequences(controller, stored)))
                .orElse(null));
        header.add(form.enabled);
        header.add(authActions);
        header.add(drawer.statePill());
        Drawer.Spec spec = new Drawer.Spec(existing == null ? "New Auth Profile" : existing.name()).key("access.authProfile")
                .header(header)
                .sections(form.sections())
                .footerText(RecordDrawer.footer())
                .width(0.65, 520, 1100);
        if (existing == null) {
            JButton create = StyledButton.primary("Create");
            create.setToolTipText("Create this Auth Profile and close");
            create.addActionListener(event -> {
                if (savedId[0].isEmpty() && !drawer.saveNow(create, true)) return;
                if (handle[0] != null) handle[0].close();
            });
            spec.footerButtons(create);
        }
        handle[0] = drawer.open(table, spec, form.pages(), () -> form.totpCredentials.setLive(false));
        form.totpCredentials.setLive(true); // ticks only while the TOTP page is on screen
        if (section != null) handle[0].select(section);
    }

    /**
     * An Auth Provider's Anonymous profile: read-only (name, provider, what sending as it removes); only Enabled
     * changes, saved at once.
     */
    private void openAnonymous(AuthProfile profile) {
        String provider = controller.authProvider(profile.anonymousOf()).map(AuthProvider::name).orElse("(deleted provider)");
        JCheckBox enabled = new JCheckBox("Enabled", profile.enabled());
        EnabledToggle.confirmUntick(enabled, () -> controller.authProfile(profile.id()).filter(AuthProfile::enabled)
                .map(stored -> EnabledToggle.disableMessage("Auth Profile", stored.name(), disableConsequences(controller, stored)))
                .orElse(null));
        enabled.addActionListener(event -> controller.authProfile(profile.id()).ifPresent(stored -> {
            try {
                controller.saveAuthProfile(stored.id(), AuthProfileFormModel.from(stored).withEnabled(enabled.isSelected()));
                refresh();
            } catch (IllegalArgumentException | IllegalStateException exception) {
                showEditError(exception);
            }
        }));
        List<String> lines = new ArrayList<>();
        lines.add("Provider: " + provider);
        lines.add("Role: " + profile.role());
        lines.add("");
        lines.add("Sending as this profile removes auth instead of adding it; it never logs in and keeps no session.");
        lines.addAll(dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer.identityScrubber(null,
                controller.authProvider(profile.anonymousOf()).orElse(null)).describe());
        lines.add("");
        lines.add("Managed by Auth Provider '" + provider + "': its name and removals follow the provider. "
                + "Delete the provider to remove this profile.");
        WrappedText body = new WrappedText(String.join("\n", lines), 620);
        body.setBorder(javax.swing.BorderFactory.createEmptyBorder(8, 10, 8, 10));
        Drawer.open(table, new Drawer.Spec(profile.name()).key("access.authProfile")
                .header(enabled)
                .body(body)
                .footerText("Read-only · Enabled saves at once")
                .width(0.5, 420, 800));
    }

    /** After an auth action the stored state changed: show it by reopening the drawer (nothing unsaved is left). */
    private void reopen(Drawer.Handle handle, String profileId, String section) {
        if (handle == null || !handle.isOpen()) return;
        handle.dispose();
        controller.authProfile(profileId).ifPresent(profile -> openEditor(profile, section));
    }

    private static List<Object> fingerprint(AuthProfileFormModel m) {
        if (m == null) return List.of("invalid");
        return List.of(m.name(), m.role(), m.providerId(), m.enabled(), m.credentials(), m.variables(), m.headers(),
                m.cookies(), m.expiresAtEpochMillis(), m.lastUpdatedAtEpochMillis(), m.totpReuse());
    }

    private static boolean sameState(AuthProfileFormModel a, AuthProfileFormModel b) {
        return a.variables().equals(b.variables()) && a.headers().equals(b.headers()) && a.cookies().equals(b.cookies())
                && a.expiresAtEpochMillis() == b.expiresAtEpochMillis();
    }

    private static AuthProfileFormModel withStateOf(AuthProfileFormModel m, AuthProfile latest) {
        return new AuthProfileFormModel(m.name(), m.role(), m.providerId(), m.enabled(), m.credentials(),
                latest.state().variables(), latest.state().headers(), latest.state().cookies(),
                latest.state().expiresAtEpochMillis(), latest.state().lastUpdatedAtEpochMillis(), m.totpReuse());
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
        // Anonymous profiles belong to their Auth Provider: they stay until it is deleted.
        BulkDelete.each(this, "Cannot delete Auth Profile",
                controller.authProfiles().stream().filter(profile -> !profile.anonymous()).toList(), AuthProfile::name,
                profile -> controller.deleteAuthProfile(profile.id()));
        refresh();
    }

    private java.util.Optional<AuthProfile> selectedProfile() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return java.util.Optional.empty();
        }
        int modelRow = table.convertRowIndexToModel(row);
        String id = (String) tableModel.getValueAt(modelRow, ID_COLUMN);
        return controller.authProfile(id);
    }

    @Override
    public void refreshUi() {
        refresh();
    }

    void setEditingEnabled(boolean enabled) {
        editingEnabled = enabled;
        table.setEnabled(enabled); // greyed while locked; actions explain why they are ignored
    }

    private void showEditError(RuntimeException exception) {
        MessageDialogs.showMessageDialog(this, exception.getMessage(),
                "Cannot edit Auth Profile", JOptionPane.ERROR_MESSAGE);
    }

    private void refresh() {
        String selected = selectedProfile().map(AuthProfile::id).orElse("");
        tableModel.setRowCount(0);
        List<AuthProfile> profiles = controller.authProfiles();
        for (AuthProfile profile : profiles) {
            tableModel.addRow(new Object[]{
                    profile.name(),
                    profile.role(),
                    providerName(profile.providerId()),
                    authState(profile, System.currentTimeMillis()),
                    profile.enabled(),
                    profile.id()});
        }
        if (!selected.isEmpty()) AccessTables.selectId(table, ID_COLUMN, selected);
    }

    private String providerName(String providerId) {
        if (AuthProfile.MANUAL_PROVIDER_ID.equals(providerId)) return "Manual";
        if (providerId.startsWith(AuthProfile.ANONYMOUS_PROVIDER_PREFIX))
            return "Anonymous · " + providerName(providerId.substring(AuthProfile.ANONYMOUS_PROVIDER_PREFIX.length()));
        return controller.authProviders().stream()
                .filter(provider -> provider.id().equals(providerId))
                .map(AuthProvider::name)
                .findFirst()
                .orElse("Missing provider");
    }

    /** Auth State cell: the text keeps the timestamp, the tone says valid / expired / not acquired. */
    record AuthStateLabel(String text, UiPalette.Tone tone) {
        @Override
        public String toString() {
            return text;
        }
    }

    static AuthStateLabel authState(AuthProfile profile, long now) {
        if (AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId())) return new AuthStateLabel("Manual", UiPalette.Tone.MUTED);
        if (profile.anonymous()) return new AuthStateLabel("Anonymous · no session", UiPalette.Tone.MUTED);
        long expiresAt = profile.state().expiresAtEpochMillis();
        if (profile.state().lastUpdatedAtEpochMillis() == 0L) return new AuthStateLabel("Not acquired", UiPalette.Tone.MUTED);
        if (expiresAt == 0L) return new AuthStateLabel("Valid · expiry unknown", UiPalette.Tone.INFO);
        String timestamp = STATE_TIME.format(Instant.ofEpochMilli(expiresAt));
        return expiresAt <= now ? new AuthStateLabel("Expired " + timestamp, UiPalette.Tone.BAD)
                : new AuthStateLabel("Valid until " + timestamp, UiPalette.Tone.OK);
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

    /** The drawer's pages: General, Credentials, TOTP, Auth variables, Headers, Cookies. */
    static final class AuthProfileFormPanel extends JPanel {
        private final JTextField name = new JTextField(28);
        private final JTextField role = new JTextField(28);
        private final JComboBox<AuthProviderOption> provider = new JComboBox<>();
        final JCheckBox enabled = new JCheckBox("Enabled", true);
        private final KeyValueTablePanel credentials;
        final TotpCredentialsPanel totpCredentials;
        private final KeyValueTablePanel variables;
        private final KeyValueTablePanel headers;
        private final KeyValueTablePanel cookies;
        private final JComboBox<String> totpReuse = new JComboBox<>(new String[]{
                "Project default", "Wait for a fresh code", "Allow reuse"});
        private final long expiresAtEpochMillis;
        private final long lastUpdatedAtEpochMillis;
        private final List<Drawer.Section> sections;
        private final List<JComponent> pages = new ArrayList<>();

        AuthProfileFormPanel(List<AuthProviderOption> providerOptions, AuthProfileFormModel model) {
            super(new BorderLayout());
            AuthProfileFormModel initial = model == null
                    ? new AuthProfileFormModel("New Auth Profile", "", true, java.util.Map.of(), java.util.Map.of(), java.util.Map.of())
                    : model;
            enabled.setOpaque(false);
            name.setText(initial.name());
            role.setText(initial.role());
            enabled.setSelected(initial.enabled());
            totpReuse.setSelectedItem(totpReuseLabel(initial.totpReuse()));
            totpReuse.setToolTipText(Tooltips.text("Wait when a server blocks an already-used code; allow reuse when it accepts "
                    + "the same code within the current time window."));
            configureProviderOptions(providerOptions, initial.providerId());
            java.util.Map<Boolean, java.util.Map<String, String>> split = splitTotp(initial.credentials());
            credentials = new KeyValueTablePanel(split.get(false), "credentials.");
            totpCredentials = new TotpCredentialsPanel(split.get(true));
            variables = new KeyValueTablePanel(initial.variables(), "auth.");
            headers = new KeyValueTablePanel(initial.headers(), "auth.header.");
            cookies = new KeyValueTablePanel(initial.cookies(), "auth.cookie.");
            expiresAtEpochMillis = initial.expiresAtEpochMillis();
            lastUpdatedAtEpochMillis = initial.lastUpdatedAtEpochMillis();
            provider.setToolTipText("The Auth Provider whose flows log this user in; Manual = values below only");

            JComponent general = RecordDrawer.page(Section.stack(Section.of("General", null,
                    RecordDrawer.form("Name", name, "Role", role, "Provider", provider))), null);
            JComponent credentialsPage = RecordDrawer.page(new WrappedText("Per-user login inputs. Auth flows read them as "
                    + "credentials.username, credentials.password and similar keys."), credentials);
            JComponent totpPage = RecordDrawer.page(Section.stack(Section.of("Code reuse", null,
                    RecordDrawer.form("Code reuse", totpReuse))), totpCredentials);
            JComponent variablesPage = RecordDrawer.page(new WrappedText("Cached or extracted auth state such as accessToken,"
                    + " refreshToken, csrfToken or sessionId. The next login overwrites edited values."), variables);
            JComponent headersPage = RecordDrawer.page(new WrappedText("Auth state headers ({{auth.header.<name>}})."), headers);
            JComponent cookiesPage = RecordDrawer.page(new WrappedText("Auth state cookies ({{auth.cookie.<name>}})."), cookies);
            sections = List.of(
                    new Drawer.Section("General", null, general),
                    new Drawer.Section("Credentials", () -> count(credentials.values().size()), credentialsPage),
                    new Drawer.Section("TOTP", () -> count(totpCredentials.values().size()), totpPage),
                    new Drawer.Section("Auth variables", () -> count(variables.values().size()), variablesPage),
                    new Drawer.Section("Headers", () -> count(headers.values().size()), headersPage),
                    new Drawer.Section("Cookies", () -> count(cookies.values().size()), cookiesPage));
            sections.forEach(section -> pages.add((JComponent) section.component()));
        }

        private static String count(int n) {
            return n == 0 ? null : String.valueOf(n);
        }

        List<Drawer.Section> sections() {
            return sections;
        }

        List<JComponent> pages() {
            return pages;
        }

        void setLocked(boolean locked) {
            for (JComponent page : pages) setTreeEnabled(page, !locked);
            enabled.setEnabled(!locked);
        }

        private static void setTreeEnabled(Component root, boolean value) {
            root.setEnabled(value);
            if (root instanceof java.awt.Container container) {
                for (Component child : container.getComponents()) setTreeEnabled(child, value);
            }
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

        /** {@link #toModel()}, or null while the form is invalid. */
        AuthProfileFormModel toModelOrNull() {
            try {
                return toModel();
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                return null;
            }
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
                if (Objects.equals(provider.getItemAt(index).id(), selectedProviderId)) {
                    provider.setSelectedIndex(index);
                    return;
                }
            }
        }

        private String selectedProviderId() {
            Object selected = provider.getSelectedItem();
            return selected instanceof AuthProviderOption option
                    ? option.id()
                    : dev.nquangit.corestra.auth.AuthProfile.MANUAL_PROVIDER_ID;
        }
    }
}
