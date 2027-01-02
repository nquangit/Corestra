package dev.nquangit.corestra.ui.palette;

import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.actions.Hotkeys;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowGroups;
import dev.nquangit.corestra.session.SessionAction;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.ui.CorestraRootPanel;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.access.AuthenticationPanel;
import dev.nquangit.corestra.ui.component.CollapsibleTabs;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.util.UniqueLabels;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;
import dev.nquangit.corestra.ui.manual.ManualTestingPanel;
import dev.nquangit.corestra.ui.project.ProjectPanel;
import dev.nquangit.corestra.ui.session.SessionActionMenu;
import dev.nquangit.corestra.ui.session.SessionHandlerPanel;

import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static dev.nquangit.corestra.ui.palette.CommandRegistry.GO_TO;
import static dev.nquangit.corestra.ui.palette.CommandRegistry.LOG_IN;
import static dev.nquangit.corestra.ui.palette.CommandRegistry.RUN;
import static dev.nquangit.corestra.ui.palette.CommandRegistry.VIEWS;

/** The palette's built-in providers, wired by bootstrap from the existing controllers and managers. */
public final class PaletteCommands {
    private PaletteCommands() {
    }

    /** Registers every provider. Commands that send traffic run off the EDT. */
    public static void install(CommandRegistry registry, CorestraRootPanel root, FlowWorkspaceController flowise,
                               FlowWorkspaceController manual, ManualTestingPanel manualPanel, SessionManager sessions,
                               AccessUiController access, ProjectPanel project) {
        registry.register(() -> actions(root, flowise, sessions));
        registry.register(() -> {
            List<CommandRegistry.Command> out = new ArrayList<>();
            for (String title : root.tabTitles()) out.add(new CommandRegistry.Command(GO_TO, title, "Tab", () -> root.showTab(title)));
            for (String page : project.pageNames()) out.add(new CommandRegistry.Command(GO_TO, "Project › " + page, "Settings page",
                    () -> { root.showTab("Project"); project.showPage(page); }));
            return out;
        });
        registry.register(() -> flows(GO_TO, "Flowise › ", "Flowise flow", flowise.flows(), id -> () -> {
            root.showTab("Flowise");
            flowise.flows().stream().filter(f -> f.id().equals(id)).findFirst().ifPresent(flowise::setActiveFlow);
        }));
        registry.register(() -> flows(GO_TO, "Manual Testing › ", "Manual flow", manual.flows(), id -> () -> {
            root.showTab("Manual Testing");
            manualPanel.selectFlow(id);
        }));
        registry.register(() -> sessions.listedProfiles().stream().map(profile -> new CommandRegistry.Command(GO_TO,
                "Session Handler › " + sessions.label(profile), profile.enabled() ? "Session profile" : "Session profile (disabled)",
                () -> { // through the panel: its filter may hide the row
                    Component tab = root.showTab("Session Handler");
                    SessionHandlerPanel panel = tab == null ? null : CommandPalette.find(tab, SessionHandlerPanel.class);
                    if (panel != null) panel.selectProfile(profile.id());
                    else Toast.show(root, "Opened Session Handler; select the row there");
                })).toList());
        registry.register(() -> {
            List<CommandRegistry.Command> out = new ArrayList<>();
            for (AuthProvider provider : access.activeAuthProviders()) out.add(new CommandRegistry.Command(GO_TO,
                    "Authentication › " + provider.name(), "Auth Provider",
                    () -> select(root, "Auth Providers", named(provider.id(), provider.name()))));
            for (AuthProfile profile : access.activeAuthProfiles()) if (!profile.anonymous()) out.add(new CommandRegistry.Command(GO_TO,
                    "Authentication › " + profile.label(), "Auth Profile", () -> { // through the panel: it opens a folded group
                        root.showTab("Auth Profiles");
                        AuthenticationPanel panel = CommandPalette.find(root, AuthenticationPanel.class);
                        if (panel != null) panel.showAuthProfile(profile.id());
                    }));
            for (DataProfile profile : access.dataProfiles()) out.add(new CommandRegistry.Command(GO_TO,
                    "Authentication › " + access.label(profile), "Data Profile", () -> {
                        root.showTab("Data Profiles");
                        AuthenticationPanel panel = CommandPalette.find(root, AuthenticationPanel.class);
                        if (panel != null) panel.showDataProfile(profile.id()); // through the panel: its filter may hide the row
                    }));
            return out;
        });
    }

    private static List<CommandRegistry.Command> actions(CorestraRootPanel root, FlowWorkspaceController flowise, SessionManager sessions) {
        List<CommandRegistry.Command> out = new ArrayList<>();
        FlowDefinition active = flowise.activeFlow();
        List<FlowDefinition> flows = flowise.flows();
        List<String> labels = UniqueLabels.of(flows.stream().map(FlowGroups::displayName).toList()); // numbered as under "Go to"
        for (int i = 0; i < flows.size(); i++) {
            String id = flows.get(i).id();
            boolean isActive = active != null && id.equals(active.id());
            CommandRegistry.Command run = new CommandRegistry.Command(RUN, "Run flow · " + labels.get(i),
                    isActive ? "Flowise · selected flow · sends requests" : "Flowise · sends requests",
                    () -> runFlow(root, flowise, id));
            if (isActive) out.addFirst(run); else out.add(run); // the selected flow first
        }
        for (SessionProfile profile : sessions.listedProfiles()) {
            Map<SessionAction, String> problems = sessions.actionProblems(profile.id());
            List<CommandRegistry.Command> children = new ArrayList<>();
            for (SessionAction action : SessionAction.values()) {
                String problem = problems.get(action);
                children.add(new CommandRegistry.Command(LOG_IN, action.label(), problem,
                        problem == null ? () -> runAuth(root, sessions, profile.id(), action) : null));
            }
            out.add(new CommandRegistry.Command(LOG_IN, "Run Auth Now · " + sessions.label(profile), "Session Handler", null, children));
        }
        out.add(new CommandRegistry.Command(VIEWS, "Open Log", "Runtime log" + Hotkeys.hint(HotkeyAction.VIEW_LOG), () -> root.showTab("Log")));
        out.add(new CommandRegistry.Command(VIEWS, "Open Sessions", "Quick session switches, binds and auth"
                + Hotkeys.hint(HotkeyAction.VIEW_SESSIONS), () -> root.showTab("Sessions")));
        out.add(new CommandRegistry.Command(VIEWS, "Open Watch", "Before/after state checks" + Hotkeys.hint(HotkeyAction.VIEW_WATCH),
                () -> root.showTab("Watch")));
        out.add(new CommandRegistry.Command(VIEWS, "Open Shadow", "Live requests replayed as other actors",
                () -> root.showTab("Shadow")));
        out.add(new CommandRegistry.Command(VIEWS, "Open Credentials", "Copy a user's login values, codes and tokens",
                () -> root.showTab("Credentials")));
        out.add(new CommandRegistry.Command(VIEWS, "Open Functions", "Flows with a name, for Scenarios and Repeater",
                () -> root.showTab("Functions")));
        out.add(new CommandRegistry.Command(VIEWS, "Open Global Retry", "Retry rules for live traffic"
                + Hotkeys.hint(HotkeyAction.VIEW_GLOBAL_RETRY), () -> root.showTab("Global Retry")));
        for (var view : root.tabViews()) out.add(new CommandRegistry.Command(VIEWS, "Open " + view.label() + " · " + view.tab(), view.title(),
                () -> root.showTab(view.name())));
        out.add(new CommandRegistry.Command(VIEWS, "Toggle details", "Collapse / restore detail tabs"
                + Hotkeys.hint(HotkeyAction.TOGGLE_DETAILS), () -> {
            CollapsibleTabs details = CommandPalette.find(root.selectedTab(), CollapsibleTabs.class);
            if (details == null) Toast.show(root, "This tab has no detail tabs to collapse");
            else details.toggleCollapsed();
        }));
        out.add(new CommandRegistry.Command(VIEWS, "Validate Access project", "Access Testing · read-only, sends nothing", () -> {
            Component tab = root.showTab("Access Testing");
            if (tab == null || !CommandPalette.click(tab, "Validate")) Toast.show(root, "Use Validate Project in Access Testing");
        }));
        return out;
    }

    /** One command per flow, labelled with group-qualified, unique names; {@code pick} gets the flow id. */
    private static List<CommandRegistry.Command> flows(String group, String prefix, String detail, List<FlowDefinition> flows,
                                                       java.util.function.Function<String, Runnable> pick) {
        List<String> labels = UniqueLabels.of(flows.stream().map(FlowGroups::displayName).toList());
        List<CommandRegistry.Command> out = new ArrayList<>();
        for (int i = 0; i < flows.size(); i++) {
            FlowDefinition flow = flows.get(i);
            out.add(new CommandRegistry.Command(group, prefix + labels.get(i),
                    detail + " · " + flow.steps().size() + (flow.steps().size() == 1 ? " request" : " requests"), pick.apply(flow.id())));
        }
        return out;
    }

    private static Predicate<Object> named(String id, String name) {
        return value -> value instanceof AuthProvider p ? p.id().equals(id)
                : value instanceof AuthProfile p ? p.id().equals(id)
                : name.equals(String.valueOf(value));
    }

    /** Opens a tab or a page of Authentication, then selects the row {@code matches} picks, as a click would. */
    private static void select(CorestraRootPanel root, String tab, Predicate<Object> matches) {
        Component shown = root.showTab(tab);
        if (shown == null) return;
        if (!CommandPalette.selectRow(shown, matches)) Toast.show(root, "Opened " + tab + "; select the row there");
    }

    /** Selects the flow in Flowise and clicks its ▶ Run flow, so the run shares the toolbar's state (Stop, Run Context). */
    static void runFlow(CorestraRootPanel root, FlowWorkspaceController controller, String flowId) {
        FlowDefinition flow = controller.flows().stream().filter(f -> f.id().equals(flowId)).findFirst().orElse(null);
        if (flow == null || controller.flowEngine() == null) { Toast.show(root, "That flow no longer exists"); return; }
        Component tab = root.showTab("Flowise");
        if (!controller.setActiveFlow(flow)) return; // refused (unsaved rule editor asked the user)
        SwingUtilities.invokeLater(() -> {
            if (tab == null || !CommandPalette.clickNamed(tab, FlowWorkspaceController.RUN_FLOW_BUTTON))
                Toast.show(root, "Run flow is not available now: another run is in progress or the flow has no enabled step");
        });
    }

    /** Runs one Session Handler action (same path as Run Auth Now ▾), off the EDT. */
    static void runAuth(CorestraRootPanel root, SessionManager sessions, String profileId, SessionAction action) {
        Toast.show(root, action.label() + "…");
        new SwingWorker<dev.nquangit.corestra.session.SessionAuthenticationResult, Void>() {
            @Override protected dev.nquangit.corestra.session.SessionAuthenticationResult doInBackground() {
                return sessions.run(profileId, action);
            }
            @Override protected void done() {
                try {
                    Toast.show(root, SessionActionMenu.describe(action, get()));
                } catch (Exception exception) {
                    Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                    CorestraLog.warn(CorestraLog.Area.SESSION, "Command palette", action.label() + " failed", CorestraLog.describe(cause));
                    Toast.error(root, action.label() + " failed: " + cause.getMessage());
                }
            }
        }.execute();
    }
}
