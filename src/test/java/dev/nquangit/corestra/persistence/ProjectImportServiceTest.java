package dev.nquangit.corestra.persistence;

import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowGroup;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.control.ConditionMatchPolicy;
import dev.nquangit.corestra.flow.control.StepAction;
import dev.nquangit.corestra.flow.control.StepActionType;
import dev.nquangit.corestra.flow.control.StepConditionActionRule;
import dev.nquangit.corestra.persistence.ProjectImportService.Mode;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectImportServiceTest {
    private final ProjectSerializer serializer = new ProjectSerializer(new FlowSerializer());
    private final AtomicInteger copies = new AtomicInteger();
    private final ProjectImportService service = new ProjectImportService(serializer, () -> 42L,
            () -> "copy-" + copies.incrementAndGet());

    @Test
    void mergeKeepsLocalAccessDataAndWarnsAboutRedactedValues() {
        ProjectDocument local = local();
        ProjectDocument other = new ProjectDocument(1, ProjectMetadata.createNew(), ProjectSettings.defaults(), List.of(),
                AccessWorkspace.empty().withAuthProvider(provider("p2", "flow-a")).withAuthProfile(profile("u1", "p1", "changed-name")),
                List.of(), null, Map.of(), List.of());
        var parsed = serializer.readProject(serializer.serializeProject(other)
                .replace("hunter2", "<redacted>")); // a file an older version sanitized

        var plan = service.plan(parsed, local, Map.of());

        AccessWorkspace merged = plan.merged().accessWorkspace();
        assertEquals(Set.of("p1", "p2"), merged.authProviders().keySet(), "local provider kept, new one added");
        assertEquals("changed-name", merged.authProfiles().get("u1").name(), "same id: the file's fields win");
        assertEquals("<redacted>", merged.authProfiles().get("u1").credentials().get("password"), "written as the file has it");
        assertTrue(plan.results().get(ProjectSection.ACCESS).redacted() > 0);
        assertTrue(plan.results().get(ProjectSection.ACCESS).warnings().getFirst().contains("<redacted>"));
        assertEquals(local.flows(), plan.merged().flows(), "merging no flows keeps the local ones");
        assertEquals(Mode.MERGE, plan.modes().get(ProjectSection.FLOWS), "a project file always holds flows");
    }

    @Test
    void importedShadowSettingsLandSwitchedOffAndThePreviewNamesUnsafeChoices() {
        dev.nquangit.corestra.shadow.ShadowConfig risky = new dev.nquangit.corestra.shadow.ShadowConfig(true, List.of("a"),
                List.of("PROXY", "INTRUDER", "SCANNER"), null, List.of(), List.of("GET", "POST", "DELETE"), null, null, null,
                0, 200, 2, 250);
        ProjectDocument other = new ProjectDocument(1, ProjectMetadata.createNew(), ProjectSettings.defaults().withShadow(risky),
                List.of(), AccessWorkspace.empty(), List.of(), null, Map.of(), List.of());
        var parsed = serializer.readProject(serializer.serializeProject(other));

        var plan = service.plan(parsed, local(), Map.of(ProjectSection.SETTINGS, Mode.REPLACE));

        assertFalse(plan.merged().settings().shadow().enabled(), "never switched on by an import");
        assertEquals(risky.methods(), plan.merged().settings().shadow().methods(), "the rest is imported as the file has it");
        String notes = String.join("\n", plan.results().get(ProjectSection.SETTINGS).warnings());
        assertTrue(notes.contains("switched off"), notes);
        assertTrue(notes.contains("POST, DELETE"), notes);
        assertTrue(notes.contains("Intruder, Scanner"), notes);
    }

    @Test
    void importedProfileVariablesLandOffForProxy() {
        ProfileVariableConfig on = new ProfileVariableConfig(true, false, true, ProfileVariableConfig.Scope.HOSTS, List.of("api.test"));
        ProjectDocument other = new ProjectDocument(1, ProjectMetadata.createNew(), ProjectSettings.defaults().withProfileVariables(on),
                List.of(), AccessWorkspace.empty(), List.of(), null, Map.of(), List.of());
        var parsed = serializer.readProject(serializer.serializeProject(other));

        var plan = service.plan(parsed, local(), Map.of(ProjectSection.SETTINGS, Mode.REPLACE));

        assertEquals(on.withProxy(false), plan.merged().settings().profileVariables());
        assertTrue(String.join(" ", plan.results().get(ProjectSection.SETTINGS).warnings()).contains("Variables are on for Proxy"));
    }

    @Test
    void replaceDropsLocalOnlyItems() {
        ProjectDocument local = local();
        ProjectDocument other = new ProjectDocument(1, ProjectMetadata.createNew(), ProjectSettings.defaults(), List.of(),
                AccessWorkspace.empty().withAuthProfile(profile("u1", "p1", "Alice")), List.of(), null, Map.of(), List.of());
        var parsed = serializer.readProject(serializer.serializeProject(other));

        var plan = service.plan(parsed, local, Map.of(ProjectSection.ACCESS, Mode.REPLACE));

        assertTrue(plan.merged().accessWorkspace().authProviders().isEmpty());
        assertTrue(plan.results().get(ProjectSection.ACCESS).removed() >= 1);
    }

    @Test
    void collidingFlowIsCopiedAndEveryReferenceFollowsTheCopy() {
        ProjectDocument local = local();
        FlowDefinition changedA = flow("flow-a", "Login v2", null);
        FlowDefinition child = flow("flow-c", "Uses login", "flow-a");
        ProjectDocument other = new ProjectDocument(1, ProjectMetadata.createNew(),
                ProjectSettings.defaults().withFlowGroups(List.of(new FlowGroup("g1", "Auth", 0, false, List.of("flow-a", "flow-c")))),
                List.of(changedA, child, local.flows().get(1)),
                AccessWorkspace.empty().withAuthProvider(provider("p2", "flow-a")), List.of(), null, Map.of(), List.of());
        var parsed = serializer.readProject(serializer.serializeProject(other));

        var plan = service.plan(parsed, local, Map.of());

        List<FlowDefinition> flows = plan.merged().flows();
        assertEquals(List.of("flow-a", "flow-b", "copy-1", "flow-c"), flows.stream().map(FlowDefinition::id).toList(),
                "identical flow-b skipped, changed flow-a copied, flow-c added");
        assertEquals("Login", flows.get(0).name(), "local flow untouched");
        assertEquals("copy-1", triggerTarget(flows.get(3)), "the new flow triggers the copy it came with");
        assertEquals("flow-a", triggerTarget(flows.get(1)), "local references stay");
        assertEquals(List.of("copy-1", "flow-c"), plan.merged().settings().flowGroups().getFirst().flowIds());
        assertEquals("copy-1", plan.merged().accessWorkspace().authProviders().get("p2").loginFlowId());
        assertEquals("flow-a", plan.merged().accessWorkspace().authProviders().get("p1").loginFlowId());
        var result = plan.results().get(ProjectSection.FLOWS);
        assertEquals(1, result.added());
        assertEquals(1, result.copied());
        assertEquals(1, result.unchanged());
    }

    @Test
    void unreadableSectionIsReportedAndKeptWhileTheOthersImport() {
        String file = serializer.serializeProject(new ProjectDocument(1, ProjectMetadata.createNew(),
                List.of(flow("flow-z", "New", null))))
                .replaceFirst("\"settings\":\\{", "\"settings\":\"broken\",\"oldSettings\":{");

        var parsed = serializer.readProject(file);
        assertNotNull(parsed.errors().get(ProjectSection.SETTINGS), parsed.errors().toString());
        var plan = service.plan(parsed, local(), Map.of(ProjectSection.SETTINGS, Mode.REPLACE));

        assertEquals(Mode.KEEP, plan.modes().get(ProjectSection.SETTINGS));
        assertEquals("10.9.9.9", plan.merged().settings().proxyHost());
        assertTrue(plan.merged().flows().stream().anyMatch(flow -> flow.id().equals("flow-z")));
    }

    @Test
    void applySnapshotsFirstAndUndoWritesTheSectionsBack() {
        FakeWorkspace workspace = new FakeWorkspace(local(), null);
        var undo = ProjectImportService.memoryStore();
        ProjectDocument other = new ProjectDocument(1, ProjectMetadata.createNew(), ProjectSettings.defaults(),
                List.of(flow("flow-z", "New", null)), AccessWorkspace.empty(), List.of(), null, Map.of(), List.of());
        var plan = service.plan(serializer.readProject(serializer.serializeProject(other)),
                workspace.data, Map.of(ProjectSection.FLOWS, Mode.REPLACE, ProjectSection.ACCESS, Mode.REPLACE));

        service.apply(plan, workspace, undo);
        assertEquals(List.of("flow-z"), workspace.data.flows().stream().map(FlowDefinition::id).toList());
        assertTrue(workspace.data.accessWorkspace().authProviders().isEmpty());
        var point = service.lastImport(undo).orElseThrow();
        assertEquals(42L, point.atMillis());
        assertTrue(point.sections().containsAll(EnumSet.of(ProjectSection.FLOWS, ProjectSection.ACCESS)));

        service.undo(workspace, undo);
        assertEquals(local().flows(), workspace.data.flows());
        assertEquals(local().accessWorkspace(), workspace.data.accessWorkspace());
        assertTrue(service.lastImport(undo).isEmpty());
    }

    @Test
    void failureHalfWayWritesThePreviousDataBack() {
        FakeWorkspace workspace = new FakeWorkspace(local(), ProjectSection.ACCESS);
        var undo = ProjectImportService.memoryStore();
        ProjectDocument other = new ProjectDocument(1, ProjectMetadata.createNew(), ProjectSettings.defaults(),
                List.of(flow("flow-z", "New", null)), AccessWorkspace.empty(), List.of(), null, Map.of(), List.of());
        var plan = service.plan(serializer.readProject(serializer.serializeProject(other)),
                workspace.data, Map.of(ProjectSection.FLOWS, Mode.REPLACE, ProjectSection.ACCESS, Mode.REPLACE));

        assertThrows(IllegalStateException.class, () -> service.apply(plan, workspace, undo));

        assertEquals(local().flows(), workspace.data.flows());
        assertEquals(local().accessWorkspace(), workspace.data.accessWorkspace());
        assertFalse(service.lastImport(undo).isPresent(), "nothing changed, so nothing to undo");
    }

    @Test
    void theUndoCopyHoldsOnlyTheSectionsTheImportChanges() {
        FakeWorkspace workspace = new FakeWorkspace(local(), null);
        var undo = ProjectImportService.memoryStore();
        var plan = service.plan(serializer.readProject(serializer.serializeFlows(List.of(flow("flow-z", "New", null)))),
                workspace.data, Map.of());

        service.apply(plan, workspace, undo);

        assertTrue(undo.load().contains("flow-a"), undo.load());
        assertFalse(undo.load().contains("hunter2"), "Access data is not part of a flow import");
        service.undo(workspace, undo);
        assertEquals(local().flows(), workspace.data.flows());
        assertEquals(local().accessWorkspace(), workspace.data.accessWorkspace());
    }

    @Test
    void dataChangedAfterThePreviewIsKeptByComputingThePlanAgain() {
        FakeWorkspace workspace = new FakeWorkspace(local(), null);
        var undo = ProjectImportService.memoryStore();
        var parsed = serializer.readProject(serializer.serializeFlows(List.of(flow("flow-z", "New", null))));
        var plan = service.plan(parsed, workspace.data, Map.of());
        workspace.setFlows(List.of(flow("flow-a", "Login", null), flow("flow-late", "Added by a run", null)));

        assertThrows(ProjectImportService.ChangedMeanwhile.class, () -> service.apply(plan, workspace, undo));
        assertTrue(service.lastImport(undo).isEmpty(), "nothing written, nothing to undo");

        service.apply(parsed, plan, workspace, undo);
        assertEquals(List.of("flow-a", "flow-late", "flow-z"), workspace.data.flows().stream().map(FlowDefinition::id).toList());
        service.undo(workspace, undo);
        assertEquals(List.of("flow-a", "flow-late"), workspace.data.flows().stream().map(FlowDefinition::id).toList());
    }

    @Test
    void aNewSavedResponseAloneAlsoCountsAsChanged() {
        FakeWorkspace workspace = new FakeWorkspace(local(), null);
        var plan = service.plan(serializer.readProject(serializer.serializeFlows(List.of(flow("flow-z", "New", null)))),
                workspace.data, Map.of());
        FlowDefinition login = workspace.data.flows().getFirst();
        workspace.setFlows(List.of(new FlowDefinition(login.id(), login.name(), login.description(), login.enabled(),
                login.steps().stream().map(step -> step.withLastResponseRaw("bmV3")).toList(), login.rules(),
                login.aggregation(), login.triggerConfig()), workspace.data.flows().get(1)));

        assertThrows(ProjectImportService.ChangedMeanwhile.class,
                () -> service.apply(plan, workspace, ProjectImportService.memoryStore()));
    }

    @Test
    void dataThatKeepsChangingIsNeverOverwritten() {
        FakeWorkspace workspace = new FakeWorkspace(local(), null) {
            private int changes;

            @Override public ProjectDocument current() {
                setFlows(List.of(flow("live", "Response " + ++changes, null)));
                return super.current();
            }
        };
        var undo = ProjectImportService.memoryStore();
        undo.save("{\"at\":7,\"sections\":[\"FLOWS\"]}");
        var parsed = serializer.readProject(serializer.serializeFlows(List.of(flow("flow-z", "New", null))));

        var refused = assertThrows(ProjectImportService.ChangedMeanwhile.class,
                () -> service.apply(parsed, service.plan(parsed, workspace.current(), Map.of()), workspace, undo));

        assertTrue(refused.getMessage().startsWith("Nothing was imported: Flowise flows kept changing"), refused.getMessage());
        assertEquals(List.of("live"), workspace.data.flows().stream().map(FlowDefinition::id).toList());
        assertEquals(7L, service.lastImport(undo).orElseThrow().atMillis(), "the older undo copy is kept");
    }

    @Test
    void aRefusedStepWritesNothingAndSaysOnlyItsReason() {
        FakeWorkspace workspace = new FakeWorkspace(local(), null) {
            @Override public void inOneStep(Runnable check, Runnable write) {
                throw new IllegalStateException("Stop the active Access Testing plan");
            }
        };
        var undo = ProjectImportService.memoryStore();
        var plan = service.plan(serializer.readProject(serializer.serializeFlows(List.of(flow("flow-z", "New", null)))),
                workspace.data, Map.of());

        var refused = assertThrows(IllegalStateException.class, () -> service.apply(plan, workspace, undo));

        assertEquals("Stop the active Access Testing plan", refused.getMessage());
        assertEquals(local().flows(), workspace.data.flows());
        assertTrue(service.lastImport(undo).isEmpty());
    }

    @Test
    void flowOnlyFileImportsAsTheFlowsSection() {
        var parsed = serializer.readProject(serializer.serializeFlows(List.of(flow("flow-z", "New", null))));
        assertEquals(EnumSet.of(ProjectSection.FLOWS), parsed.importable());
        var plan = service.plan(parsed, local(), Map.of());
        assertEquals(EnumSet.of(ProjectSection.FLOWS), plan.changed());
        assertEquals(3, plan.merged().flows().size());
    }

    private static String triggerTarget(FlowDefinition flow) {
        return flow.steps().getFirst().conditionActionRules().getFirst().actions().getFirst().parameters().get("flowId");
    }

    private static ProjectDocument local() {
        AccessWorkspace access = AccessWorkspace.empty().withAuthProvider(provider("p1", "flow-a"))
                .withAuthProfile(profile("u1", "p1", "Alice"));
        return new ProjectDocument(1, ProjectMetadata.createNew(), ProjectSettings.defaults().withProxyHost("10.9.9.9"),
                List.of(flow("flow-a", "Login", null), flow("flow-b", "Orders", "flow-a")),
                access, List.of(), null, Map.of(), List.of());
    }

    private static AuthProvider provider(String id, String loginFlowId) {
        return new AuthProvider(id, "Provider " + id, "", true, loginFlowId, "", "", List.of(), List.of(), List.of(),
                AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY);
    }

    private static AuthProfile profile(String id, String providerId, String name) {
        return new AuthProfile(id, name, "user", providerId, Map.of("username", "alice", "password", "hunter2"),
                new AuthState(Map.of(), Map.of(), Map.of(), 0L, 0L), true);
    }

    private static FlowDefinition flow(String id, String name, String triggers) {
        FlowStep step = new FlowStep(id + "-s1", "Step", true, "",
                new StoredRequestTemplate("GET", "https", "example.com", 443, "/", List.of(), ""),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        if (triggers != null) {
            step = step.withConditionActionRules(List.of(new StepConditionActionRule("r1", "Always", true,
                    ConditionMatchPolicy.ALL, List.of(), List.of(new StepAction("a1", "Run", true,
                    StepActionType.TRIGGER_FLOW, Map.of("flowId", triggers))))));
        }
        return new FlowDefinition(id, name, "", true, List.of(step), FlowRuleSet.empty(), AggregationPlan.disabled(),
                FlowTriggerConfig.none());
    }

    /** Live data in memory; writing {@code failOn} throws after the sections before it were written. */
    private static class FakeWorkspace implements ProjectImportService.Workspace {
        ProjectDocument data;
        private final ProjectSection failOn;
        private boolean failed;

        FakeWorkspace(ProjectDocument data, ProjectSection failOn) {
            this.data = data;
            this.failOn = failOn;
        }

        void setFlows(List<FlowDefinition> flows) {
            data = new ProjectDocument(1, data.metadata(), data.settings(), flows, data.accessWorkspace(),
                    data.accessEvidence(), null, data.accessReportDrafts(), data.sessionProfiles());
        }

        @Override public ProjectDocument current() { return data; }

        @Override public void write(ProjectDocument document, Set<ProjectSection> sections) {
            for (ProjectSection section : sections) {
                if (section == failOn && !failed) {
                    failed = true;
                    throw new IllegalStateException("disk full");
                }
                data = switch (section) {
                    case FLOWS -> new ProjectDocument(1, data.metadata(), data.settings(), document.flows(),
                            data.accessWorkspace(), data.accessEvidence(), null, data.accessReportDrafts(), data.sessionProfiles());
                    case ACCESS -> new ProjectDocument(1, data.metadata(), data.settings(), data.flows(),
                            document.accessWorkspace(), document.accessEvidence(), null, document.accessReportDrafts(), data.sessionProfiles());
                    case SETTINGS -> new ProjectDocument(1, data.metadata(), document.settings(), data.flows(),
                            data.accessWorkspace(), data.accessEvidence(), null, data.accessReportDrafts(), data.sessionProfiles());
                    default -> data;
                };
            }
        }
    }

    @Test void undoCopyIsKeptWhenPuttingBackFailsWithAnError() {
        ProjectSerializer serializer = new ProjectSerializer(new FlowSerializer());
        ProjectImportService service = new ProjectImportService(serializer, () -> 42L, () -> "copy");
        ProjectDocument local = new ProjectDocument(1, ProjectMetadata.createNew(),
                ProjectSettings.defaults().withProxyHost("10.9.9.9"), List.of(),
                dev.nquangit.corestra.access.workspace.AccessWorkspace.empty(), List.of(), null, Map.of(), List.of());
        ProjectDocument other = new ProjectDocument(1, ProjectMetadata.createNew(),
                ProjectSettings.defaults().withProxyHost("1.1.1.1"), List.of(),
                dev.nquangit.corestra.access.workspace.AccessWorkspace.empty(), List.of(), null, Map.of(), List.of());
        ProjectDocument[] live = {local};
        int[] writes = {0};
        var workspace = new ProjectImportService.Workspace() {
            @Override public ProjectDocument current() { return live[0]; }
            @Override public void write(ProjectDocument document, Set<ProjectSection> sections) {
                if (writes[0]++ == 0) live[0] = document; // written, then a later section fails
                throw new OutOfMemoryError("Java heap space");
            }
        };
        var undo = ProjectImportService.memoryStore();
        var plan = service.plan(serializer.readProject(serializer.serializeProject(other)), local,
                Map.of(ProjectSection.SETTINGS, ProjectImportService.Mode.REPLACE));
        Throwable failed = assertThrows(Throwable.class, () -> service.apply(plan, workspace, undo));
        assertEquals("1.1.1.1", live[0].settings().proxyHost(), "the imported data is still there");
        assertTrue(service.lastImport(undo).isPresent(), "undo copy must be kept");
    }
}
