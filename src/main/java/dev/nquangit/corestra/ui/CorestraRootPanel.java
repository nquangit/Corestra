package dev.nquangit.corestra.ui;

import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.ui.access.AccessTestingPanel;
import dev.nquangit.corestra.ui.access.AuthenticationPanel;
import dev.nquangit.corestra.ui.flowise.FlowisePanel;
import dev.nquangit.corestra.ui.project.ProjectPanel;
import dev.nquangit.corestra.ui.session.SessionHandlerPanel;
import dev.nquangit.corestra.ui.component.InlineMessage;
import dev.nquangit.corestra.ui.component.OverlayHost;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UiPolish;
import dev.nquangit.corestra.ui.component.ViewRail;

import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import java.awt.BorderLayout;
import java.util.List;
import java.util.Objects;

/**
 * The root Swing panel registered as a Burp Suite tab for the Corestra extension.
 *
 * <p>Root tabs ({@link JTabbedPane#TOP}): Flowise, Manual Testing, Authentication, Session Handler, Access Testing,
 * Project. Authentication is a shared workspace used by Flowise, Session Handler, and Access Testing. The tabs sit in
 * an {@link OverlayHost} (drawers); a {@link ViewRail} at the right edge, outside the host, holds the selected tab's
 * views on top and the global views Watch, Global Retry and Log at the bottom (each with a show/hide hotkey).</p>
 */
public final class CorestraRootPanel extends JPanel {
    private final JTabbedPane tabs;
    private JPanel manualTesting;
    private final ViewRail rail;
    private final OverlayHost overlayHost;
    private final AuthenticationPanel authenticationPanel;

    /**
     * Creates the root panel and applies the active Burp theme.
     *
     * @param flowisePanel the Flowise editor panel to embed as the first tab
     * @param projectPanel the Project panel to embed as the final tab
     * @param sessionHandlerPanel the Session Handler panel
     * @param accessTestingPanel the Access Testing panel
     * @param api          the Montoya API instance used for theme application
     * @throws NullPointerException if any argument is {@code null}
     */
    public CorestraRootPanel(
            FlowisePanel flowisePanel,
            ProjectPanel projectPanel,
            SessionHandlerPanel sessionHandlerPanel,
            AccessTestingPanel accessTestingPanel,
            MontoyaApi api) {
        this(flowisePanel, projectPanel, null, sessionHandlerPanel, accessTestingPanel, api);
    }

    /** Creates the root panel with a shared Authentication tab. */
    public CorestraRootPanel(
            FlowisePanel flowisePanel,
            ProjectPanel projectPanel,
            AuthenticationPanel authenticationPanel,
            SessionHandlerPanel sessionHandlerPanel,
            AccessTestingPanel accessTestingPanel,
            MontoyaApi api) {
        super(new BorderLayout());
        Objects.requireNonNull(flowisePanel, "flowisePanel");
        Objects.requireNonNull(projectPanel, "projectPanel");
        Objects.requireNonNull(sessionHandlerPanel, "sessionHandlerPanel");
        Objects.requireNonNull(accessTestingPanel, "accessTestingPanel");
        Objects.requireNonNull(api, "api");

        // Scroll instead of stacking rows on small windows.
        tabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        tabs.addTab("Flowise", flowisePanel);
        tabs.setToolTipTextAt(tabs.getTabCount() - 1, "Build and run reusable multi-step HTTP flows.");
        if (authenticationPanel != null) {
            tabs.addTab("Authentication", authenticationPanel);
            tabs.setToolTipTextAt(tabs.getTabCount() - 1, "Manage shared providers, actors, credentials, and auth state.");
        }
        if (authenticationPanel != null) {
            authenticationPanel.addSessionHandler(sessionHandlerPanel); // third sub-tab of Authentication
        } else {
            tabs.addTab("Session Handler", sessionHandlerPanel);
            tabs.setToolTipTextAt(tabs.getTabCount() - 1, "Apply scoped authentication and session state to Burp traffic.");
        }
        this.authenticationPanel = authenticationPanel;
        tabs.addTab("Access Testing", accessTestingPanel);
        tabs.setToolTipTextAt(tabs.getTabCount() - 1, "Build and execute access-control test matrices.");
        tabs.addTab("Project", projectPanel);
        tabs.setToolTipTextAt(tabs.getTabCount() - 1, "Project metadata, transport settings, import/export, and storage.");
        tabs.addChangeListener(event -> {
            if (tabs.getSelectedComponent() == projectPanel) {
                projectPanel.refreshProjectDataUsage();
            }
            if (authenticationPanel != null && tabs.getSelectedComponent() == authenticationPanel) {
                authenticationPanel.refreshUi();
            }
            if (tabs.getSelectedComponent() == accessTestingPanel) {
                accessTestingPanel.refreshUi();
            }
        });
        if (authenticationPanel != null) {
            accessTestingPanel.setAuthenticationNavigator(
                    () -> tabs.setSelectedComponent(authenticationPanel));
        }
        // Drawers (ui.component.Drawer) open over the tab that opened them; themed like tab content.
        overlayHost = new OverlayHost(tabs);
        overlayHost.setTabs(tabs);
        overlayHost.setThemeApplier(component -> {
            ThemeCoordinator.applyTheme(component, api);
            UiPolish.apply(component);
        });
        add(overlayHost, BorderLayout.CENTER);
        add(notices, BorderLayout.NORTH);
        // Outside the host: a drawer never covers the rail.
        rail = new ViewRail(overlayHost, tabs);
        rail.arrange("Live traffic", "Sessions", "Shadow", "Global Retry", "Watch");
        rail.arrange("Diagnostics", "Log");
        rail.arrange("Help", "Getting started");
        add(rail, BorderLayout.EAST, 0); // in front: names shown on hover cover the content
        flowisePanel.setViewRail(rail);

        ThemeCoordinator.applyTheme(this, api);
        UiPolish.apply(this);
    }

    @Override
    public void doLayout() {
        super.doLayout();
        rail.placeOverlay();
    }

    /** The rail overlaps the content while its names are out on hover. */
    @Override
    public boolean isOptimizedDrawingEnabled() {
        return rail == null || !rail.overlaying();
    }

    /** Anchor for drawers that belong to no tab: inside the overlay host, so they are real drawers, not windows. */
    public java.awt.Component drawerAnchor() {
        return overlayHost;
    }

    /** Closes every drawer, shown or stashed, without asking (extension unload). */
    public void closeDrawers() {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) overlayHost.disposeAll();
        else javax.swing.SwingUtilities.invokeLater(overlayHost::disposeAll);
    }

    /** Installs Manual Testing beside Flowise while keeping Project last. */
    public void installManualTesting(JPanel panel, MontoyaApi api) {
        if (manualTesting != null) throw new IllegalStateException("Manual workspace already installed");
        manualTesting = Objects.requireNonNull(panel);
        tabs.insertTab("Manual Testing", null, panel, "Edit independent request templates and test flows manually.", 1);
        if (panel instanceof dev.nquangit.corestra.ui.manual.ManualTestingPanel manual) manual.setViewRail(rail);
        ThemeCoordinator.applyTheme(panel, api); UiPolish.apply(panel);
    }

    /**
     * Installs Watch as a global view on the rail ({@link HotkeyAction#VIEW_WATCH}).
     *
     * @param panel Watch panel
     * @param api   Montoya API used for theming
     */
    public void installWatch(JPanel panel, MontoyaApi api) {
        installGlobalView("Watch", ViewRail.Icon.EYE, "Watch: before/after state checks around Repeater requests",
                panel, HotkeyAction.VIEW_WATCH, api);
    }

    /**
     * Installs Global Retry as a global view on the rail ({@link HotkeyAction#VIEW_GLOBAL_RETRY}).
     *
     * @param panel Global Retry panel
     * @param api   Montoya API used for theming
     */
    public void installGlobalRetry(JPanel panel, MontoyaApi api) {
        installGlobalView("Global Retry", ViewRail.Icon.RETRY,
                "Global Retry: retry rate-limited / WAF-blocked responses on live traffic", panel,
                HotkeyAction.VIEW_GLOBAL_RETRY, api);
    }

    /**
     * Installs Log as a global view on the rail ({@link HotkeyAction#VIEW_LOG}). A dot on its icon marks errors and
     * warnings reported since the Log was last on screen (the tooltip says how many).
     *
     * @param panel Log panel
     * @param api   Montoya API used for theming
     */
    public void installLog(dev.nquangit.corestra.ui.log.LogPanel panel, MontoyaApi api) {
        installGlobalView("Log", ViewRail.Icon.LOG, "Log: everything Corestra did at runtime (memory only)", panel,
                HotkeyAction.VIEW_LOG, api);
        panel.setUnseenListener(count -> rail.setNews("Log", count > 0
                ? count + " new error" + (count == 1 ? "" : "s") + "/warning" + (count == 1 ? "" : "s") : null));
        // Seen once the Log is really on screen (drawer shown, not stashed or behind another drawer).
        panel.addHierarchyListener(event -> { if (panel.isShowing()) panel.markSeen(); });
    }

    /**
     * Installs Sessions as a global view on the rail ({@link HotkeyAction#VIEW_SESSIONS}). A lasting dot marks paused
     * live session handling.
     *
     * @param panel Sessions panel
     * @param api   Montoya API used for theming
     */
    public void installSessions(dev.nquangit.corestra.ui.session.SessionQuickPanel panel, MontoyaApi api) {
        installGlobalView("Sessions", ViewRail.Icon.SESSION, "Sessions: switch, bind and authenticate session profiles",
                panel, HotkeyAction.VIEW_SESSIONS, api);
        // The rail dot names paused live handling and sessions whose automatic login is failing or paused.
        panel.setAlertListener(note -> rail.setAlert("Sessions", note));
    }

    /** Installs Shadow (replay of live traffic as other actors) as a global view; its count = rows not seen yet. */
    public void installShadow(dev.nquangit.corestra.ui.shadow.ShadowPanel panel, MontoyaApi api) {
        rail.addView("Shadow", ViewRail.Icon.SHADOW, "Shadow: live requests replayed as other actors, side by side",
                Objects.requireNonNull(panel));
        panel.setUnseenListener(count -> rail.setCount("Shadow", count));
        ThemeCoordinator.applyTheme(panel, api); UiPolish.apply(panel);
    }

    /** Installs the "Getting started" checklist as a global view on the rail (no hotkey; the palette opens it). */
    public void installGettingStarted(String name, JPanel panel, MontoyaApi api) {
        rail.addView(name, ViewRail.Icon.CHECKLIST, "Getting started: three recipes, each step jumps to where it is done",
                Objects.requireNonNull(panel));
        ThemeCoordinator.applyTheme(panel, api); UiPolish.apply(panel);
    }

    private void installGlobalView(String name, ViewRail.Icon icon, String title, JPanel panel, HotkeyAction key, MontoyaApi api) {
        Objects.requireNonNull(panel);
        rail.addView(name, icon, title, panel);
        rail.setHotkey(name, key);
        String id = "corestra.rail." + key.id();
        getActionMap().put(id, new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { rail.toggle(name); }

            // Window-wide, but only while Corestra is shown (like the command palette).
            @Override public boolean isEnabled() { return isShowing(); }
        });
        dev.nquangit.corestra.ui.component.HotkeyBinder.bind(this, WHEN_IN_FOCUSED_WINDOW, key, id);
        ThemeCoordinator.applyTheme(panel, api); UiPolish.apply(panel);
    }

    /** The view rail at Corestra's right edge. */
    public ViewRail viewRail() {
        return rail;
    }

    /** Titles of every top-level tab, in order. */
    public java.util.List<String> tabTitles() {
        java.util.List<String> titles = new java.util.ArrayList<>();
        for (int i = 0; i < tabs.getTabCount(); i++) titles.add(tabs.getTitleAt(i));
        return titles;
    }

    /** Selects the top-level tab titled {@code title}, or opens the rail view of that name (e.g. "Log"); returns its
     *  component, or null when there is neither. */
    public java.awt.Component showTab(String title) {
        int index = tabs.indexOfTab(title);
        if (index < 0 && authenticationPanel != null) { // Session Handler is a sub-tab of Authentication
            int auth = tabs.indexOfComponent(authenticationPanel);
            java.awt.Component sub = authenticationPanel.showSubTab(title);
            if (sub != null) {
                tabs.setSelectedIndex(auth);
                return sub;
            }
        }
        if (index < 0) return rail.show(title);
        tabs.setSelectedIndex(index);
        return tabs.getComponentAt(index);
    }

    /** The selected top-level tab's component. */
    public java.awt.Component selectedTab() {
        return tabs.getSelectedComponent();
    }

    /** Binds the command palette key (customizable, works anywhere inside the Corestra tab). */
    public void installCommandPalette(dev.nquangit.corestra.ui.palette.CommandRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        putClientProperty(dev.nquangit.corestra.ui.component.ChooserPopup.TOP_CENTER, Boolean.TRUE);
        getActionMap().put("corestraCommandPalette", new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) {
                dev.nquangit.corestra.ui.palette.CommandPalette.show(CorestraRootPanel.this, registry);
            }

            // Window-wide binding (works right after clicking a Corestra tab title), but only while Corestra is shown.
            @Override public boolean isEnabled() { return isShowing(); }
        });
        dev.nquangit.corestra.ui.component.HotkeyBinder.bind(this, WHEN_IN_FOCUSED_WINDOW,
                dev.nquangit.corestra.actions.HotkeyAction.COMMAND_PALETTE, "corestraCommandPalette");
        rail.setPaletteAction(() -> dev.nquangit.corestra.ui.palette.CommandPalette.show(this, registry),
                dev.nquangit.corestra.actions.HotkeyAction.COMMAND_PALETTE);
    }

    /** Navigates to the explicitly installed manual workspace. */
    public void showManualTesting() { if (manualTesting != null) tabs.setSelectedComponent(manualTesting); }

    private final JPanel notices = new JPanel(new BorderLayout()); // above the tabs: seen from every one of them
    private record SaveProblem(String reason, Runnable retry) { }
    private final java.util.Map<String, SaveProblem> saveProblems = new java.util.LinkedHashMap<>();
    private InlineMessage saveMessage;

    /**
     * Shows above the tabs, until a later save works, that {@code what} could not be saved; {@code reason} null = it is
     * saved now. Any thread.
     */
    public void showSaveProblem(String what, String reason, Runnable retry) {
        if (!javax.swing.SwingUtilities.isEventDispatchThread()) {
            javax.swing.SwingUtilities.invokeLater(() -> showSaveProblem(what, reason, retry));
            return;
        }
        if (reason == null) saveProblems.remove(what); else saveProblems.put(what, new SaveProblem(reason, retry));
        if (saveMessage != null) notices.remove(saveMessage);
        saveMessage = null;
        if (!saveProblems.isEmpty()) {
            String list = saveProblems.entrySet().stream().map(entry -> entry.getKey() + " (" + entry.getValue().reason() + ")")
                    .collect(java.util.stream.Collectors.joining(", "));
            InlineMessage message = new InlineMessage(UiPalette.Tone.BAD, "Not saved: " + list
                    + ". Your changes work now but are lost when Burp closes, unless a later save works.", "Retry", this::retrySaves);
            saveMessage = message;
            notices.add(message, BorderLayout.NORTH);
            UiPolish.apply(message);
        }
        notices.revalidate();
        notices.repaint();
    }

    private void retrySaves() {
        saveMessage.setMessage("Saving " + String.join(", ", saveProblems.keySet()) + " again…");
        List.copyOf(saveProblems.values()).forEach(problem -> problem.retry().run());
    }

    /** Shows a dismissible one-line banner above the tabs announcing a newer release. Call on the EDT. */
    public void showUpdateNotice(String current, String latest, String url) {
        JPanel banner = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 8, 4));
        banner.add(new javax.swing.JLabel("Corestra " + latest + " is available (installed: " + current
                + "). Download Corestra.jar from " + url));
        if (java.awt.Desktop.isDesktopSupported()
                && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
            javax.swing.JButton open = dev.nquangit.corestra.ui.component.StyledButton.primary("Open release page");
            open.addActionListener(e -> {
                try { java.awt.Desktop.getDesktop().browse(java.net.URI.create(url)); }
                catch (Exception ignored) { /* URL is still shown in the label */ }
            });
            banner.add(open);
        }
        javax.swing.JButton dismiss = dev.nquangit.corestra.ui.component.StyledButton.neutral("Dismiss");
        dismiss.addActionListener(e -> { notices.remove(banner); revalidate(); repaint(); });
        banner.add(dismiss);
        notices.add(banner, BorderLayout.SOUTH);
        UiPolish.apply(banner);
        revalidate();
        repaint();
    }
}
