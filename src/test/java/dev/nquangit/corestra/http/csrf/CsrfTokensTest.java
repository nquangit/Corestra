package dev.nquangit.corestra.http.csrf;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.inject.InjectionService.MutableHttpRequest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CsrfTokensTest {
    private static final String HTML = "Content-Type: text/html; charset=utf-8";
    private static final String FORM = "Content-Type: application/x-www-form-urlencoded";
    private final CsrfFields fields = new CsrfFields(true, CsrfFields.COMMON);
    private final CsrfTokens tokens = new CsrfTokens(new InjectionService());

    private void page(String target, String html) {
        tokens.learn(fields, "app.test", target, List.of(HTML), html);
    }

    private CsrfTokens.Applied send(String line, String body, String... headers) {
        return tokens.apply(fields, "app.test", new MutableHttpRequest(line, List.of(headers), body));
    }

    private String post(String path, String body) {
        return send("POST " + path + " HTTP/1.1", body, FORM).request().body();
    }

    @Test
    void eachFormGetsItsOwnTokenAndNothingElseChanges() {
        page("/account/edit?x=1", """
                <!-- <input name="_token" value="commented"> -->
                <form method=post action='/account/email'><input type=hidden name=_token value=email1></form>
                <form action="password?a=1"><input value="p&#43;w&amp;1" type="hidden" name="_token" /></form>
                <form><input name="_token" value="same-page"></form><formula name="_token" value="no">""");

        assertEquals("a=%20x&_token=email1&b=", post("/account/email", "a=%20x&_token=old&b="));
        assertEquals("_token=p%2Bw%261", post("/account/password", "_token=old"));
        assertEquals("_token=same-page", post("/account/edit", "_token=old"));
        assertEquals("a=1", post("/account/email", "a=1"), "a field is never added");
    }

    @Test
    void theAnswerToAPostBringsTheTokenOfTheNextStep() {
        page("/wizard/1", "<form action=/wizard/2><input name=csrf_token value=one></form>");
        assertEquals("csrf_token=one", post("/wizard/2", "csrf_token=captured"));
        page("/wizard/2", "<form action=/wizard/3><input name=csrf_token value=two></form>");
        assertEquals("csrf_token=two", post("/wizard/3", "csrf_token=captured"));
    }

    @Test
    void anUnknownFormUsesThePageTokenBeforeAnotherFormsToken() {
        page("/a", "<meta name='csrf-token' content='whole-page'><form action=/x><input name=authenticity_token value=only-x></form>");
        assertEquals("authenticity_token=whole-page", post("/y", "authenticity_token=old"));
        assertEquals("whole-page", header(send("POST /api HTTP/1.1", "", "x-csrf-token: old"), "x-csrf-token"));
    }

    @Test
    void aTokenOfAnOpenPageIsSentOnceBeforeANewerOneReplacesIt() {
        page("/f", "<form action=/f><input name=_token value=tab1></form>");
        page("/f", "<form action=/f><input name=_token value=tab2></form>");
        assertEquals("_token=tab1", post("/f", "_token=tab1"));
        assertEquals("_token=tab2", post("/f", "_token=tab1"));
        assertTrue(send("POST /f HTTP/1.1", "_token=tab1", FORM).replaced().getFirst().contains("already sent once"));
    }

    @Test
    void withoutAKnownTokenTheRequestStaysAndSaysWhy() {
        MutableHttpRequest request = new MutableHttpRequest("POST /f HTTP/1.1", List.of(FORM), "_token=old");
        CsrfTokens.Applied applied = tokens.apply(fields, "app.test", request);
        assertSame(request, applied.request());
        assertTrue(applied.missing().getFirst().contains("no token seen yet on app.test"), applied.toString());

        page("/f", "<input name=_token value=mine>");
        assertEquals("_token=old", tokens.apply(fields, "evil.test", request).request().body(), "never sent to another host");
        assertEquals("_token={{auth.csrf}}", post("/f", "_token={{auth.csrf}}"), "a typed placeholder wins");
    }

    @Test
    void jsonQueryMultipartAndHeaderFieldsAreReplaced() {
        tokens.learn(fields, "app.test", "/session", List.of("Content-Type: application/json"), "{\"data\":[{\"csrf_token\":\"j\"}]}");
        assertEquals("{ \"a\": 1, \"m\": {\"csrf_token\": \"j\"} }", send("POST /api HTTP/1.1",
                "{ \"a\": 1, \"m\": {\"csrf_token\": \"old\"} }", "Content-Type: application/json").request().body());
        assertEquals("GET /x?q=1&csrf_token=j HTTP/1.1", send("GET /x?q=1&csrf_token=old HTTP/1.1", "").request().requestLine());
        String upload = "--b\r\nContent-Disposition: form-data; name=\"csrf_token\"\r\n\r\n%s\r\n--b\r\nContent-Disposition: form-data; "
                + "name=\"f\"; filename=\"csrf_token\"\r\n\r\n%s\r\n--b--\r\n";
        String type = "Content-Type: multipart/form-data; boundary=b";
        assertEquals(upload.formatted("j", "x"), send("POST /up HTTP/1.1", upload.formatted("old", "x"), type).request().body());
        CsrfTokens.Applied binary = send("POST /up HTTP/1.1", upload.formatted("old", "\u00ff"), type);
        assertEquals(upload.formatted("old", "\u00ff"), binary.request().body());
        assertTrue(binary.missing().toString().contains("binary"), binary.toString());
    }

    @Test
    void sapFetchAnswersAreReadAndTheFetchRequestIsLeftAlone() {
        tokens.learn(fields, "app.test", "/odata", List.of("X-CSRF-Token: sap"), "");
        tokens.learn(fields, "app.test", "/odata", List.of("x-csrf-token: Required"), "");
        assertEquals("Fetch", header(send("GET /odata HTTP/1.1", "", "X-CSRF-Token: Fetch"), "X-CSRF-Token"));
        assertEquals("sap", header(send("POST /odata HTTP/1.1", "", "X-CSRF-Token: old"), "X-CSRF-Token"));
    }

    @Test
    void doubleSubmitSendsTheCookieThatBelongsToTheToken() {
        tokens.learn(fields, "app.test", "/", List.of("Set-Cookie: XSRF-TOKEN=a%3D; Path=/", "Set-Cookie: csrftoken=dj; Path=/", HTML),
                "<form action=/dj><input name=csrfmiddlewaretoken value=masked></form>");
        CsrfTokens.Applied angular = send("POST /api HTTP/1.1", "", "Cookie: s=1; XSRF-TOKEN=old", "X-XSRF-TOKEN: old");
        assertEquals("a=", header(angular, "X-XSRF-TOKEN"));
        assertEquals("s=1; XSRF-TOKEN=a%3D", header(angular, "Cookie"));
        CsrfTokens.Applied django = send("POST /dj HTTP/1.1", "csrfmiddlewaretoken=old", FORM, "Cookie: csrftoken=old");
        assertEquals("csrfmiddlewaretoken=masked", django.request().body());
        assertEquals("csrftoken=dj", header(django, "Cookie"));
    }

    @Test
    void aProviderStoredBeforeThisFeatureLoadsWithItOffAndTheSettingSurvivesARoundTrip() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        AuthProvider old = mapper.readValue("{\"id\":\"p\",\"name\":\"P\",\"enabled\":true}", AuthProvider.class);
        assertEquals(CsrfFields.disabled(), old.csrf());
        AuthProvider on = old.withCsrf(new CsrfFields(true, List.of(" t ", "", "t"))).withArchived(true).withWhoami(null);
        assertEquals(List.of("t"), on.csrf().names());
        assertEquals(on, mapper.readValue(mapper.writeValueAsString(on), AuthProvider.class));
    }

    private static String header(CsrfTokens.Applied applied, String name) {
        return applied.request().headers().stream().filter(line -> line.startsWith(name + ":"))
                .map(line -> line.substring(name.length() + 1).strip()).findFirst().orElse(null);
    }
}
