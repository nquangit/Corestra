package dev.nquangit.corestra.integration;

import burp.api.montoya.http.message.HttpHeader;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.http.transform.ProfileValues;
import dev.nquangit.corestra.persistence.ProfileVariableConfig;
import dev.nquangit.corestra.persistence.ProfileVariableConfig.Scope;
import dev.nquangit.corestra.persistence.ProfileVariableConfig.Variable;
import dev.nquangit.corestra.session.SessionTrafficContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("MontoyaObjectFactory")
@ResourceLock("ProfileValues")
class ProfileVariableFillTest {
    private static final String TOKEN = "{{profile.alice.auth.token}}";
    private MontoyaObjectFactory previous;
    private ProfileVariableConfig config = ProfileVariableConfig.defaults();
    private final ProfileVariableFill fill = new ProfileVariableFill(() -> config);

    @BeforeEach void setUp() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = ManualTestMessages.factory();
        ProfileValues.install(() -> List.of(new ProfileValues.Profile("Alice", Set.of("auth", "credentials"), true, 0,
                Map.of("auth.token", "a+b/c d", "auth.id", "7", "auth.broken", "x\r\nX-Evil: 1"))));
    }

    @AfterEach void tearDown() {
        ObjectFactoryLocator.FACTORY = previous;
        ProfileValues.reset();
    }

    @Test
    void repeaterAndIntruderAreFilledByDefaultInHeadersPathAndBody() {
        HttpRequest request = request("/u/{{profile.alice.auth.id}}", TOKEN, "text/plain", "{\"t\":\"" + TOKEN + "\",\"n\":\"{{profile.alice.auth.id|number}}\"}");
        for (String tool : List.of("REPEATER", "INTRUDER")) {
            HttpRequest sent = run(request, tool, false).request();
            assertEquals("/u/7", sent.path());
            assertEquals("a+b/c d", sent.headerValue("X-Token"));
            assertEquals("{\"t\":\"a+b/c d\",\"n\":7}", sent.bodyToString());
        }
        config = new ProfileVariableConfig(false, true, false, null, null);
        assertSame(request, run(request, "REPEATER", true).request());
        assertSame(request, run(request, "SCANNER", true).request());
    }

    @Test
    void proxyIsOffByDefaultAndLeavesANote() {
        List<String> told = new ArrayList<>();
        fill.setUnfilledListener(() -> told.add("x"));
        HttpRequest request = request("/", TOKEN, "text/plain", "");

        assertSame(request, run(request, "PROXY", true).request());
        assertSame(request, run(request, "PROXY", true).request());

        assertEquals(TOKEN, fill.lastUnfilled().placeholder());
        assertEquals("api.test", fill.lastUnfilled().host());
        assertEquals(1, told.size(), "the same note is told once");
        config = config.withProxy(true);
        assertNull(fill.lastUnfilled(), "out of date once the setting changed");
    }

    @Test
    void proxyIsFilledOnlyForAllowedHosts() {
        HttpRequest request = request("/", TOKEN, "text/plain", "");
        config = new ProfileVariableConfig(true, true, true, Scope.BURP_TARGET_SCOPE, List.of());
        assertEquals("a+b/c d", run(request, "PROXY", true).request().headerValue("X-Token"));
        assertSame(request, run(request, "PROXY", false).request());
        assertNotNull(fill.lastUnfilled());

        config = new ProfileVariableConfig(true, true, true, Scope.HOSTS, List.of("other.test"));
        assertSame(request, run(request, "PROXY", true).request(), "Burp's scope does not count for a host list");
        config = new ProfileVariableConfig(true, true, true, Scope.HOSTS, List.of(" API.test "));
        assertEquals("a+b/c d", run(request, "PROXY", false).request().headerValue("X-Token"));
        config = new ProfileVariableConfig(true, true, true, Scope.HOSTS, List.of());
        assertSame(request, run(request, "PROXY", true).request(), "no host listed = none");
    }

    @Test
    void notesOnlyTheFirstVariablesOfARequest() {
        Map<String, String> left = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 1_000; i++) left.put("auth.k" + i, "off");
        List<String> notes = ProfileVariableFill.inWords(left);
        assertEquals(21, notes.size());
        assertEquals("{{auth.k0}} sent as written: off", notes.getFirst());
        assertEquals("… and 980 more sent as written", notes.getLast());
        assertTrue(ProfileVariableFill.inWords(Map.of("auth." + "a".repeat(5_000), "off")).getFirst().length() < 150, "a long name is cut");
    }

    @Test
    void proxyFillsOnlyThePickedKinds() {
        config = new ProfileVariableConfig(true, true, true, Scope.BURP_TARGET_SCOPE, List.of(), Set.of(Variable.PROFILE, Variable.AUTH));
        String password = "{{profile.alice.credentials.password}}";
        HttpRequest request = request("/?p=%7B%7Bprofile.alice.credentials.password%7D%7D", TOKEN, "text/plain", password);

        HttpRequest sent = run(request, "PROXY", true).request();
        assertEquals("a+b/c d", sent.headerValue("X-Token"));
        assertEquals(password, sent.bodyToString(), "it would need Credentials too; a missing value does not stop it either");
        assertEquals(request.path(), sent.path());
        assertEquals(password, fill.lastUnfilled().placeholder());
        assertEquals("Credentials variables are off in Proxy", fill.lastUnfilled().reason());

        config = new ProfileVariableConfig(true, true, true, Scope.BURP_TARGET_SCOPE, List.of(), Set.of(Variable.AUTH));
        assertSame(request, run(request, "PROXY", true).request(), "a named profile needs Profile");
        assertEquals("a+b/c d", run(request("/", TOKEN, "text/plain", ""), "REPEATER", true).request().headerValue("X-Token"),
                "the kinds are for Proxy only");
    }

    @Test
    void percentEncodedPlaceholdersGetPercentEncodedValues() {
        String encoded = "%7B%7Bprofile.alice.auth.token%7D%7D";
        HttpRequest form = request("/s?q=" + encoded + "&r=%7b%7bother%7d%7d", "1", "application/x-www-form-urlencoded; charset=utf-8",
                "a=" + encoded + "&b=%7B%7B+profile.alice.auth.id+%7C+md5+%7D%7D");
        HttpRequest sent = run(form, "REPEATER", true).request();
        assertEquals("/s?q=a%2Bb%2Fc%20d&r=%7b%7bother%7d%7d", sent.path());
        assertEquals("a=a%2Bb%2Fc%20d&b=8f14e45fceea167a5a36dedd4bea2543", sent.bodyToString());

        HttpRequest json = request("/", "1", "application/json", encoded);
        assertEquals(encoded, run(json, "REPEATER", true).request().bodyToString(), "only forms are percent-encoded");
    }

    @Test
    void aValueThatCannotBeFilledStopsTheRequest() {
        assertTrue(run(request("/", "{{profile.bob.auth.token}}", "text/plain", ""), "REPEATER", true).problem().contains("'bob'"));
        assertTrue(run(request("/%7B%7Bprofile.alice.auth.nope%7D%7D", "", "text/plain", ""), "REPEATER", true).problem()
                .contains("auth.nope"));
        assertTrue(run(request("/", "{{profile.alice.auth.token|number}}", "text/plain", ""), "REPEATER", true).problem()
                .contains("transform failed"));
        var split = run(request("/", "{{profile.alice.auth.broken}}", "text/plain", ""), "REPEATER", true);
        assertTrue(split.problem().contains("line break"));
        assertNull(split.request());
    }

    private ProfileVariableFill.Result run(HttpRequest request, String tool, boolean inScope) {
        return fill.fill(request, new SessionTrafficContext(tool, inScope, "POST", "api.test", request.path(),
                request.headers().stream().map(Object::toString).toList(), request.bodyToString()), 1_000);
    }

    private static HttpRequest request(String path, String token, String contentType, String body) {
        List<HttpHeader> headers = List.of(ManualTestMessages.header("Host", "api.test"),
                ManualTestMessages.header("X-Token", token), ManualTestMessages.header("Content-Type", contentType));
        return ManualTestMessages.request(ManualTestMessages.service("api.test", 443, true), "POST", path, headers, body);
    }
}
