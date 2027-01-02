package dev.nquangit.corestra.actions;

import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthKeepAliveConfig;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.auth.runtime.AuthRuleEvaluator;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.transform.ProfileValues;
import dev.nquangit.corestra.integration.CorestraSessionHttpHandler;
import dev.nquangit.corestra.integration.ManualTestMessages;
import dev.nquangit.corestra.integration.ProfileVariableFill;
import dev.nquangit.corestra.persistence.ProfileVariableConfig;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionProfileRepository;
import dev.nquangit.corestra.ui.component.ChooserPopup.Action;
import dev.nquangit.corestra.ui.component.ChooserPopup.Option;
import dev.nquangit.corestra.ui.scenario.CallDialog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.JPanel;
import javax.swing.JTextArea;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static dev.nquangit.corestra.integration.ManualTestMessages.header;
import static dev.nquangit.corestra.integration.ManualTestMessages.proxy;
import static dev.nquangit.corestra.integration.ManualTestMessages.service;
import static org.junit.jupiter.api.Assertions.*;

/** The quick list with the real Session Handler: who the request belongs to, what a pick does, what it says. */
@ResourceLock("MontoyaObjectFactory")
@ResourceLock("ProfileValues")
class QuickListActionTest {
    private static final long NOW = 61_000;
    private static final String OTP = "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP";

    private final InMemoryAccessRepository access = new InMemoryAccessRepository();
    private final List<String> copied = new ArrayList<>();
    private MontoyaObjectFactory previous;
    private SessionManager manager;
    private CorestraSessionHttpHandler handler;
    private FlowSenderGroupTest flows = new FlowSenderGroupTest();
    private QuickListAction list;
    private boolean paused;

    @BeforeEach void setUp() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = ManualTestMessages.factory();
        access.saveAuthProvider(new AuthProvider("provider", "Login", "", true, "login", "", "",
                List.of(new AuthInjectionRule("token", "token", true, AuthInjectionLocation.COOKIE, "token", "{{auth.token}}", AuthInjectionMode.OVERRIDE)),
                List.of(), List.of(), AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, 3_600L, AuthKeepAliveConfig.disabled(), List.of()));
        AuthManager auth = new AuthManager(access, (flowId, actor, p, env, purpose, mode) -> { throw new AssertionError("a login"); },
                new AuthRuleEvaluator(), Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));
        manager = new SessionManager(new SessionProfileRepository(), List::of,
                dev.nquangit.corestra.flow.execution.TestFlowEngineFactory.withHttpClient(r -> { throw new AssertionError("a request"); }),
                new ExtractionService(), Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC), access, auth, new AuthInjectionRuleRenderer());
        user("alice", "Alice", "alice-pw");
        user("bob", "Bob", "bob-pw");
        ProfileValues.install(() -> List.of(
                new ProfileValues.Profile("Alice", Set.of("auth", "credentials"), true, 0, Map.of("credentials.password", "alice-pw")),
                new ProfileValues.Profile("Bob", Set.of("auth", "credentials"), true, 0, Map.of("credentials.password", "bob-pw"))));
        handler = new CorestraSessionHttpHandler(manager, new InjectionService());
        handler.setProfileVariables(new ProfileVariableFill(ProfileVariableConfig::defaults));
        handler.setLivePaused(() -> paused);
        var flowise = flows.controller();
        FlowSender sender = new FlowSender(flowise, flows.controller(), null, null, List::of, g -> { }, List::of);
        list = new QuickListAction(sender, manager::profiles, access::authProfiles, manager::requestTemplateValues,
                SessionProfile::linkedAuthProfileId, handler::personOf, handler::whyNotFilled,
                new CallDialog(List::of, function -> Map.of(), () -> "k", () -> { }), copied::add, () -> NOW);
    }

    private void user(String id, String name, String password) {
        Map<String, String> credentials = new LinkedHashMap<>();
        credentials.put("username", id);
        credentials.put("password", password);
        credentials.put("otp", OTP);
        access.saveAuthProfile(new AuthProfile(id, name, "USER", "provider", credentials,
                new AuthState(Map.of("token", "t-" + id), Map.of(), Map.of(), 10_000_000, 1_000), true));
        manager.createLinkedProfile(id, name, true).orElseThrow();
    }

    @AfterEach void restore() {
        ObjectFactoryLocator.FACTORY = previous;
        ProfileValues.reset();
    }

    private QuickListAction.Place place(String actor, String tool, JTextArea text) {
        var headers = new ArrayList<>(List.of(header("Host", "app.test")));
        if (actor != null) headers.add(header("X-Corestra-User", actor));
        HttpRequest request = ManualTestMessages.request(service("app.test", 443, true), "POST", "/pay", headers, "");
        HttpRequestResponse pair = proxy(HttpRequestResponse.class, (p, m, a) -> m.getName().equals("request") ? request : null);
        MessageEditorHttpRequestResponse editor = proxy(MessageEditorHttpRequestResponse.class, (p, m, a) -> m.getName().equals("requestResponse") ? pair : null);
        return new QuickListAction.Place(text == null ? new JPanel() : text, editor, List.of(pair), tool,
                text == null ? null : InsertVariableAction.target(editor, text), false);
    }

    private static List<String> labels(List<Option> rows) { return rows.stream().map(Option::label).toList(); }

    private static Option row(List<Option> rows, String... path) {
        Option found = null;
        for (String label : path) {
            List<Option> level = rows;
            found = level.stream().filter(o -> o.label().equals(label)).findFirst().orElseThrow(() -> new AssertionError(label + " not in " + labels(level)));
            rows = found.children();
        }
        return found;
    }

    @Test void thePersonOfTheRequestComesFirstThenTheRequestThenTheOthers() {
        var listing = list.listing(place("Alice", "REPEATER", new JTextArea("x")));
        assertEquals("Alice (from X-Corestra-User)", listing.title());
        List<String> labels = labels(listing.rows());
        assertEquals(List.of("username", "password", "otp · code now"), labels.subList(0, 3));
        assertTrue(labels.containsAll(List.of("{{credentials.password}}", "{{auth.token}}", CallDialog.BEFORE, CallDialog.AFTER, "Become someone else", "Bob (USER)", "Runtime values")), labels.toString());
        assertFalse(labels.contains("Alice (USER)"));
        assertTrue(labels.indexOf("{{auth.token}}") < labels.indexOf(CallDialog.BEFORE) && labels.indexOf("Become someone else") < labels.indexOf("Bob (USER)"));
        assertEquals("the code when it is sent", row(listing.rows(), "{{totp:credentials.otp}}").detail());
        assertEquals("Enter inserts at the caret · Ctrl+C copies", ((Action) listing.rows().getFirst().onPick()).says());
    }

    @Test void withoutASessionPlaceholdersSayTheyStayText() {
        var listing = list.listing(place(null, "REPEATER", new JTextArea("x")));
        assertEquals("No session matches: everyone", listing.title());
        assertEquals("stays text: no session handles this request", row(listing.rows(), "Runtime values", "{{runtime.uuid}}").detail());
        assertEquals("bob-pw", row(listing.rows(), "Bob (USER)", "{{profile.bob.credentials.password}}").detail(), "Repeater fills these without a session");
        assertTrue(row(list.listing(place(null, "SCANNER", null)).rows(), "Bob (USER)", "{{profile.bob.credentials.password}}").detail().startsWith("stays text: "));
        paused = true;
        assertEquals("As captured, live session handling is paused (Sessions view): everyone", list.listing(place("Alice", "REPEATER", null)).title());
    }

    @Test void aRequestThatWouldBeStoppedSaysWhy() {
        var listing = list.listing(place("Carol", "REPEATER", null));
        assertEquals("Would be stopped as it is: everyone", listing.title());
        assertTrue(listing.subtitle().contains("Carol"), listing.subtitle());
    }

    @Test void enterInsertsTheRawValueOverTheSelectionAndCtrlCCopies() {
        JTextArea text = new JTextArea("pw=OLD&x=1");
        text.select(3, 6);
        Option password = row(list.listing(place("Alice", "REPEATER", text)).rows(), "password");
        assertEquals("Enter replaces the selection · Ctrl+C copies", ((Action) password.onPick()).says());
        ((Action) password.onPick()).copy().run();
        assertEquals(List.of("alice-pw"), copied);
        password.onPick().run();
        assertEquals("pw=alice-pw&x=1", text.getText());
        assertEquals(1, copied.size());
    }

    @Test void whereNothingCanBeWrittenEnterCopies() {
        var listing = list.listing(place("Alice", "PROXY", null));
        Option password = row(listing.rows(), "password");
        assertEquals("Enter copies", ((Action) password.onPick()).says());
        password.onPick().run();
        assertEquals(List.of("alice-pw"), copied);
        assertNull(row(listing.rows(), "Become someone else").onPick());
        assertFalse(labels(listing.rows()).contains(CallDialog.BEFORE));
        var none = list.listing(new QuickListAction.Place(new JPanel(), null, List.of(), "", null, false));
        assertEquals("No request here: everyone", none.title());
        assertEquals(List.of("Alice (USER)", "Bob (USER)", "Runtime values"), labels(none.rows()));
    }

    @Test void inACorestraScreenTheLaneOrRunDecides() {
        var live = place("Alice", "EXTENSIONS", new JTextArea("x"));
        var listing = list.listing(new QuickListAction.Place(live.anchor(), live.editor(), live.requests(), live.tool(), live.target(), true));
        assertEquals("The lane or run decides who sends this: everyone", listing.title());
        assertTrue(listing.subtitle().endsWith("not in Access Testing"), listing.subtitle());
        assertFalse(labels(listing.rows()).contains("Become someone else"));
    }

    @Test void codesFollowTheClock() {
        var rows = list.listing(place("Alice", "PROXY", null)).rows();
        assertNotEquals(row(rows, "otp · code now").detail(), row(QuickListAction.at(rows, NOW + 40_000), "otp · code now").detail());
        assertNotEquals(row(rows, "Bob (USER)", "otp · code now").detail(), row(QuickListAction.at(rows, NOW + 40_000), "Bob (USER)", "otp · code now").detail());
    }

    @Test void twoUsersOfOneNameStandUnderTheirCompanies() {
        user("globex", "maker", "globex-pw");
        user("acme", "maker", "acme-pw");
        access.saveAuthProfile(access.authProfile("globex").orElseThrow().withGroup("GLOBEX Ltd"));
        access.saveAuthProfile(access.authProfile("acme").orElseThrow().withGroup("ACME Corp"));
        List<Option> makers = list.listing(place("Alice", "REPEATER", null)).rows().stream().filter(o -> o.label().equals("maker (USER)")).toList();
        assertEquals(List.of("Other people · ACME Corp", "Other people · GLOBEX Ltd"), makers.stream().map(Option::group).toList());
        assertEquals(List.of("maker · ACME Corp (USER)", "maker · GLOBEX Ltd (USER)"), makers.stream().map(Option::path).toList());
        ((Action) row(List.of(makers.get(1)), "maker (USER)", "password").onPick()).run();
        assertEquals(List.of("globex-pw"), copied);
    }
}
