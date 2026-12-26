package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.nquangit.corestra.access.persistence.AccessWorkspaceSerializer;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.workspace.AccessWorkspace;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.flow.execution.TestFlowEngineFactory;
import dev.nquangit.corestra.http.csrf.CsrfFields;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService.MutableHttpRequest;
import dev.nquangit.corestra.persistence.ProjectImportService.Mode;
import dev.nquangit.corestra.session.SessionAuthConfig;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.session.SessionSchedulerConfig;
import dev.nquangit.corestra.session.SessionScope;
import dev.nquangit.corestra.session.SessionState;
import dev.nquangit.corestra.ui.access.AccessUiController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Method;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The CSRF switch and field names of an Auth Provider survive storage, import and copies; the tokens are never stored. */
class CsrfFieldsPersistenceTest {
    private static final CsrfFields FIELDS = new CsrfFields(true, List.of("_token", "X-My-Csrf"));
    private final ProjectSerializer serializer = new ProjectSerializer(new FlowSerializer());
    private final AccessWorkspaceSerializer workspaces = new AccessWorkspaceSerializer();

    @Test
    void aProviderStoredBeforeTheFeatureLoadsSwitchedOffWithTheCommonNames() {
        ObjectNode stored = workspaces.serialize(workspace(FIELDS), List.of());
        assertTrue(((ObjectNode) stored.at("/authProviders/shop")).remove("csrf") != null, "the field was there to remove");

        AuthProvider loaded = workspaces.deserialize(stored).workspace().authProviders().get("shop");

        assertEquals(new CsrfFields(false, CsrfFields.COMMON), loaded.csrf());
    }

    @Test
    void theWorkspaceDocumentStoresExactlyTheSwitchAndTheNames() throws Exception {
        String text = workspaces.serialize(workspace(FIELDS), List.of()).toString();
        JsonNode stored = new ObjectMapper().readTree(text);

        assertEquals("{\"enabled\":true,\"names\":[\"_token\",\"X-My-Csrf\"]}", stored.at("/authProviders/shop/csrf").toString());
        assertEquals(provider(FIELDS), workspaces.deserialize(stored).workspace().authProviders().get("shop"));
    }

    @ParameterizedTest
    @EnumSource(Mode.class)
    void importingAProjectFileTakesTheFilesSettingUnlessTheSectionIsKept(Mode mode) {
        CsrfFields local = new CsrfFields(true, List.of("local-field"));
        var parsed = serializer.readProject(serializer.serializeProject(project(workspace(FIELDS), List.of())));

        var plan = new ProjectImportService(serializer, () -> 1L, () -> "copy")
                .plan(parsed, project(workspace(local), List.of()), Map.of(ProjectSection.ACCESS, mode));

        assertEquals(mode == Mode.KEEP ? local : FIELDS, plan.merged().accessWorkspace().authProviders().get("shop").csrf());
    }

    @Test
    void duplicatingAProviderKeepsTheSetting() {
        InMemoryAccessRepository repository = new InMemoryAccessRepository();
        repository.saveAuthProvider(provider(FIELDS));

        AuthProvider copy = new AccessUiController(repository).duplicateAuthProvider("shop");

        assertEquals(FIELDS, repository.authProvider(copy.id()).orElseThrow().csrf());
    }

    @Test
    void everyOtherCopyMethodOfAProviderKeepsTheSetting() throws Exception {
        List<Method> copies = Stream.of(AuthProvider.class.getMethods())
                .filter(method -> method.getName().startsWith("with") && !method.getName().equals("withCsrf")).toList();
        assertTrue(copies.size() >= 5, copies.toString());
        for (Method copy : copies) {
            Class<?> type = copy.getParameterTypes()[0];
            Object argument = type == boolean.class ? (Object) true : type == List.class ? List.of() : null;
            assertEquals(FIELDS, ((AuthProvider) copy.invoke(provider(FIELDS), argument)).csrf(), copy.getName());
        }
    }

    @Test
    void aTokenTheSessionKnowsIsNotInTheExportedProject() {
        InMemoryAccessRepository access = new InMemoryAccessRepository();
        access.saveAuthProvider(provider(FIELDS));
        access.saveAuthProfile(new AuthProfile("alice", "Alice", "user", "shop", Map.of(),
                new AuthState(Map.of("session", "stored-session"), Map.of(), Map.of(), 0, 0), true));
        SessionProfileRepository sessions = new SessionProfileRepository();
        sessions.saveProfile(new SessionProfile("s", "Alice", true, false, SessionScope.custom(List.of()), "alice",
                SessionAuthConfig.defaults(), SessionSchedulerConfig.disabled(), SessionState.empty(), List.of(), List.of()));
        SessionManager manager = new SessionManager(sessions, List::of, TestFlowEngineFactory.withHttpClient(request -> {
            throw new AssertionError("no send");
        }), new ExtractionService(), Clock.systemUTC(), access, new AuthManager(access, (flowId, actor, provider, env, purpose, mode) -> {
            throw new AssertionError("no login");
        }, new AuthRuleEvaluator(), Clock.systemUTC()), new AuthInjectionRuleRenderer());

        manager.csrf().learn("s", 0, "app.test", "/form", List.of(), List.of("Content-Type: text/html"), "<input name=_token value=known-token>");

        var request = new MutableHttpRequest("POST /save?_token=old HTTP/1.1", List.of("Host: app.test"), "");
        assertEquals("POST /save?_token=known-token HTTP/1.1", manager.csrf().apply("s", "app.test", request, List.of(), false, true).request().requestLine());
        String file = serializer.serializeProject(project(access.snapshot(), sessions.loadProfiles()));
        assertTrue(file.contains("stored-session"), "the session itself is in the file");
        assertFalse(file.contains("known-token"), file);
    }

    private static AuthProvider provider(CsrfFields fields) {
        return new AuthProvider("shop", "Shop", "", true, "", "", "", List.of(), List.of(), List.of(), null, null).withCsrf(fields);
    }

    private static AccessWorkspace workspace(CsrfFields fields) {
        return AccessWorkspace.empty().withAuthProvider(provider(fields));
    }

    private static ProjectDocument project(AccessWorkspace access, List<SessionProfile> sessions) {
        return new ProjectDocument(1, ProjectMetadata.createNew(), ProjectSettings.defaults(), List.of(), access, List.of(), null,
                Map.of(), sessions);
    }
}
