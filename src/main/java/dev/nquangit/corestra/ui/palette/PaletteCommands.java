package dev.nquangit.corestra.ui.palette;

import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.access.auth.AuthProvider;
import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.actions.Hotkeys;
import dev.nquangit.corestra.actions.RunFlowAction;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowGroups;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.flow.execution.FlowEngine;
import dev.nquangit.corestra.flow.execution.OrganizerLog;
import dev.nquangit.corestra.session.SessionAction;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.ui.CorestraRootPanel;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.CollapsibleTabs;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UniqueLabels;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;
import dev.nquangit.corestra.ui.manual.ManualTestingPanel;
import dev.nquangit.corestra.ui.project.ProjectPanel;
import dev.nquangit.corestra.ui.session.SessionActionMenu;

import javax.swing.SwingWorker;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static dev.nquangit.corestra.ui.palette.CommandRegistry.ACTIONS;
import static dev.nquangit.corestra.ui.palette.CommandRegistry.GO_TO;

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
            root.showManualTesting();
            manualPanel.selectFlow(id);
        }));
        registry.register(() -> sessions.profiles().stream().map(profile -> new CommandRegistry.Command(GO_TO,
                "Session Handler › " + profile.displayName(), profile.enabled() ? "Session profile" : "Session profile (disabled)",
                () -> select(root, "Session Handler", null, v -> v instanceof SessionProfile p && p.id().equals(profile.id())))).toList());
        registry.register(() -> {
            List<CommandRegistry.Command> out = new ArrayList<>();
            for (AuthProvider provider : access.authProviders()) out.add(new CommandRegistry.Command(GO_TO,
                    "Authentication › " + provider.name(), "Auth Provider",
                    () -> select(root, "Authentication", "Auth Providers", named(provider.id(), provider.name()))));
            for (AuthProfile profile : access.authProfiles()) out.add(new CommandRegistry.Command(GO_TO,
                    "Authentication › " + profile.name(), "Auth Profile",
                    () -> select(root, "Authentication", "Auth Profiles", named(profile.id(), profile.name()))));
            return out;
        });
    }

    private static List<CommandRegistry.Command> actions(CorestraRootPanel root, FlowWorkspaceController flowise, SessionManager sessions) {
        List<CommandRegistry.Command> out = new ArrayList<>();
        FlowDefinition active = flowise.activeFlow();
        List<FlowDefinition> flows = new ArrayList<>(flowise.flows());
        if (active != null) flows.removeIf(f -> f.id().equals(active.id()));
        if (active != null) flows.addFirst(active); // the selected flow first
        List<String> labels = UniqueLabels.of(flows.stream().map(FlowGroups::displayName).toList());
        for (int i = 0; i < flows.size(); i++) {
            String id = flows.get(i).id();
            boolean isActive = active != null && id.equals(active.id());
            out.add(new CommandRegistry.Command(ACTIONS, "Run flow · " + labels.get(i),
                    isActive ? "Flowise · selected flow · sends requests" : "Flowise · sends requests",
                    () -> runFlow(root, flowise, id)));
        }
        for (SessionProfile profile : sessions.profiles()) {
            Map<SessionAction, String> problems = sessions.actionProblems(profile.id());
            List<CommandRegistry.Command> children = new ArrayList<>();
            for (SessionAction action : SessionAction.values()) {
                String problem = problems.get(action);
                children.add(new CommandRegistry.Command(ACTIONS, action.label(), problem,
                        problem == null ? () -> runAuth(root, sessions, profile.id(), action) : null));
            }
            out.add(new CommandRegistry.Command(ACTIONS, "Run Auth Now · " + profile.displayName(), "Session Handler", null, children));
        }
        out.add(new CommandRegistry.Command(ACTIONS, "Open Log", "Runtime log" + Hotkeys.hint(HotkeyAction.VIEW_LOG), () -> root.showTab("Log")));
        out.add(new CommandRegistry.Command(ACTIONS, "Open Sessions", "Quick session switches, binds and auth"
                + Hotkeys.hint(HotkeyAction.VIEW_SESSIONS), () -> root.showTab("Sessions")));
        out.add(new CommandRegistry.Command(ACTIONS, "Open Watch", "Before/after state checks" + Hotkeys.hint(HotkeyAction.VIEW_WATCH),
                () -> root.showTab("Watch")));
        out.add(new CommandRegistry.Command(ACTIONS, "Open Global Retry", "Retry rules for live traffic"
                + Hotkeys.hint(HotkeyAction.VIEW_GLOBAL_RETRY), () -> root.showTab("Global Retry")));
        out.add(new CommandRegistry.Command(ACTIONS, "Toggle details", "Collapse / restore detail tabs"
                + Hotkeys.hint(HotkeyAction.TOGGLE_DETAILS), () -> {
            CollapsibleTabs details = CommandPalette.find(root.selectedTab(), CollapsibleTabs.class);
            if (details == null) Toast.show(root, "This tab has no detail tabs to collapse");
            else details.toggleCollapsed();
        }));
        out.add(new CommandRegistry.Command(ACTIONS, "Validate Access project", "Access Testing · read-only, sends nothing", () -> {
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

    /** Opens a tab (and sub-tab), then selects the row {@code matches} picks, as a click would. */
    private static void select(CorestraRootPanel root, String tab, String subTab, Predicate<Object> matches) {
        Component shown = root.showTab(tab);
        if (shown == null) return;
        Component area = subTab == null ? shown : CommandPalette.selectTab(shown, subTab);
        if (!CommandPalette.selectRow(area == null ? shown : area, matches)) Toast.show(root, "Opened " + tab + "; select the row there");
    }

    /** Runs a Flowise flow like Execution > Run Flow (no run context), off the EDT; the result shows in Flowise. */
    static void runFlow(CorestraRootPanel root, FlowWorkspaceController controller, String flowId) {
        FlowDefinition flow = controller.flows().stream().filter(f -> f.id().equals(flowId)).findFirst().orElse(null);
        FlowEngine engine = controller.flowEngine();
        if (flow == null || engine == null) { Toast.show(root, "That flow no longer exists"); return; }
        root.showTab("Flowise");
        controller.setActiveFlow(flow);
        Toast.show(root, "Running " + flow.name() + "…");
        RunFlowAction action = new RunFlowAction(engine, Map.of(OrganizerLog.AREA, OrganizerLog.FLOWISE));
        new SwingWorker<ExecutionResult, Void>() {
            @Override protected ExecutionResult doInBackground() { return action.run(flow); }
            @Override protected void done() {
                try {
                    ExecutionResult result = get();
                    controller.setLastExecutionResult(result);
                    if (result.success()) Toast.success(root, flow.name() + " finished");
                    else Toast.error(root, flow.name() + " failed: " + result.failureMessage());
                } catch (Exception exception) {
                    Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                    CorestraLog.warn(CorestraLog.Area.FLOWISE, "Command palette", "Run flow " + flow.name() + " failed",
                            CorestraLog.describe(cause));
                    Toast.error(root, "Run failed: " + cause.getMessage());
                }
            }
        }.execute();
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
