package dev.nquangit.corestra.ui.onboarding;

import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.ui.CorestraRootPanel;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;
import dev.nquangit.corestra.ui.palette.CommandPalette;
import dev.nquangit.corestra.ui.palette.CommandRegistry;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Wires onboarding: the "Getting started" rail view (opened by itself the first time Corestra is shown on an empty
 * project), its palette command, and "Help: …" palette commands for the wiki.
 */
public final class Onboarding {
    /** Rail view name. */
    public static final String VIEW = "Getting started";
    /** Palette group of the wiki commands. */
    static final String HELP = "Help";

    private Onboarding() {
    }

    /** Installs the view and commands. Call on the EDT after the palette is installed. */
    public static void install(CorestraRootPanel root, CommandRegistry palette, FlowWorkspaceController flowise,
                               AccessUiController access, SessionManager sessions, MontoyaApi api) {
        GettingStarted.Progress progress = progress(flowise, access, sessions);
        GettingStartedPanel panel = new GettingStartedPanel(progress, target -> navigate(root, target),
                () -> HelpPages.open(root, HelpPages.url("Getting-Started")));
        root.installGettingStarted(VIEW, panel, api);
        palette.register(() -> commands(root));
        root.addHierarchyListener(new HierarchyListener() {
            @Override
            public void hierarchyChanged(HierarchyEvent event) {
                if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0 || !root.isShowing()) return;
                root.removeHierarchyListener(this); // first time on screen only
                if (progress.empty()) SwingUtilities.invokeLater(() -> root.viewRail().show(VIEW));
            }
        });
    }

    /** "Getting started" plus one "Help: …" command per wiki topic. */
    static List<CommandRegistry.Command> commands(Component anchor, java.util.function.Consumer<String> showView,
                                                  java.util.function.BiConsumer<Component, String> openUrl) {
        List<CommandRegistry.Command> out = new ArrayList<>();
        out.add(new CommandRegistry.Command(CommandRegistry.ACTIONS, VIEW,
                "Three short recipes; each step ticks itself and jumps to where it is done", () -> showView.accept(VIEW)));
        for (Map.Entry<String, String> topic : HelpPages.TOPICS.entrySet()) {
            String url = HelpPages.url(topic.getValue());
            out.add(new CommandRegistry.Command(HELP, "Help: " + topic.getKey(), "Wiki page · opens in your browser",
                    () -> openUrl.accept(anchor, url)));
        }
        return out;
    }

    private static List<CommandRegistry.Command> commands(CorestraRootPanel root) {
        return commands(root, root::showTab, HelpPages::open);
    }

    /** A step's "Go": hides this view, then opens the tab (and sub-tab or Access step) where the step is done. */
    static void navigate(CorestraRootPanel root, GettingStarted.Target target) {
        if (root.viewRail().shown(VIEW)) root.viewRail().toggle(VIEW);
        switch (target) {
            case FLOWISE -> root.showTab("Flowise");
            case AUTH_PROVIDERS -> root.showTab("Auth Providers");
            case AUTH_PROFILES -> root.showTab("Auth Profiles");
            case SESSION_HANDLER -> root.showTab("Session Handler");
            case ACCESS_TEMPLATES -> accessStep(root, "TEMPLATES");
            case ACCESS_MATRIX -> accessStep(root, "MATRIX");
            case ACCESS_RESULTS -> accessStep(root, "RESULTS");
        }
    }

    /** Selects a step of the Access Testing stepper (a list of its {@code Step} constants), as a click would. */
    private static void accessStep(CorestraRootPanel root, String step) {
        Component tab = root.showTab("Access Testing");
        if (tab != null) CommandPalette.selectRow(tab, value -> value instanceof Enum<?> e && e.name().equals(step)
                && e.getDeclaringClass().getSimpleName().equals("Step"));
    }

    /** The project's state as the recipes read it (anonymous profiles are not actors). */
    static GettingStarted.Progress progress(FlowWorkspaceController flowise, AccessUiController access, SessionManager sessions) {
        return new GettingStarted.Progress() {
            @Override public boolean flowCaptured() { return !flowise.flows().isEmpty(); }

            @Override public boolean rulesAdded() {
                List<FlowStep> steps = flowise.flows().stream().map(FlowDefinition::steps).flatMap(List::stream).toList();
                return steps.stream().anyMatch(s -> !s.extractRules().isEmpty()) && steps.stream().anyMatch(s -> !s.injectRules().isEmpty());
            }

            @Override public boolean flowRun() { return flowise.lastExecutionResult() != null; }

            @Override public boolean providerWithLogin() {
                return access.authProviders().stream().anyMatch(p -> p.loginFlowId() != null && !p.loginFlowId().isBlank());
            }

            @Override public boolean actorProfile() { return !actors().isEmpty(); }

            @Override public boolean liveSession() {
                Set<String> actors = actors();
                return sessions.profiles().stream().anyMatch(p -> p.enabled() && actors.contains(p.linkedAuthProfileId()));
            }

            @Override public boolean twoActors() { return actors().size() >= 2; }

            @Override public boolean accessTargets() { return !access.templates().isEmpty() || !access.flowTargets().isEmpty(); }

            @Override public boolean matrixRows() { return !access.testCases().isEmpty(); }

            @Override public boolean results() { return !access.results().isEmpty(); }

            private Set<String> actors() {
                return access.authProfiles().stream().filter(p -> !p.anonymous()).map(AuthProfile::id).collect(Collectors.toSet());
            }
        };
    }
}
