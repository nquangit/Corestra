package dev.nquangit.corestra.ui.access;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.util.Objects;

/**
 * Root workspace for authentication providers and actor profiles shared by Flowise,
 * Session Handler, and Access Testing. Both lists are usually short, so they share one view:
 * providers above, profiles below, each at full width (the providers table has nine columns,
 * which a left/right split would squeeze in a 1280-px Burp window).
 */
public final class AuthenticationPanel extends JPanel {
    private final AccessUiController controller;
    private final AuthProvidersPanel providersPanel;
    private final AuthProfilesPanel profilesPanel;
    private final JLabel statusLabel;
    private final Timer lockTimer;

    /** Creates the shared authentication workspace. */
    public AuthenticationPanel(AccessUiController controller) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        providersPanel = new AuthProvidersPanel(controller);
        profilesPanel = new AuthProfilesPanel(controller);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                section(providersPanel, "Auth Providers",
                        "Configure shared login, refresh, validation, injection, and retry behavior."),
                section(profilesPanel, "Auth Profiles",
                        "Manage shared actors, roles, credentials, and cached authentication state."));
        split.setResizeWeight(0.5);
        split.setContinuousLayout(true);
        split.setBorder(BorderFactory.createEmptyBorder());

        statusLabel = new JLabel("Authentication editing is locked while an Access Testing plan is running.");
        statusLabel.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        add(statusLabel, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);

        lockTimer = new Timer(500, event -> updateLockState());
        lockTimer.start();
        updateLockState();
    }

    /** Refreshes provider/profile data and the active-plan editing lock. */
    public void refreshUi() {
        providersPanel.refreshUi();
        profilesPanel.refreshUi();
        updateLockState();
    }

    private static JComponent section(JComponent panel, String title, String tooltip) {
        panel.setBorder(BorderFactory.createTitledBorder(title));
        panel.setToolTipText(tooltip);
        return panel;
    }

    private void updateLockState() {
        boolean locked = controller.isPlanRunning();
        providersPanel.setEditingEnabled(!locked);
        profilesPanel.setEditingEnabled(!locked);
        // Only shown while it matters: right-click actions are silently ignored during a running plan.
        statusLabel.setVisible(locked);
    }
}
