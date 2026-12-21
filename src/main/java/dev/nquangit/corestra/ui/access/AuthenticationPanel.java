package dev.nquangit.corestra.ui.access;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.util.Objects;

/**
 * Root workspace for authentication providers and actor profiles shared by Flowise,
 * Session Handler, and Access Testing.
 */
public final class AuthenticationPanel extends JPanel {
    static final String LOCKED = "Authentication editing is locked while an Access Testing plan is running."
            + " Open editors are read-only until it ends.";
    private final AccessUiController controller;
    private final AuthProvidersPanel providersPanel;
    private final AuthProfilesPanel profilesPanel;
    private final JLabel statusLabel;
    private final JTabbedPane tabs;
    private final Timer lockTimer;

    /** Creates the shared authentication workspace. */
    public AuthenticationPanel(AccessUiController controller) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        providersPanel = new AuthProvidersPanel(controller);
        profilesPanel = new AuthProfilesPanel(controller);

        tabs = new JTabbedPane(JTabbedPane.TOP);
        tabs.addTab("Auth Providers", providersPanel);
        tabs.setToolTipTextAt(0,
                "Configure shared login, refresh, validation, injection, and retry behavior.");
        tabs.addTab("Auth Profiles", profilesPanel);
        tabs.setToolTipTextAt(1,
                "Manage shared actors, roles, credentials, and cached authentication state.");
        tabs.addChangeListener(event -> refreshSelectedTab(tabs));
        showTabActions();

        statusLabel = new JLabel(LOCKED) { // tone colours resolved at paint time (theme changes)
            @Override public Color getBackground() { return dev.nquangit.corestra.ui.component.UiPalette.Tone.WARN.background(); }
            @Override public Color getForeground() { return dev.nquangit.corestra.ui.component.UiPalette.Tone.WARN.foreground(); }
        };
        statusLabel.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        statusLabel.setOpaque(true);
        statusLabel.setFont(statusLabel.getFont().deriveFont(Font.BOLD));
        add(statusLabel, BorderLayout.NORTH);
        add(tabs, BorderLayout.CENTER);

        lockTimer = new Timer(500, event -> updateLockState());
        lockTimer.start();
        // Stopped in removeNotify: a running Swing timer keeps an unloaded extension (and its credentials) in memory.
        updateLockState();
    }

    /** Refreshes provider/profile data and the active-plan editing lock. */
    public void refreshUi() {
        providersPanel.refreshUi();
        profilesPanel.refreshUi();
        updateLockState();
    }

    /** Auth state may have changed outside the editors (a live login, an expire): Auth Profiles reloads; any thread. */
    public void authStateChanged() {
        profilesPanel.authStateChanged();
    }

    /** Adds the Session Handler as the third sub-tab (it is not an Authentication record list: no lock, no "+"). */
    public void addSessionHandler(java.awt.Component sessionHandler) {
        tabs.addTab("Session Handler", sessionHandler);
        tabs.setToolTipTextAt(tabs.getTabCount() - 1, "Apply scoped authentication and session state to Burp traffic.");
    }

    /** Remembers the Auth Profiles layout and folded groups in user preferences (bootstrap: Burp preferences). */
    public void usePreferences(java.util.function.Function<String, String> reader,
                               java.util.function.BiConsumer<String, String> writer) {
        profilesPanel.usePreferences(reader, writer);
    }

    /** Enables "Use for live traffic…" on Auth Profiles (menu and drawer): {@code action} gets an anchor and the id. */
    public void setLiveTrafficAction(java.util.function.BiConsumer<java.awt.Component, String> action) {
        profilesPanel.setLiveTrafficAction(action);
    }

    /** Enables "Open session profile" on Auth Profiles: {@code opener} gets the Auth Profile id. */
    public void setSessionOpener(java.util.function.Consumer<String> opener) {
        profilesPanel.setSessionOpener(opener);
    }

    /** Shows Auth Profiles with the profile {@code id} selected (its group unfolded). */
    public void showAuthProfile(String id) {
        showSubTab("Auth Profiles");
        profilesPanel.show(id);
    }

    /** Selects the sub-tab titled {@code title}; returns its component, or null when there is none. */
    public java.awt.Component showSubTab(String title) {
        int index = tabs.indexOfTab(title);
        if (index < 0) return null;
        tabs.setSelectedIndex(index);
        return tabs.getComponentAt(index);
    }

    private void refreshSelectedTab(JTabbedPane tabs) {
        if (tabs.getSelectedComponent() instanceof AccessTabPanel panel) {
            panel.refreshUi();
        }
        showTabActions();
        updateLockState();
    }

    // "+" / "⋯" of the selected list sit at the right of the sub-tab strip (FlatLaf trailing component).
    private void showTabActions() {
        tabs.putClientProperty("JTabbedPane.trailingComponent",
                tabs.getSelectedComponent() instanceof AccessTabPanel panel ? panel.tabActions() : null);
        tabs.revalidate();
        tabs.repaint();
    }

    private void updateLockState() {
        boolean locked = controller.isPlanRunning();
        providersPanel.setEditingEnabled(!locked);
        profilesPanel.setEditingEnabled(!locked);
        // Only shown while it matters; ignored right-click actions show a toast.
        statusLabel.setVisible(locked && tabs.getSelectedComponent() instanceof AccessTabPanel);
    }

    @Override
    public void addNotify() {
        super.addNotify();
        if (!lockTimer.isRunning()) lockTimer.start();
    }

    @Override
    public void removeNotify() {
        lockTimer.stop();
        super.removeNotify();
    }
}
