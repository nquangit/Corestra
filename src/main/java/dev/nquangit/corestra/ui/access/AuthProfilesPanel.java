package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.TotpReuse;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.session.SessionAction;
import dev.nquangit.corestra.http.cookie.CookieJar;
import dev.nquangit.corestra.session.SessionAuthenticationResult;
import dev.nquangit.corestra.session.StateEntry;
import dev.nquangit.corestra.ui.component.BulkDelete;
import dev.nquangit.corestra.ui.component.ActorAvatar;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.EnabledToggle;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.util.UniqueLabels;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.ui.session.SessionActionMenu;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.DefaultListModel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

final class AuthProfilesPanel extends JPanel implements AccessTabPanel {
    private static final DateTimeFormatter STATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    private final AccessUiController controller;
    private final javax.swing.JComponent tabActions;
    private final DefaultListModel<Object> listModel = new DefaultListModel<>();
    private final JList<Object> list;
    private boolean editingEnabled = true;
    /** User preferences: last used layout ({@code cards} | {@code rows}, absent = cards) and folded group keys. */
    static final String LAYOUT_PREF = "corestra.authProfiles.layout";
    static final String COLLAPSED_PREF = "corestra.authProfiles.collapsed";
    private final java.util.Set<String> collapsed = new java.util.LinkedHashSet<>();
    private boolean cardLayout = true;
    private java.util.function.BiConsumer<String, String> prefWriter = (key, value) -> { };
    private java.util.function.Consumer<String> sessionOpener;
    private java.util.function.BiConsumer<java.awt.Component, String> liveTraffic;
    private final java.awt.CardLayout views = new java.awt.CardLayout();
    private final JPanel viewHost = new JPanel(views);
    private final ProfileCardGroups cards;
    private final FilterField filterField = new FilterField("Filter profiles", this, text -> refresh());
    private final JLabel hidden = new JLabel();
    private final dev.nquangit.corestra.ui.component.StyledButton layoutButton =
            dev.nquangit.corestra.ui.component.StyledButton.icon("☰", "Show as rows");

    AuthProfilesPanel(AccessUiController controller) {
        super(new BorderLayout(0, 4));
        this.controller = controller;
        list = new JList<>(listModel) {
            @Override public void setFixedCellHeight(int height) {
                super.setFixedCellHeight(-1); // group headings and actor rows intentionally have different heights
            }

            // A press on one folds or unfolds its group.
            private boolean onHeading;

            @Override protected void processMouseEvent(MouseEvent event) {
                if (event.getID() == MouseEvent.MOUSE_PRESSED) onHeading = false;
                int index = locationToIndex(event.getPoint());
                Rectangle cell = index < 0 ? null : getCellBounds(index, index);
                if (cell != null && cell.contains(event.getPoint()) && listModel.get(index) instanceof ProfileRows.Header header) {
                    if (event.isPopupTrigger()) headingMenu(header).show(this, event.getX(), event.getY());
                    else if (event.getID() == MouseEvent.MOUSE_PRESSED && javax.swing.SwingUtilities.isLeftMouseButton(event)) {
                        onHeading = true;
                        toggleGroup(header.key());
                    }
                    return;
                }
                super.processMouseEvent(event);
            }

            @Override protected void processMouseMotionEvent(MouseEvent event) {
                if (onHeading && event.getID() == MouseEvent.MOUSE_DRAGGED) return; // it selects no row on the way
                int index = locationToIndex(event.getPoint());
                Rectangle cell = index < 0 ? null : getCellBounds(index, index);
                boolean heading = cell != null && cell.contains(event.getPoint())
                        && listModel.get(index) instanceof ProfileRows.Header;
                setCursor(heading ? java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR) : null);
                super.processMouseMotionEvent(event);
            }

            @Override public String getToolTipText(MouseEvent event) {
                return dev.nquangit.corestra.ui.component.PaintedHints.inList(this, event.getPoint());
            }
        };
        list.setSelectionModel(new ProfileRows.SelectionModel(listModel));
        list.setCellRenderer(new ProfileRowRenderer());
        list.setToolTipText("");
        for (boolean fold : new boolean[]{true, false}) { // Enter and Space: installActions
            list.getInputMap(WHEN_FOCUSED).put(javax.swing.KeyStroke.getKeyStroke(fold ? "LEFT" : "RIGHT"), "corestra.fold" + fold);
            list.getActionMap().put("corestra.fold" + fold, new javax.swing.AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent event) { foldByKey(fold); }
            });
        }
        RowActions actions = installActions(list);
        tabActions = TabActions.of(actions.headerBar("Auth Profiles"));
        tabActions.add(layoutButton, 0);
        filterField.setToolTipText("Filter by name, role, group or provider");
        tabActions.add(filterField, 0);
        layoutButton.addActionListener(event -> toggleLayout());
        cards = new ProfileCardGroups(this::toggleGroup, this::installActions, this::headingMenu);
        viewHost.add(EmptyHint.wrap(list, "No auth profiles yet. Add one per real user (actor).",
                EmptyHint.action("+ Add profile", whenEditable(() -> openEditor(null)))), "rows");
        javax.swing.JScrollPane cardScroll = new javax.swing.JScrollPane(cards);
        cardScroll.setBorder(javax.swing.BorderFactory.createEmptyBorder());
        viewHost.add(cardScroll, "cards");
        viewHost.add(AccessTables.filteredOut(hidden, filterField), "filteredOut");
        add(viewHost, BorderLayout.CENTER);
        // A palette jump selects in the row list (it holds every shown profile): follow it in the card view.
        list.addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && cardLayout && list.getSelectedValue() instanceof AuthProfile profile) {
                cards.select(profile.id());
            }
        });
        refresh();
    }

    /** Menus, keys and the enabled switch of a profile list (the row list or one group's card list). */
    private RowActions installActions(JList<Object> target) {
        RowActions actions = RowActions.on(target)
                .add("Add profile", whenEditable(() -> openEditor(null)))
                .add("New group…", whenEditable(() -> editGroup("")))
                .edit(() -> { if (!toggleHeading()) whenEditable(() -> selectedProfile().ifPresent(this::openEditor)).run(); })
                .hiddenWhen(() -> selectedProfile().isEmpty())
                .item("Edit group…", whenEditable(() -> editGroup(selectedGroup()))).hiddenWhen(() -> selectedGroup().isEmpty())
                .item("Duplicate", whenEditable(() -> duplicate(false)))
                .item("Duplicate as blank template", whenEditable(() -> duplicate(true)))
                .item("Open session profile", () -> selectedProfile().ifPresent(profile -> sessionOpener.accept(profile.id())))
                .hiddenWhen(() -> sessionOpener == null || selectedInUse().isEmpty())
                .item("Use for live traffic…", () -> selectedProfile().ifPresent(profile -> liveTraffic.accept(this, profile.id())))
                .hiddenWhen(() -> liveTraffic == null || selectedInUse().isEmpty())
                .item("Auth actions…", () -> selectedProfile().ifPresent(this::showSessionActions))
                .group(MenuGroup.RUN).hiddenWhen(() -> selectedInUse().isEmpty())
                .item("Archive", whenEditable(() -> selectedInUse().ifPresent(profile -> setArchived(profile, true))))
                .hiddenWhen(() -> selectedInUse().isEmpty())
                .item("Restore", whenEditable(() -> selectedProfile().ifPresent(profile -> setArchived(profile, false))))
                .hiddenWhen(() -> selectedProfile().filter(AuthProfile::archived).isEmpty())
                .item("Clear auth state", whenEditable(() -> selectedProfile().ifPresent(this::clearState))).group(MenuGroup.DELETE)
                .remove("Delete", whenEditable(() -> selectedProfile().ifPresent(this::deleteProfile)))
                .clearAll("auth profiles", () -> clearable().size(), whenEditable(this::deleteAllProfiles))
                .add("Collapse all groups", this::collapseAll).group(MenuGroup.EDIT).hiddenWhen(() -> !filterField.filter().isEmpty()) // a filter shows every group open
                .add("Expand all groups", this::expandAll).group(MenuGroup.EDIT).hiddenWhen(() -> collapsed.stream().allMatch(ProfileRows.ARCHIVED_KEY::equals))
                .add("Show as cards", this::toggleLayout).group(MenuGroup.EDIT)
                .shownAs(() -> cardLayout ? "Show as rows" : "Show as cards")
                .install();
        boolean cardList = target != list;
        EnabledToggle.install(target, "Auth Profile", () -> editingEnabled, AuthenticationPanel.LOCKED,
                index -> index >= 0 && index < target.getModel().getSize()
                        && target.getModel().getElementAt(index) instanceof AuthProfile profile
                        && !controller.archived(profile) ? java.util.Optional.of(toggleRow(profile)) : java.util.Optional.empty(),
                (index, point) -> {
                    if (!(target.getModel().getElementAt(index) instanceof AuthProfile)) return false;
                    Rectangle cell = target.getCellBounds(index, index);
                    int fh = ActorAvatar.geometryFontHeight(target);
                    Rectangle toggle = cardList ? ProfileRowRenderer.cardToggleBounds(cell.width, cell.height, fh)
                            : ActorAvatar.switchBounds(cell.width, cell.height, fh);
                    return ActorAvatar.switchHit(toggle, fh, point);
                },
                this::refresh);
        if (!cardList) {
            javax.swing.Action toggle = target.getActionMap().get("corestra.toggleEnabled"); // Space
            target.getActionMap().put("corestra.toggleEnabled", new javax.swing.AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent event) { if (!toggleHeading()) toggle.actionPerformed(event); }
            });
        }
        target.setEnabled(editingEnabled);
        return actions;
    }

    /** Reads and then keeps the layout and folded groups in user preferences (bootstrap: Burp preferences). */
    void usePreferences(java.util.function.Function<String, String> reader, java.util.function.BiConsumer<String, String> writer) {
        cardLayout = !"rows".equals(reader.apply(LAYOUT_PREF));
        collapsed.clear();
        String folded = reader.apply(COLLAPSED_PREF);
        if (folded != null) java.util.Arrays.stream(folded.split("\n")).filter(key -> !key.isBlank()).forEach(collapsed::add);
        prefWriter = writer;
        refresh();
    }

    /** Avatar before a drawer title: the user's, or an empty slot for a new profile. */
    private javax.swing.Icon drawerAvatar(AuthProfile profile) {
        int size = Math.round(list.getFontMetrics(list.getFont()).getHeight() * 1.5f);
        if (profile == null) return dev.nquangit.corestra.ui.component.ActorAvatar.empty(size);
        return dev.nquangit.corestra.ui.component.ActorAvatar.person(profile.name(),
                profile.role().isBlank() ? profile.name() : profile.role(), size);
    }

    boolean cardLayout() {
        return cardLayout;
    }

    /** Opens "Use for live traffic…" for an Auth Profile id (anchor component, id); enables the menu item and drawer button. */
    void setLiveTrafficAction(java.util.function.BiConsumer<java.awt.Component, String> action) {
        liveTraffic = action;
    }

    /** Opens the Session profile linked to an Auth Profile id; enables "Open session profile". */
    void setSessionOpener(java.util.function.Consumer<String> opener) {
        sessionOpener = opener;
    }

    /** The profile that was selected when its group was folded (or filtered out); selected again once it shows. */
    private String foldedAway = "";

    private String groupKey(AuthProfile profile) {
        String provider = profile.providerId();
        return controller.archived(profile) ? ProfileRows.ARCHIVED_KEY
                : !profile.group().isEmpty() ? ProfileRows.groupKey(profile.group())
                : AuthProfile.MANUAL_PROVIDER_ID.equals(provider) ? ProfileRows.MANUAL_KEY
                : controller.authProviders().stream().anyMatch(p -> p.id().equals(provider)) ? provider : ProfileRows.UNKNOWN_KEY;
    }

    /** Row layout: ← folds the selected profile's group, whose heading is then selected; → opens a group from its heading. */
    private void foldByKey(boolean fold) {
        if (fold) selectedProfile().map(this::groupKey).ifPresent(this::toggleGroup);
        else toggleHeading();
    }

    /** Opens the folded group whose heading is selected; false when none is. */
    private boolean toggleHeading() {
        if (cardLayout || !(list.getSelectedValue() instanceof ProfileRows.Header header)) return false;
        toggleGroup(header.key());
        return true;
    }

    /** The group of the selected profile, or the one whose folded heading is selected; "" for none. */
    private String selectedGroup() {
        return selectedProfile().map(AuthProfile::group).orElseGet(() ->
                !cardLayout && list.getSelectedValue() instanceof ProfileRows.Header header ? header.group() : "");
    }

    private javax.swing.JPopupMenu headingMenu(ProfileRows.Header header) {
        List<MenuGroup.Entry> items = new ArrayList<>();
        if (!header.group().isEmpty()) items.add(menuItem("Edit group…", whenEditable(() -> editGroup(header.group()))));
        items.add(new MenuGroup.Entry(MenuGroup.CREATE, menuItem("New group…", whenEditable(() -> editGroup(""))).item()));
        if (filterField.filter().isEmpty()) {
            items.add(menuItem("Collapse all groups", this::collapseAll));
            items.add(menuItem("Expand all groups", this::expandAll));
        }
        return MenuGroup.popup(items);
    }

    private static MenuGroup.Entry menuItem(String label, Runnable action) {
        javax.swing.JMenuItem item = new javax.swing.JMenuItem(label);
        item.addActionListener(event -> action.run());
        return new MenuGroup.Entry(MenuGroup.EDIT, item);
    }

    /** Name and members of a group in one dialog; {@code group} "" = a new one, with the selected profile ticked. */
    private void editGroup(String group) {
        List<AuthProfile> people = controller.authProfiles().stream()
                .filter(profile -> !profile.anonymous() && (!controller.archived(profile) || !group.isEmpty() && profile.group().equalsIgnoreCase(group)))
                .toList();
        List<AuthProfile> members = group.isEmpty() ? selectedInUse().stream().flatMap(profile -> people.stream().filter(p -> p.id().equals(profile.id()))).toList()
                : people.stream().filter(profile -> profile.group().equalsIgnoreCase(group)).toList();
        JTextField name = new JTextField(group, 28);
        JPanel content = new JPanel(new BorderLayout(0, 8));
        dev.nquangit.corestra.ui.component.CheckList<AuthProfile>[] ticked = new dev.nquangit.corestra.ui.component.CheckList[1];
        Runnable check = () -> FormDialogs.blockOk(content, AuthProfile.groupName(name.getText()).isEmpty() ? "Type a name, such as the company"
                : group.isEmpty() && ticked[0].ticked().isEmpty() ? "Tick who is in the group" : null);
        ticked[0] = new dev.nquangit.corestra.ui.component.CheckList<>(people, members, controller::label, changed -> check.run());
        name.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent event) { check.run(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent event) { check.run(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent event) { check.run(); }
        });
        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.add(RecordDrawer.form("Group", name), BorderLayout.NORTH);
        top.add(new WrappedText("Lists and popups show these users together under this name. It changes nothing in what is sent."), BorderLayout.CENTER);
        content.add(top, BorderLayout.NORTH);
        content.add(ticked[0], BorderLayout.CENTER);
        FormDialogs.startAt(content, name);
        check.run();
        if (!FormDialogs.showForm(this, content, group.isEmpty() ? "New group" : "Edit group", "access.profileGroup", group.isEmpty() ? "Create" : "Save")) return;
        try {
            applyGroup(group, name.getText(), members, ticked[0].ticked());
        } catch (IllegalArgumentException | IllegalStateException exception) {
            showEditError(exception);
        }
        refresh();
    }

    /** Renames {@code group} (not for a new one, "") and makes {@code ticked} its members. */
    void applyGroup(String group, String typed, List<AuthProfile> members, List<AuthProfile> ticked) {
        if (!group.isEmpty()) {
            controller.renameAuthProfileGroup(group, typed);
            if (collapsed.remove(ProfileRows.groupKey(group))) {
                collapsed.add(ProfileRows.groupKey(AuthProfile.groupName(typed)));
                saveCollapsed();
            }
        }
        controller.setAuthProfileGroup(ticked.stream().filter(profile -> !members.contains(profile) || group.isEmpty()).map(AuthProfile::id).toList(), typed);
        if (group.isEmpty()) return; // a new group takes nobody out of the one they are in
        controller.setAuthProfileGroup(members.stream().filter(profile -> !ticked.contains(profile)).map(AuthProfile::id).toList(), "");
    }

    private void saveCollapsed() {
        prefWriter.accept(COLLAPSED_PREF, String.join("\n", collapsed));
    }

    private void toggleLayout() {
        String selected = selectedProfile().map(AuthProfile::id).orElse(""); // keep it selected in the other view
        cardLayout = !cardLayout;
        prefWriter.accept(LAYOUT_PREF, cardLayout ? "cards" : "rows"); // last used wins next time
        refresh();
        if (!selected.isEmpty()) select(selected);
    }

    private void toggleGroup(String key) {
        if (!filterField.filter().isEmpty()) {
            Toast.show(list, "Every match is shown while the filter is on; clear it to fold groups.");
            return;
        }
        if (!collapsed.remove(key)) collapsed.add(key);
        saveCollapsed();
        refresh();
    }

    private void collapseAll() {
        listModel.elements().asIterator().forEachRemaining(row -> {
            if (row instanceof ProfileRows.Header header) collapsed.add(header.key());
        });
        collapsed.remove(ProfileRows.ARCHIVED_KEY); // folded unless listed
        saveCollapsed();
        refresh();
    }

    private void expandAll() {
        collapsed.retainAll(java.util.Set.of(ProfileRows.ARCHIVED_KEY)); // its key means open: leave it as it is
        saveCollapsed();
        refresh();
    }

    EnabledToggle.Row toggleRow(AuthProfile profile) {
        return EnabledToggle.row(profile.name(), profile.enabled(), () -> disableConsequences(controller, profile),
                enabled -> controller.saveAuthProfile(profile.id(), AuthProfileFormModel.from(controller.authProfile(profile.id())
                        .orElse(profile)).withEnabled(enabled))); // as stored now: the row may show an older login
    }

    static List<String> disableConsequences(AccessUiController controller, AuthProfile profile) {
        return DisableConsequences.profile(profile, controller.dataProfiles(), controller.testCases(),
                controller::linkedSessionNames);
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

    private void duplicate(boolean blankValues) {
        selectedProfile().ifPresent(profile -> {
            try {
                AuthProfile copy = controller.duplicateAuthProfile(profile.id(), blankValues);
                refresh();
                select(copy.id());
                openEditor(copy);
            } catch (IllegalArgumentException | IllegalStateException exception) {
                showEditError(exception);
            }
        });
    }

    private void showSessionActions(AuthProfile profile) {
        JList<Object> shown = cardLayout && cards.activeList() != null ? cards.activeList() : list;
        Rectangle cell = shown.getCellBounds(shown.getSelectedIndex(), shown.getSelectedIndex());
        if (cell == null) return;
        actionMenu(profile, () -> clearState(profile), () -> {
        }).ifPresent(menu -> menu.show(shown, cell.x + 16, cell.y + cell.height));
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
                    boolean failed = true;
                    try {
                        SessionAuthenticationResult result = get();
                        failed = result.outcome() == SessionAuthenticationResult.Outcome.FAILED;
                        text = SessionActionMenu.describe(action, result);
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        text = action.label() + " was interrupted";
                    } catch (java.util.concurrent.ExecutionException exception) {
                        Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                        text = action.label() + " failed: " + cause.getMessage();
                    }
                    refresh();
                    if (failed) { // a toast goes away: the reason stays in the Log
                        CorestraLog.warn(CorestraLog.Area.AUTH, "Auth Profiles", profile.name() + ": " + text, null);
                        Toast.error(list, ChooserPopup.clip(text, 140) + " (details in Log)");
                    } else {
                        Toast.show(list, ChooserPopup.clip(text, 160));
                    }
                    afterRun.run();
                }
            }.execute();
        }));
    }

    private void clearState(AuthProfile profile) {
        clearState(profile, () -> { });
    }

    /** Confirms, then clears off the EDT (the clear waits for a running login); {@code afterClear} runs on the EDT. */
    private void clearState(AuthProfile profile, Runnable afterClear) {
        if (!MessageDialogs.confirm(this, "Clear the stored auth variables, headers, cookies and expiry of \"" + profile.name()
                        + "\"?\nThe credentials stay; the next request that needs this session logs in again.",
                "Clear Auth State", "Clear auth state", "Keep")) return;
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                controller.clearAuthProfileState(profile.id());
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    refresh();
                    afterClear.run();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException exception) {
                    Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                    showEditError(cause instanceof RuntimeException runtime ? runtime : new IllegalStateException(cause));
                }
            }
        }.execute();
    }

    void openEditor(AuthProfile existing) {
        openEditor(existing, null);
    }

    /** Opens the Auth Profile drawer; saved on close or with the save hotkey. {@code section} null = General. */
    private void openEditor(AuthProfile existing, String section) {
        AuthProfileFormPanel form = new AuthProfileFormPanel(controller.authProviderOptions(existing == null ? "" : existing.providerId()), existing == null
                ? null
                : AuthProfileFormModel.from(existing), controller.authProfileGroups());
        boolean[] jar = {existing != null && keepsCookies(existing)};
        RecordBase<AuthProfile> base = new RecordBase<>("Auth Profile", AuthProfile.class,
                profile -> controller.authProfile(profile.id()).map(now -> withoutJar(now, jar[0])),
                withoutJar(existing, jar[0]), withoutJar(asProfile(form.toModelOrNull(), existing == null ? "" : existing.id()), jar[0]));
        String[] savedId = {existing == null ? "" : existing.id()};
        AuthProfileFormModel[] opened = {form.toModelOrNull()}; // the state tables as opened or last saved
        List<Object> baseline = new ArrayList<>(List.of(fingerprint(opened[0])));
        RecordDrawer drawer = new RecordDrawer(controller,
                () -> !fingerprint(form.toModelOrNull()).equals(baseline.getFirst()), anyway -> {
            try {
                AuthProfileFormModel shown = form.toModel();
                AuthProfile mine = asProfile(shown, savedId[0]), merged = base.merge(withoutJar(mine, jar[0]), anyway);
                AuthProfileFormModel model = AuthProfileFormModel.from(jar[0]
                        ? withJar(merged, controller.authProfile(savedId[0]).orElse(mine).state()) : merged);
                if (base.deleted()) savedId[0] = ""; // the user chose to save it as new
                boolean edited = savedId[0].isEmpty() || opened[0] == null || !sameState(shown, opened[0]); // state tables, by the user
                AuthProfile saved = controller.saveAuthProfile(savedId[0], model);
                long expiry = saved.state().expiresAtEpochMillis();
                String ended = edited ? controller.endedJwtNote(saved).orElse("") : "";
                if (edited && expiry != model.expiresAtEpochMillis()) {
                    form.expiresAtEpochMillis = expiry; // a second save must not bring the old one back
                    if (ended.isEmpty()) Toast.show(list, saved.name() + ": expiry of the new values "
                            + (expiry == 0L ? "not known" : STATE_TIME.format(Instant.ofEpochMilli(expiry))));
                }
                if (!ended.isEmpty()) Toast.show(list, saved.name() + ": " + ended);
                savedId[0] = saved.id();
                opened[0] = form.toModelOrNull();
                baseline.set(0, fingerprint(opened[0]));
                refresh();
                jar[0] = keepsCookies(saved);
                base.saved(withoutJar(saved, jar[0]), withoutJar(asProfile(form.toModelOrNull(), saved.id()), jar[0]));
                return null;
            } catch (IllegalArgumentException | IllegalStateException exception) {
                return exception.getMessage();
            }
        }, form::setLocked).reloading(base, () -> controller.authProfile(savedId[0])
                .ifPresent(profile -> openEditor(profile, RecordDrawer.shownSection(form.sections()))));
        Drawer.Handle[] handle = new Drawer.Handle[1];
        JButton authActions = StyledButton.neutral("Auth actions ▾");
        authActions.setToolTipText(existing == null ? "Create this profile first"
                : "Login, refresh, validate, keep-alive or expire this user's session (saves first)");
        authActions.setEnabled(existing != null);
        authActions.addActionListener(event -> {
            if (!drawer.saveIfChanged(authActions)) return;
            controller.authProfile(savedId[0]).ifPresent(profile -> actionMenu(profile,
                    () -> clearState(profile, () -> reopen(handle[0], savedId[0], "Auth variables")),
                    () -> reopen(handle[0], savedId[0], "Auth variables"))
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
        if (liveTraffic != null) {
            JButton live = StyledButton.neutral("Use for live traffic…");
            live.setToolTipText(existing == null ? "Create this profile first" : "Enable this user's session on live Burp traffic, choose which requests, test one (saves first)");
            live.setEnabled(existing != null);
            live.addActionListener(event -> {
                if (drawer.saveIfChanged(live) && !savedId[0].isEmpty()) liveTraffic.accept(live, savedId[0]);
            });
            header.add(live);
        }
        header.add(drawer.statePill());
        Drawer.Spec spec = new Drawer.Spec(existing == null ? "New Auth Profile" : existing.name()).key("access.authProfile")
                .icon(drawerAvatar(existing))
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
        handle[0] = drawer.open(list, spec, form.pages(), () -> form.totpCredentials.setLive(false));
        form.credentials.onMoved(handle[0]::refresh);
        form.fillCredentialsFrom(controller::credentialInputs, handle[0]::refresh);
        form.totpCredentials.setLive(true); // ticks only while the TOTP page is on screen
        if (section != null) handle[0].select(section);
    }

    /** After an auth action the stored state changed: show it by reopening the drawer (nothing unsaved is left). */
    private void reopen(Drawer.Handle handle, String profileId, String section) {
        if (handle == null || !handle.isOpen()) return;
        handle.dispose();
        controller.authProfile(profileId).ifPresent(profile -> openEditor(profile, section));
    }

    /** The form as a record to compare, or null for an invalid form: the state keeps the form's own time (saving stamps it, a comparison must not). */
    private static AuthProfile asProfile(AuthProfileFormModel m, String id) {
        if (m == null) return null;
        AuthProfile p = m.toAuthProfile(id.isEmpty() ? "new" : id);
        return p.withState(new AuthState(m.variables(), m.headers(), m.cookies(), m.expiresAtEpochMillis(), m.lastUpdatedAtEpochMillis()));
    }

    private boolean keepsCookies(AuthProfile profile) {
        return controller.authProvider(profile.providerId()).filter(AuthProvider::keepsCookies).isPresent();
    }

    /** Answers change the cookie jar, and the times with it, at any moment, and this form cannot: left out of what is compared. */
    private static AuthProfile withoutJar(AuthProfile profile, boolean jar) {
        return profile == null || !jar ? profile : profile.withState(new AuthState(AuthState.withoutCookieJar(profile.state().variables()),
                profile.state().headers(), profile.state().cookies(), 0L, 0L));
    }

    /** What {@link #withoutJar} left out, as in {@code now}. */
    private static AuthProfile withJar(AuthProfile profile, AuthState now) {
        java.util.Map<String, String> variables = new java.util.HashMap<>(profile.state().variables());
        if (now.variables().containsKey(CookieJar.KEY)) variables.putIfAbsent(CookieJar.KEY, now.variables().get(CookieJar.KEY));
        return profile.withState(new AuthState(variables, profile.state().headers(), profile.state().cookies(),
                now.expiresAtEpochMillis(), now.lastUpdatedAtEpochMillis()));
    }

    private static List<Object> fingerprint(AuthProfileFormModel m) {
        if (m == null) return List.of("invalid");
        return List.of(m.name(), m.role(), m.providerId(), m.enabled(), m.credentials(), m.variables(), m.headers(),
                m.cookies(), m.expiresAtEpochMillis(), m.lastUpdatedAtEpochMillis(), m.totpReuse(), m.group());
    }

    private static boolean sameState(AuthProfileFormModel a, AuthProfileFormModel b) {
        return a.variables().equals(b.variables()) && a.headers().equals(b.headers()) && a.cookies().equals(b.cookies())
                && a.expiresAtEpochMillis() == b.expiresAtEpochMillis();
    }

    private void deleteProfile(AuthProfile profile) {
        if (!MessageDialogs.confirm(this, deleteMessage(profile.name(), "Its credentials, stored session and linked Session profile go too.",
                        DisableConsequences.profileDeleted(profile, controller.dataProfiles(), controller.testCases(), controller::linkedSessionNames)),
                "Delete Auth Profile", "Delete profile", "Keep")) return;
        try {
            controller.deleteAuthProfile(profile.id());
            refresh();
        } catch (IllegalArgumentException | IllegalStateException exception) {
            showEditError(exception);
        }
    }

    /** What deleting a provider or profile breaks. */
    static String deleteMessage(String name, String goes, List<String> consequences) {
        return "Delete \"" + name + "\"?\n" + goes + " This cannot be undone; Archive only puts it out of sight."
                + (consequences.isEmpty() ? "" : "\n\n• " + String.join("\n• ", consequences));
    }

    /**
     * What Clear all removes: Anonymous profiles belong to their Auth Provider, and archived ones were set aside to
     * keep (and may be folded out of sight).
     */
    private List<AuthProfile> clearable() {
        return controller.activeAuthProfiles().stream().filter(profile -> !profile.anonymous()).toList();
    }

    void deleteAllProfiles() {
        BulkDelete.each(this, "Cannot delete Auth Profile",
                clearable(), AuthProfile::name,
                profile -> controller.deleteAuthProfile(profile.id()));
        refresh();
    }

    private java.util.Optional<AuthProfile> selectedInUse() {
        return selectedProfile().filter(profile -> !controller.archived(profile));
    }

    private void setArchived(AuthProfile profile, boolean archived) {
        try {
            controller.setAuthProfileArchived(profile.id(), archived);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            showEditError(exception);
            return;
        }
        refresh();
        boolean stillAway = !archived && controller.authProfile(profile.id()).map(controller::archived).orElse(false);
        Toast.success(this, archived
                ? "Archived '" + profile.name() + "' and its session. Restore it in the Archived group below."
                : "Restored '" + profile.name() + "'" + (stillAway ? "; it stays hidden while its Auth Provider is archived." : "."));
    }

    private java.util.Optional<AuthProfile> selectedProfile() {
        if (cardLayout) return cards.selected();
        return list.getSelectedValue() instanceof AuthProfile profile
                ? controller.authProfile(profile.id()) : java.util.Optional.empty();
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
        cards.setListsEnabled(enabled);
    }

    private void showEditError(RuntimeException exception) {
        MessageDialogs.showMessageDialog(this, exception.getMessage(),
                "Cannot edit Auth Profile", JOptionPane.ERROR_MESSAGE);
    }

    // Rows show relative expiry ("12 min left"): repaint while shown. Stopped in removeNotify, like
    // AuthenticationPanel's timer, so an unloaded extension is not kept alive.
    // It also catches state written elsewhere (live logins, Access runs) that sent no event.
    private final javax.swing.Timer relativeTime = new javax.swing.Timer(30_000, event -> {
        reloadIfChanged();
        repaintRows();
    });
    private final javax.swing.Timer stateCheck = new javax.swing.Timer(250, event -> {
        if (isShowing()) reloadIfChanged();
    });
    /** Profiles as last listed (state included). */
    private List<AuthProfile> shownProfiles = List.of();
    private List<dev.nquangit.corestra.auth.AuthProvider> shownProviders = List.of(); // their rules decide the state pills

    /** Auth state may have changed outside this panel (a live login, an expire); any thread. Reloads soon, while shown. */
    public void authStateChanged() {
        SwingUtilities.invokeLater(() -> {
            stateCheck.setRepeats(false);
            stateCheck.start(); // not restart(): steady logins would put it off
        });
    }

    /** Rebuilds the rows when a stored profile or provider differs from the one listed. */
    void reloadIfChanged() {
        if (!controller.authProfiles().equals(shownProfiles) || !controller.authProviders().equals(shownProviders)) refresh();
    }

    List<AuthProfile> shownProfiles() {
        return shownProfiles;
    }

    private void repaintRows() {
        list.repaint();
        cards.repaint();
    }

    @Override
    public void addNotify() {
        super.addNotify();
        relativeTime.start();
    }

    @Override
    public void removeNotify() {
        relativeTime.stop();
        stateCheck.stop();
        super.removeNotify();
    }

    /** Distinct avatar colours for the project's roles (else names), in profile order; shared by every list. */
    static void assignAvatarColours(List<AuthProfile> profiles) {
        dev.nquangit.corestra.ui.component.ActorAvatar.assignColours(profiles.stream().filter(profile -> !profile.anonymous())
                .map(profile -> profile.role().isBlank() ? profile.name() : profile.role()).toList());
    }

    private void refresh() {
        String selected = selectedProfile().map(AuthProfile::id).orElse(foldedAway);
        String heading = list.getSelectedValue() instanceof ProfileRows.Header header ? header.key() : null;
        List<AuthProfile> profiles = controller.authProfiles();
        shownProfiles = profiles;
        assignAvatarColours(profiles);
        listModel.clear();
        List<dev.nquangit.corestra.auth.AuthProvider> providers = controller.authProviders();
        shownProviders = providers;
        String needle = filterField.filter();
        long total = profiles.stream().filter(profile -> !profile.anonymous()).count(); // Anonymous ones are never listed
        List<AuthProfile> matching = needle.isEmpty() ? profiles
                : profiles.stream().filter(profile -> !profile.anonymous() && matches(profile, providers, needle)).toList();
        // A match in a folded group must show: the archived key means open, any other key folded.
        List<Object> rows = ProfileRows.rows(providers, matching, needle.isEmpty() ? collapsed : java.util.Set.of(ProfileRows.ARCHIVED_KEY));
        filterField.setVisible(total >= FilterField.FROM || !needle.isEmpty());
        filterField.setCount(needle.isEmpty() ? (int) total : matching.size(), (int) total);
        hidden.setText(total + " hidden by the filter");
        java.util.Map<String, String> archivedNotes = ProfileRows.archivedNotes(providers, profiles);
        list.putClientProperty(ProfileRowRenderer.ARCHIVED, archivedNotes);
        java.util.Map<String, dev.nquangit.corestra.auth.AuthProvider> byId = new java.util.HashMap<>();
        providers.forEach(provider -> byId.put(provider.id(), provider));
        list.putClientProperty(ProfileRowRenderer.PROVIDERS, byId);
        cards.putClientProperty(ProfileRowRenderer.PROVIDERS, byId);
        listModel.addAll(rows);
        cards.rebuild(rows, archivedNotes);
        // Cards only when there is a profile to show: the row view carries the empty-state hint.
        layoutButton.setText(cardLayout ? "☰" : "▦");
        layoutButton.setToolTipText(cardLayout ? "Show as rows" : "Show as cards");
        views.show(viewHost, !needle.isEmpty() && matching.isEmpty() ? "filteredOut" : cardLayout && !rows.isEmpty() ? "cards" : "rows");
        if (!selected.isEmpty()) select(selected);
        foldedAway = selectedProfile().isPresent() ? "" : selected;
        if (cardLayout || foldedAway.isEmpty() && heading == null || selectedProfile().isPresent()) return;
        // No profile to select: the heading of its folded group stands in, or the first profile of a group just opened.
        String key = heading != null ? heading : controller.authProfile(foldedAway).map(this::groupKey).orElse("");
        for (int index = 0; index < listModel.size(); index++) {
            if (listModel.get(index) instanceof ProfileRows.Header header && header.key().equals(key)) {
                list.setSelectedIndex(header.collapsed() ? index : index + 1);
                list.ensureIndexIsVisible(index);
                return;
            }
        }
    }

    private static boolean matches(AuthProfile profile, List<dev.nquangit.corestra.auth.AuthProvider> providers, String needle) {
        String provider = providers.stream().filter(p -> p.id().equals(profile.providerId())).map(p -> p.name()).findFirst()
                .orElse(AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId()) ? "Manual" : "Unknown provider");
        String text = (profile.name() + "\n" + profile.role() + "\n" + profile.group() + "\n" + provider).toLowerCase(java.util.Locale.ROOT);
        return text.contains(needle) || java.util.Arrays.stream(needle.split("\\s+")).allMatch(text::contains); // "globex maker"
    }

    /** Selects and shows the profile {@code id}, unfolding its group first. */
    void show(String id) {
        filterField.setText("");
        controller.authProfile(id).ifPresent(profile -> {
            String key = groupKey(profile);
            if (controller.archived(profile) ? collapsed.add(key) : collapsed.remove(key)) {
                saveCollapsed();
                refresh();
            }
            select(id);
        });
    }

    private void select(String id) {
        if (cardLayout && cards.select(id)) return;
        for (int index = 0; index < listModel.size(); index++) {
            if (listModel.get(index) instanceof AuthProfile profile && profile.id().equals(id)) {
                list.setSelectedIndex(index);
                list.ensureIndexIsVisible(index);
                return;
            }
        }
    }

    /** Auth State cell: the text keeps the timestamp, the tone says valid / expired / not acquired. */
    record AuthStateLabel(String text, UiPalette.Tone tone) {
        @Override
        public String toString() {
            return text;
        }
    }

    /** @param provider the profile's Auth Provider: its rules say which stored values are sent; null = unknown */
    static AuthStateLabel authState(AuthProfile profile, dev.nquangit.corestra.auth.AuthProvider provider, long now) {
        if (AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId())) return new AuthStateLabel("Manual", UiPalette.Tone.MUTED);
        long expiresAt = profile.state().expiresAtEpochMillis();
        AuthState state = profile.state();
        // An empty state with no expiry is nothing acquired, even when an older save stamped lastUpdatedAt.
        boolean empty = state.variables().isEmpty() && state.headers().isEmpty() && state.cookies().isEmpty() && expiresAt == 0L;
        if (state.lastUpdatedAtEpochMillis() == 0L || empty) return new AuthStateLabel("Not acquired", UiPalette.Tone.MUTED);
        if (dev.nquangit.corestra.auth.runtime.AuthManager.endedJwtNote(state, provider, now).isPresent()) {
            return new AuthStateLabel("JWT ended", UiPalette.Tone.WARN);
        }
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
        final JComboBox<String> group = new JComboBox<>();
        final JCheckBox enabled = new dev.nquangit.corestra.ui.component.SwitchBox("Enabled", true);
        private final KeyValueTablePanel credentials;
        final TotpCredentialsPanel totpCredentials;
        private final KeyValueTablePanel variables;
        private final KeyValueTablePanel headers;
        private final KeyValueTablePanel cookies;
        private final JComboBox<String> totpReuse = new JComboBox<>(new String[]{
                "Project default", "Wait for a fresh code", "Allow reuse"});
        /** Every cookie of the session as one text: carried through as it is, no value to edit here. */
        private final String cookieJar;
        /** Credential rows this form added for the chosen provider, not the user. */
        private final java.util.Set<String> addedKeys = new java.util.LinkedHashSet<>();
        private long expiresAtEpochMillis;
        private final long lastUpdatedAtEpochMillis;
        private final List<Drawer.Section> sections;
        private final List<JComponent> pages = new ArrayList<>();

        AuthProfileFormPanel(List<AuthProviderOption> providerOptions, AuthProfileFormModel model, List<String> groups) {
            super(new BorderLayout());
            AuthProfileFormModel initial = model == null
                    ? new AuthProfileFormModel("New Auth Profile", "", true, java.util.Map.of(), java.util.Map.of(), java.util.Map.of())
                    : model;
            enabled.setOpaque(false);
            name.setText(initial.name());
            role.setText(initial.role());
            group.setEditable(true);
            group.addItem("");
            groups.forEach(group::addItem);
            group.setSelectedItem(initial.group());
            group.setToolTipText("Company or tenant this user belongs to: lists and popups show its users together. It changes nothing in what is sent");
            enabled.setSelected(initial.enabled());
            totpReuse.setSelectedItem(totpReuseLabel(initial.totpReuse()));
            totpReuse.setToolTipText(Tooltips.text("Wait when a server blocks an already-used code; allow reuse when it accepts "
                    + "the same code within the current time window."));
            configureProviderOptions(providerOptions, initial.providerId());
            java.util.Map<Boolean, java.util.Map<String, String>> split = splitTotp(initial.credentials());
            totpCredentials = new TotpCredentialsPanel(split.get(true));
            credentials = new KeyValueTablePanel(split.get(false), "credentials.", "No values yet.", totpCredentials);
            java.util.Map<String, String> named = AuthState.withoutCookieJar(initial.variables());
            cookieJar = named == initial.variables() ? null : initial.variables().get(CookieJar.KEY);
            variables = new KeyValueTablePanel(named, "auth.");
            headers = new KeyValueTablePanel(initial.headers(), "auth.header.");
            List<StateEntry> jar = StateEntry.cookies(cookieJar).stream().filter(cookie -> !cookie.deleted()).toList();
            cookies = new KeyValueTablePanel(initial.cookies(), "auth.cookie.", jar.isEmpty() ? "No values yet." : "No cookies for such rules.");
            expiresAtEpochMillis = initial.expiresAtEpochMillis();
            lastUpdatedAtEpochMillis = initial.lastUpdatedAtEpochMillis();
            provider.setToolTipText("The Auth Provider whose flows log this user in; the credentials they read are added as empty rows. Manual = values below only");

            JComponent general = RecordDrawer.page(Section.stack(Section.of("General", null,
                    RecordDrawer.form("Name", name, "Role", role, "Group", group, "Provider", provider))), null);
            JComponent credentialsPage = RecordDrawer.page(new WrappedText("Per-user login inputs. Auth flows read them as "
                    + "credentials.username, credentials.password and similar keys."), credentials);
            JComponent totpPage = RecordDrawer.page(Section.stack(Section.of("Code reuse", null,
                    RecordDrawer.form("Code reuse", totpReuse))), totpCredentials);
            JComponent variablesPage = RecordDrawer.page(new WrappedText("Cached or extracted auth state such as accessToken,"
                    + " refreshToken, csrfToken or sessionId. The next login overwrites edited values."), variables);
            JComponent headersPage = RecordDrawer.page(new WrappedText("Auth state headers ({{auth.header.<name>}})."), headers);
            List<String> names = jar.stream().map(StateEntry::key).distinct().toList();
            JComponent cookiesPage = RecordDrawer.page(new WrappedText((jar.isEmpty() ? "" : "The session holds " + jar.size()
                    + (jar.size() == 1 ? " cookie: " : " cookies: ") + String.join(", ", names.subList(0, Math.min(6, names.size())))
                    + (names.size() > 6 ? ", …" : "") + ". See and change them in Session Handler > State.\n")
                    + (jar.isEmpty() ? "Auth state cookies ({{auth.cookie.<name>}})." : "Below: cookies that only a rule with {{auth.cookie.<name>}} sends.")), cookies);
            sections = List.of(
                    new Drawer.Section("General", null, general),
                    new Drawer.Section("Credentials", () -> count(credentials.values().size()), credentialsPage),
                    new Drawer.Section("TOTP", () -> count(totpCredentials.values().size()), totpPage),
                    new Drawer.Section("Auth variables", () -> count(variables.values().size()), variablesPage),
                    new Drawer.Section("Headers", () -> count(headers.values().size()), headersPage),
                    new Drawer.Section("Cookies", () -> count(jar.size() + cookies.values().size()), cookiesPage));
            sections.forEach(section -> pages.add((JComponent) section.component()));
        }

        /** From now on a change of Provider adds an empty row for every credential it reads ({@code needs}: key → TOTP). */
        void fillCredentialsFrom(java.util.function.Function<String, java.util.Map<String, Boolean>> needs, Runnable changed) {
            String[] shown = {selectedProviderId()};
            provider.addActionListener(event -> {
                if (selectedProviderId().equals(shown[0])) return;
                shown[0] = selectedProviderId();
                String done = fillCredentials(needs.apply(shown[0]));
                changed.run();
                if (!done.isEmpty()) Toast.show(provider, done);
            });
        }

        /**
         * Adds what is missing and takes back the rows added for the provider chosen before that are still empty. What the
         * user typed stays, also under a key both providers read.
         *
         * @return what was added, or "" for nothing
         */
        private String fillCredentials(java.util.Map<String, Boolean> needed) {
            for (String key : List.copyOf(addedKeys)) {
                if (needed.containsKey(key)) continue;
                if (!credentials.removeBlank(key)) totpCredentials.removeBlank(key);
                addedKeys.remove(key);
            }
            java.util.Set<String> present = new java.util.HashSet<>(credentials.values().keySet());
            present.addAll(totpCredentials.keys());
            List<String> added = new ArrayList<>();
            needed.forEach((key, totp) -> {
                if (!present.add(key)) return;
                if (totp) totpCredentials.take(key, "");
                else credentials.addBlank(key);
                addedKeys.add(key);
                added.add(totp ? key + " (TOTP)" : key);
            });
            return added.isEmpty() ? "" : "To fill in under Credentials" + (needed.containsValue(true) ? " and TOTP" : "") + ": " + String.join(", ", added);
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
                    withJar(variables.values()),
                    headers.values(),
                    cookies.values(),
                    expiresAtEpochMillis,
                    lastUpdatedAtEpochMillis,
                    selectedTotpReuse(),
                    // what stands in the field, also before Enter
                    ((JTextField) group.getEditor().getEditorComponent()).getText());
        }

        private java.util.Map<String, String> withJar(java.util.Map<String, String> values) {
            if (cookieJar == null) return values;
            java.util.LinkedHashMap<String, String> all = new java.util.LinkedHashMap<>(values);
            all.putIfAbsent(CookieJar.KEY, cookieJar);
            return all;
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
