package dev.nquangit.corestra.http.csrf;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.inject.InjectionService.MutableHttpRequest;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class CsrfTokensTest {
    private static final BiPredicate<InjectRule.Target, String> NO_RULES = (where, name) -> false;
    private static final String HTML = "Content-Type: text/html; charset=utf-8";
    private static final String FORM = "Content-Type: application/x-www-form-urlencoded";
    private final CsrfFields fields = new CsrfFields(true, CsrfFields.COMMON);
    private final CsrfTokens tokens = new CsrfTokens(new InjectionService());

    private void page(String target, String html) {
        tokens.learn(fields, "app.test", target, List.of(), List.of(HTML), html);
    }

    private CsrfTokens.Applied send(String line, String body, String... headers) {
        return tokens.apply(fields, "app.test", new MutableHttpRequest(line, List.of(headers), body), NO_RULES, false, true);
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
    void aRequestThatIsOnlyShownUsesNoToken() {
        page("/f", "<form action=/f><input name=_token value=tab1></form>");
        MutableHttpRequest open = new MutableHttpRequest("POST /f HTTP/1.1", List.of(FORM), "_token=tab1");
        assertEquals("_token=tab1", tokens.apply(fields, "app.test", open, NO_RULES, false, false).request().body());
        page("/f", "<form action=/f><input name=_token value=tab2></form>");
        assertEquals("_token=tab1", post("/f", "_token=tab1"), "still the unsent token of the open page");
        assertEquals(List.of("_token from /f"), send("POST /f HTTP/1.1", "_token=old", FORM).replaced());
    }

    @Test
    void sendingTheNewestTokenAgainSaysThatItWasAlreadySent() {
        page("/f", "<form action=/f><input name=_token value=one></form>");
        assertEquals(List.of(), send("POST /f HTTP/1.1", "_token=one", FORM).kept());
        CsrfTokens.Applied again = send("POST /f HTTP/1.1", "_token=one", FORM);
        assertEquals("_token=one", again.request().body());
        assertTrue(again.kept().getFirst().contains("already sent once"), again.toString());
    }

    @Test
    void oneUnsentTokenInTwoFieldsStaysInBoth() {
        page("/f", "<form action=/f><input name=_token value=tab1></form>");
        page("/f", "<form action=/f><input name=_token value=tab2></form>");
        MutableHttpRequest both = send("POST /f?_token=tab1 HTTP/1.1", "_token=tab1", FORM).request();
        assertEquals("POST /f?_token=tab1 HTTP/1.1 _token=tab1", both.requestLine() + " " + both.body());
    }

    @Test
    void aPageHandedOverStillCompressedIsRead() throws Exception {
        for (String encoding : List.of("gzip", "deflate")) {
            var bytes = new java.io.ByteArrayOutputStream();
            try (var out = encoding.equals("gzip") ? new java.util.zip.GZIPOutputStream(bytes) : new java.util.zip.DeflaterOutputStream(bytes)) {
                out.write(("<form action=/z><input name=_token value=" + encoding + "></form>").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            tokens.learn(fields, "app.test", "/z", List.of(), List.of(HTML, "Content-Encoding: " + encoding),
                    bytes.toString(java.nio.charset.StandardCharsets.ISO_8859_1));
            assertEquals("_token=" + encoding, post("/z", "_token=old"));
        }
    }

    @Test
    void withoutAKnownTokenTheRequestStaysAndSaysWhy() {
        MutableHttpRequest request = new MutableHttpRequest("POST /f HTTP/1.1", List.of(FORM), "_token=old");
        CsrfTokens.Applied applied = tokens.apply(fields, "app.test", request, NO_RULES, false, true);
        assertSame(request, applied.request());
        assertTrue(applied.missing().getFirst().contains("no token seen yet on app.test"), applied.toString());

        page("/f", "<input name=_token value=mine>");
        assertEquals("_token=old", tokens.apply(fields, "evil.test", request, NO_RULES, false, true).request().body(), "never sent to another host");
        assertEquals("_token={{auth.csrf}}", post("/f", "_token={{auth.csrf}}"), "a typed placeholder wins");
    }

    @Test
    void jsonQueryMultipartAndHeaderFieldsAreReplaced() {
        tokens.learn(fields, "app.test", "/session", List.of(), List.of("Content-Type: application/json"), "{\"data\":[{\"csrf_token\":\"j\"}]}");
        assertEquals("{ \"a\": 1, \"m\": {\"csrf_token\": \"j\"} }", send("POST /api HTTP/1.1",
                "{ \"a\": 1, \"m\": {\"csrf_token\": \"old\"} }", "Content-Type: application/json").request().body());
        assertEquals("GET /x?q=1&csrf_token=j HTTP/1.1", send("GET /x?q=1&csrf_token=old HTTP/1.1", "").request().requestLine());
        String upload = "--b\r\nContent-Disposition: form-data; name=\"csrf_token\"\r\n\r\n%s\r\n--b\r\nContent-Disposition: form-data; "
                + "name=\"f\"; filename=\"csrf_token\"\r\n\r\n%s\r\n--b--\r\n";
        String type = "Content-Type: multipart/form-data; boundary=b";
        assertEquals(upload.formatted("j", "x"), send("POST /up HTTP/1.1", upload.formatted("old", "x"), type).request().body());
    }

    private static final String MULTIPART = "Content-Type: multipart/form-data; boundary=b";

    /** The file comes first, as in most upload forms, and is named like the field. */
    private static String upload(String file, String token) {
        return "--b\r\nContent-Disposition: form-data; name=\"f\"; filename=\"csrf_token\"\r\nContent-Type: image/png\r\n\r\n" + file
                + "\r\n--b\r\nContent-Disposition: form-data; name=\"csrf_token\"\r\n\r\n" + token + "\r\n--b--\r\n";
    }

    @Test
    void aBinaryUploadGetsTheTokenAndItsFileStaysAsItIs() {
        page("/f", "<form action=/up><input name=csrf_token value=a-longer-token></form>");
        String file = IntStream.range(0, 512).mapToObj(i -> String.valueOf((char) (i & 0xFF))).collect(Collectors.joining());
        CsrfTokens.Applied applied = send("POST /up HTTP/1.1", upload(file, "old"), MULTIPART);
        assertEquals(upload(file, "a-longer-token"), applied.request().body());
        assertEquals(List.of(), applied.missing());
    }

    @Test
    void aMultipartFormInsideTheUploadedFileIsNotTheField() {
        page("/f", "<form action=/up><input name=csrf_token value=new></form>");
        String file = upload("x", "in-file").replace("--b", "--inner");
        assertEquals(upload(file, "new"), send("POST /up HTTP/1.1", upload(file, "old"), MULTIPART).request().body());
    }

    @Test
    void aMultipartBodyDecodedAsTextIsLeftAloneWithTheReason() {
        page("/f", "<form action=/up><input name=csrf_token value=new></form>");
        CsrfTokens.Applied applied = send("POST /up HTTP/1.1", upload("\u20ac", "old"), MULTIPART);
        assertEquals(upload("\u20ac", "old"), applied.request().body());
        assertEquals(List.of(), applied.replaced());
        assertTrue(applied.missing().toString().contains("csrf_token: not replaced, the multipart body"), applied.toString());
    }

    @Test
    void hugeUploadsAreSearchedInLinearTime() {
        page("/f", "<form action=/up><input name=csrf_token value=new></form>");
        String part = "Content-Disposition: form-data; name=\"csrf_token\"";
        for (String file : List.of((part + "\r\n").repeat(40_000), part.repeat(40_000), (part + "\r\n") + "line\r\n".repeat(400_000),
                "x\r\n" + "Content-Disposition:" + "; name=\"csrf_token\"".repeat(100_000), "; ".repeat(1_000_000)))
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertEquals(upload(file, "new"),
                    send("POST /up HTTP/1.1", upload(file, "old"), MULTIPART).request().body()));
    }

    @Test
    void aSessionWideTokenIsReplacedByTheNewestWhereverItCameFrom() {
        page("/profile", "<meta name=csrf-token content=one><form action=/password><input name=_token value=one></form>"
                + "<form action=/email><input name=_token value=one></form>");
        page("/home", "<form action=/search><input name=_token value=two></form>"); // the app changed it, e.g. with the password
        assertEquals("_token=two", post("/email", "_token=captured"));
        assertEquals("two", header(send("POST /api HTTP/1.1", "", "X-CSRF-TOKEN: captured"), "X-CSRF-TOKEN"));
    }

    @Test
    void tokensThatDifferOnOnePageStayWithTheirForms() {
        CsrfFields nonce = new CsrfFields(true, List.of("_wpnonce"));
        // The same action twice gives the same nonce; it is still not the token of the whole session.
        tokens.learn(nonce, "app.test", "/a", List.of(), List.of(HTML), "<form action=/x><input name=_wpnonce value=x></form>"
                + "<form action=/x2><input name=_wpnonce value=x></form><form action=/y><input name=_wpnonce value=y></form>");
        assertEquals("_wpnonce=x", tokens.apply(nonce, "app.test", new MutableHttpRequest("POST /x HTTP/1.1", List.of(FORM), "_wpnonce=old"),
                NO_RULES, false, true).request().body());
    }

    private static String form(String action, String name, String value) {
        return "<form action='" + action + "'><input name=" + name + " value=" + value + "></form>";
    }

    @Test
    void aFrontControllersActionsKeepTheirTokensHoweverOftenTheyAreSent() {
        page("/index.php?r=mail", form("/index.php?r=mail", "csrf_token", "mail"));
        page("/index.php?r=pw", form("?r=pw", "csrf_token", "pw"));
        for (int i = 0; i < 2; i++) assertEquals("csrf_token=mail", post("/index.php?r=mail", "csrf_token=mail"));
        assertEquals("csrf_token=pw", post("/index.php?r=pw", "csrf_token=old"));
    }

    @Test
    void aTokenThatCameBackAfterAnotherOneIsReusableAndStaysUntilItsOwnPageHasANewOne() {
        for (int i = 0; i < 2; i++) { // two WordPress settings pages post to one script, each with its own nonce
            page("/general", form("/options.php", "csrf_token", "g"));
            page("/reading", form("/options.php", "csrf_token", "r"));
        }
        post("/options.php", "option_page=general&csrf_token=g");
        assertEquals("option_page=general&csrf_token=g", post("/options.php", "option_page=general&csrf_token=g"));
        page("/general", form("/options.php", "csrf_token", "g2"));
        assertEquals("csrf_token=g2", post("/options.php", "csrf_token=g"));

        CsrfTokens.Applied elsewhere = send("POST /pay HTTP/1.1", "csrf_token=captured", FORM);
        assertEquals("csrf_token=captured", elsewhere.request().body(), "a token per action is no guess for another one");
        assertTrue(elsewhere.missing().getFirst().contains("belong to other forms; open the page whose form posts to /pay"), elsewhere.toString());
    }

    @Test
    void aTokenItsPageStillShowsAfterItWasSentIsNotReplacedByAnotherActions() {
        page("/general", form("/options.php", "csrf_token", "g"));
        assertEquals("csrf_token=g", post("/options.php", "csrf_token=g"));
        page("/general", form("/options.php", "csrf_token", "g"));
        page("/reading", form("/options.php", "csrf_token", "r"));
        assertEquals("csrf_token=g", post("/options.php", "csrf_token=g"));
    }

    @Test
    void aWholePageTokenShownAgainStillGivesWayToTheNextOne() {
        for (String[] seen : new String[][]{{"/a", "T1"}, {"/b", "T1"}, {"/c", "T2"}}) {
            page(seen[0], "<meta name=\"csrf-token\" content=\"" + seen[1] + "\">");
            if (seen[1].equals("T1")) send("POST /api HTTP/1.1", "{}", "X-CSRF-Token: T1");
        }
        assertEquals(List.of("X-CSRF-Token: T2"), send("POST /api HTTP/1.1", "{}", "X-CSRF-Token: T1").request().headers());
    }

    @Test
    void theFormOfThisPathWinsOverATokenShownAgainOnAnotherPage() {
        page("/general", form("/general", "csrf_token", "g"));
        post("/general", "csrf_token=g");
        page("/general", form("/general", "csrf_token", "g"));
        page("/reading", form("/reading", "csrf_token", "r"));
        assertEquals("csrf_token=r", post("/reading", "csrf_token=g"), "path edited in Repeater");

        for (String[] seen : new String[][]{{"/home", "T1"}, {"/home", "T1"}, {"/cart", "T2"}}) {
            page(seen[0], "<meta name=\"csrf-token\" content=\"" + seen[1] + "\">");
            if (seen[1].equals("T1")) send("POST /?wc-ajax=add HTTP/1.1", "{}", "X-CSRF-Token: T1");
        }
        assertEquals(List.of("X-CSRF-Token: T2"), send("POST /?wc-ajax=add HTTP/1.1", "{}", "X-CSRF-Token: T1").request().headers());
    }

    @Test
    void theSameValueOnAnotherHostLetsThatHostChooseNothing() {
        for (int i = 0; i < 2; i++) for (String value : List.of("V", "W")) {
            tokens.learn(fields, "evil.test", "/f", List.of("Cookie: csrftoken=evil"), List.of(HTML), form("/f", "csrf_token", value));
            page("/f", form("/f", "csrf_token", value));
        }
        page("/f", form("/f", "csrf_token", "V"));
        post("/f", "csrf_token=V");
        tokens.learn(fields, "evil.test", "/f", List.of("Cookie: csrftoken=evil"), List.of(HTML), form("/f", "csrf_token", "chosen"));
        CsrfTokens.Applied applied = send("POST /f HTTP/1.1", "csrf_token=V", FORM, "Cookie: csrftoken=mine");
        assertEquals("csrf_token=V Cookie: csrftoken=mine", applied.request().body() + " " + applied.request().headers().get(1));
    }

    @Test
    void aLinksOwnTokenStaysInTheBrowserAndAnUnsentOldTokenIsExplained() {
        page("/plugins.php", form("/plugins.php", "csrf_token", "bulk"));
        MutableHttpRequest link = new MutableHttpRequest("GET /plugins.php?action=off&csrf_token=link HTTP/1.1", List.of(), "");
        assertSame(link, tokens.apply(fields, "app.test", link, NO_RULES, true, true).request());
        page("/plugins.php", form("/plugins.php", "csrf_token", "bulk2"));
        assertEquals(List.of("csrf_token kept: not sent yet, but /plugins.php brought a newer one; if this one is refused, send again"),
                send("POST /plugins.php HTTP/1.1", "csrf_token=bulk", FORM).kept());
        assertEquals("csrf_token=bulk2", post("/plugins.php", "csrf_token=bulk"));
    }

    @Test
    void aFieldThereTwiceWithDifferentValuesIsATestAndStays() {
        page("/f", form("/f", "csrf_token", "new"));
        for (String body : List.of("csrf_token=&csrf_token=old", "csrf_token=a&csrf_token=b")) {
            CsrfTokens.Applied applied = send("POST /f HTTP/1.1", body, FORM);
            assertEquals(body, applied.request().body());
            assertEquals(List.of("csrf_token is there 2 times with different values, left as written"), applied.kept());
        }
        String json = "{\"a\":{\"csrf_token\":7},\"b\":{\"csrf_token\":\"old\"}}";
        assertEquals(json, send("POST /f HTTP/1.1", json, "Content-Type: application/json").request().body());
        assertEquals("csrf_token=new&csrf_token=new", post("/f", "csrf_token=old&csrf_token=old"));
        String part = "\r\nContent-Disposition: form-data; name=\"csrf_token\"\r\n\r\n%s\r\n--b";
        assertEquals("--b" + part.formatted("new") + part.formatted("new") + "--",
                send("POST /f HTTP/1.1", "--b" + part.formatted("old") + part.formatted("old") + "--", MULTIPART).request().body());
        String mixed = "--b" + part.formatted("old") + part.formatted("x") + "--";
        assertEquals(mixed, send("POST /f HTTP/1.1", mixed, MULTIPART).request().body());
    }

    @Test
    void theMethodFieldOfAnUploadPicksTheForm() {
        page("/posts/1/edit", "<form action=/posts/1><input name=_method value=patch><input name=authenticity_token value=edit></form>"
                + "<form action=/posts/1><input name=_method value=delete><input name=authenticity_token value=remove></form>");
        String body = "--b\r\nContent-Disposition: form-data; name=\"_method\"\r\n\r\npatch\r\n--b\r\n"
                + "Content-Disposition: form-data; name=\"authenticity_token\"\r\n\r\n%s\r\n--b--\r\n";
        assertEquals(body.formatted("edit"), send("POST /posts/1 HTTP/1.1", body.formatted("old"), MULTIPART).request().body());
    }

    @Test
    void anotherPortIsAnotherAppAndAnEncodedPathIsTheSame() {
        assertEquals("app.test", CsrfTokens.host("app.test", 443));
        tokens.learn(fields, CsrfTokens.host("app.test", 8443), "/f", List.of(), List.of(HTML), form("/f", "_token", "of-8443"));
        assertEquals("_token=mine", post("/f", "_token=mine"));
        page("/f", form("/caf\u00e9", "_token", "encoded") + form("/other", "_token", "other"));
        assertEquals("_token=encoded", post("/caf%C3%A9", "_token=old"));
    }

    @Test
    void anotherHostNeverDecidesWhatThisOneIsSent() {
        page("/pay", form("/pay", "csrfmiddlewaretoken", "good"));
        tokens.learn(fields, "evil.test", "/", List.of("Cookie: csrftoken=evil"), List.of(HTML), form("https://app.test/pay", "csrfmiddlewaretoken", "chosen"));
        CsrfTokens.Applied applied = send("POST /pay HTTP/1.1", "csrfmiddlewaretoken=old", FORM, "Cookie: csrftoken=mine");
        assertEquals("csrfmiddlewaretoken=good Cookie: csrftoken=mine", applied.request().body() + " " + applied.request().headers().get(1));
        page("/", form("https://pay.test/x", "_token", "cross"));
        MutableHttpRequest cross = new MutableHttpRequest("POST /x HTTP/1.1", List.of(FORM), "_token=cross");
        assertSame(cross, tokens.apply(fields, "pay.test", cross, NO_RULES, true, true).request(), "the browser's own is right");
        assertTrue(tokens.apply(fields, "pay.test", new MutableHttpRequest("POST /x HTTP/1.1", List.of(FORM), "_token=old"), NO_RULES, false, true)
                .missing().getFirst().endsWith("(pay.test/x has a form on app.test, but a token is only taken from its own host)"));
    }

    @Test
    void aValueNoServerUsesAsATokenIsNotTaken() {
        for (String value : List.of("'{{credentials.password}}'", "'x&#13;&#10;--b'", "'x&#8364;'", "x".repeat(9_000)))
            page("/f", form("/f", "_token", value));
        assertEquals("_token=old", post("/f", "_token=old"));
        tokens.learn(fields, "app.test", "/", List.of(), List.of(HTML, "Set-Cookie: XSRF-TOKEN={{credentials.password}}"),
                form("/g", "_token", "ok"));
        assertEquals("[X-XSRF-TOKEN: old, Cookie: XSRF-TOKEN=old]", send("POST /g HTTP/1.1", "", "X-XSRF-TOKEN: old", "Cookie: XSRF-TOKEN=old")
                .request().headers().toString());
        assertEquals("Cookie: XSRF-TOKEN=old", send("POST /g HTTP/1.1", "_token=old", FORM, "Cookie: XSRF-TOKEN=old").request().headers().get(1));
    }

    @Test
    void aHeaderThatRepeatsItsCookieNeedsNoTokenAndAnEncodedCookieIsRecognised() {
        CsrfTokens.Applied pair = send("POST /a HTTP/1.1", "", "Cookie: XSRF-TOKEN=v%3D+", "X-XSRF-TOKEN: v=+");
        assertEquals("[] [X-XSRF-TOKEN left as written: it equals the request's own XSRF-TOKEN cookie and no token was seen yet]", pair.missing() + " " + pair.kept());
        for (String value : List.of("v1%3D", "v2%3D")) tokens.learn(fields, "app.test", "/", List.of(), List.of("Set-Cookie: XSRF-TOKEN=" + value), "");
        assertEquals("[Cookie: XSRF-TOKEN=v1%3D, X-XSRF-TOKEN: v1=]", tokens.apply(fields, "app.test", new MutableHttpRequest("POST /x HTTP/1.1",
                List.of("Cookie: XSRF-TOKEN=v1%3D", "X-XSRF-TOKEN: v1="), ""), NO_RULES, true, true).request().headers().toString());
    }

    @Test
    void theNewestPageTokenWinsWhateverItsName() {
        tokens.learn(fields, "app.test", "/api", List.of(), List.of("X-CSRF-Token: first"), "");
        page("/home", "<meta name=csrf-token content=second>");
        assertEquals("second", header(send("POST /api HTTP/1.1", "", "X-CSRF-Token: old"), "X-CSRF-Token"));
    }

    @Test
    void aPageCompressedInAWayCorestraCannotReadIsNamed() {
        tokens.learn(fields, "app.test", "/f", List.of(), List.of(HTML, "Content-Encoding: br"), "\u001b\u0003binary");
        assertTrue(send("POST /f HTTP/1.1", "_token=old", FORM).missing().getFirst().endsWith("(app.test/f was br-compressed and could not be read)"));
        tokens.learn(fields, "app.test", "/f", List.of(), List.of(HTML, "Content-Encoding: br"), form("/f", "_token", "decoded-by-burp"));
        assertEquals("_token=decoded-by-burp", post("/f", "_token=old"));
    }

    @Test
    void editAndDeleteOnOnePathEachGetTheirOwnToken() {
        page("/posts/1/edit", "<form action=/posts/1><input name=authenticity_token value=edit><input name=_method value=patch></form>"
                + "<form action=/posts/1><input name=_method value=delete><input name=authenticity_token value=remove></form>");
        assertEquals("_method=patch&authenticity_token=edit", post("/posts/1", "_method=patch&authenticity_token=old"));
        assertEquals("_method=delete&authenticity_token=remove", post("/posts/1", "_method=delete&authenticity_token=old"));
        assertEquals("authenticity_token=edit", send("PATCH /posts/1 HTTP/1.1", "authenticity_token=old", FORM).request().body());
    }

    @Test
    void theBrowsersOwnTokenIsOnlyReplacedWhenThisSessionNeverReceivedIt() {
        page("/f", "<form action=/f><input name=_token value=tab1></form>");
        post("/f", "_token=tab1");
        page("/f", "<form action=/f><input name=_token value=tab2></form>");
        assertEquals("_token=tab1", browser("/f", "_token=tab1"));
        assertEquals("_token=tab2", browser("/f", "_token=of-another-session"));
        assertEquals("_token=opened-before-corestra", browser("/g", "_token=opened-before-corestra"), "another form's token is a guess");
    }

    private String browser(String path, String body) {
        return tokens.apply(fields, "app.test", new MutableHttpRequest("POST " + path + " HTTP/1.1", List.of(FORM), body), NO_RULES, true, true).request().body();
    }

    @Test
    void aPageTooLargeToReadIsNamedInTheReason() {
        String form = "<form action=/f><input name=_token value=t></form>";
        page("/big", form + " ".repeat(5 * 1024 * 1024));
        assertTrue(send("POST /f HTTP/1.1", "_token=old", FORM).missing().getFirst().endsWith("(app.test/big was too large to read)"));
        page("/ok", form + " ".repeat(4 * 1024 * 1024));
        assertEquals("_token=t", post("/f", "_token=old"));
    }

    @Test
    void anEmptyTokenIsATestAndStays() {
        page("/f", "<form action=/f><input name=_token value=t></form>");
        CsrfTokens.Applied applied = send("POST /f HTTP/1.1", "_token=", FORM);
        assertEquals("_token=", applied.request().body());
        assertEquals(List.of("_token left empty as written"), applied.kept());
    }

    @Test
    void theCookieOfTheTokensPageGoesWithItAndIsNamedButNeverAdded() {
        String form = "<form action=/f><input name=__RequestVerificationToken value=field></form>";
        tokens.learn(fields, "app.test", "/f", List.of("Cookie: sid=1; .AspNetCore.Antiforgery.x=bob"), List.of(HTML), form);
        CsrfTokens.Applied applied = send("POST /f HTTP/1.1", "__RequestVerificationToken=alice", FORM, "Cookie: sid=2; .AspNetCore.Antiforgery.x=alice");
        assertEquals("sid=2; .AspNetCore.Antiforgery.x=bob", header(applied, "Cookie"));
        assertEquals("[__RequestVerificationToken from /f, cookie .AspNetCore.Antiforgery.x from /f, which goes with __RequestVerificationToken]",
                applied.replaced().toString());
        CsrfTokens.Applied without = send("POST /f HTTP/1.1", "__RequestVerificationToken=alice", FORM, "Cookie: sid=2");
        assertEquals("sid=2", header(without, "Cookie"));
        assertTrue(without.kept().toString().contains("no .AspNetCore.Antiforgery.x cookie"), without.toString());
        assertEquals(".AspNetCore.Antiforgery.x=edited", header(send("POST /f HTTP/1.1", "__RequestVerificationToken=field", FORM,
                "Cookie: .AspNetCore.Antiforgery.x=edited"), "Cookie"), "the field was not replaced, so its cookie is the user's");
    }

    @Test
    void anUploadGetsTheCookieOfItsTokenToo() {
        tokens.learn(fields, "app.test", "/f", List.of(), List.of(HTML, "Set-Cookie: csrftoken=new; Path=/"),
                "<form action=/up><input name=csrfmiddlewaretoken value=masked></form>");
        CsrfTokens.Applied applied = send("POST /up HTTP/1.1", upload("x", "old").replace("csrf_token", "csrfmiddlewaretoken"), MULTIPART,
                "Cookie: csrftoken=old");
        assertEquals(upload("x", "masked").replace("csrf_token", "csrfmiddlewaretoken"), applied.request().body());
        assertEquals("csrftoken=new", header(applied, "Cookie"));
    }

    @Test
    void jsonOfAngularSpringAndCamelCaseIsRead() {
        List<String> json = List.of("Content-Type: application/json");
        tokens.learn(fields, "app.test", "/s", List.of(), json, ")]}',\n{\"csrfToken\":\"angular\"}");
        assertEquals("angular", header(send("POST /a HTTP/1.1", "", "X-CSRF-Token: old"), "X-CSRF-Token"));
        tokens.learn(fields, "app.test", "/csrf", List.of(), json, "{\"parameterName\":\"_csrf\",\"headerName\":\"X-CSRF-TOKEN\",\"token\":\"spring\"}");
        assertEquals("spring", header(send("POST /a HTTP/1.1", "", "X-CSRF-TOKEN: old"), "X-CSRF-TOKEN"));
        assertEquals("_csrf=spring", post("/a", "_csrf=old"));
    }

    @Test
    void anActionOfOnlyAQueryOrFragmentIsTheSamePageAndScriptTextIsNoMarkup() {
        page("/dir/save", "<form action='#'><input name=_token value=hash></form>");
        page("/dir/other", "<script>var f = '<form action=\"/dir/save\"><input name=\"_token\" value=\"' + t + '\">';</SCRIPT >"
                + "<form action='?go=1'><input name=_token value=query></form>");
        assertEquals("_token=hash", post("/dir/save", "_token=old"));
        assertEquals("_token=query", post("/dir/other", "_token=old"));
    }

    @Test
    void hostilePagesAreReadInLinearTime() {
        for (String junk : List.of("<input", "<input ", "<input \"", "<input '\"", "<input \">\" ", "<input a=\"", "<input a=\">\"b ",
                "<form action='", "<input a = ", "<!--", "<script>", "<script></", "<form><input name=_token value=x>", "<input name=_token value=&", "<input a" + " ".repeat(5_000))) {
            String page = junk.repeat(2_000_000 / junk.length());
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> page("/f", page), junk);
        }
        String climb = "<form action='" + "a/".repeat(500_000) + "../".repeat(500_000) + "'><input name=_token value=x></form>";
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> page("/f", climb));
        String nested = "{\"a\":".repeat(400_000);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> tokens.learn(fields, "app.test", "/f", List.of(),
                List.of("Content-Type: application/json"), nested));
        String wide = "[" + "{\"_token\":\"x\"},".repeat(120_000) + "1]";
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertEquals(Set.of("_token"), tokens.learn(fields, "app.test", "/f", List.of(),
                List.of("Content-Type: application/json"), wide)));
    }

    @Test
    void aTokenAfterABrokenTagIsStillFound() {
        String form = "<form action=\"/f\"><input name=\"_token\" value=\"%s\"></form><p title=\"a>b\">it's</p>";
        int i = 0;
        for (String broken : List.of("<input value=\"open>", "<input value='open>", "<input value=it's>", "<input \"a>b\" <br>",
                "<input name=\"_token\" value=\"open>")) {
            String token = "t" + i++;
            page("/f", broken + form.formatted(token));
            assertEquals("_token=" + token, post("/f", "_token=old"), broken);
        }
        page("/f", "<input value=\"open><form action=/f><input name=_token value=last></form>");
        assertEquals("_token=last", post("/f", "_token=old"), "the quote is never closed");
        page("/f", "<form data-a='<b>' action=/g><input name=_token data-b=\"x > y\" value=quoted></form>");
        assertEquals("_token=quoted", post("/g", "_token=old"), "> inside quotes does not end a tag");
    }

    @Test
    void sapFetchAnswersAreReadAndTheFetchRequestIsLeftAlone() {
        tokens.learn(fields, "app.test", "/odata", List.of(), List.of("X-CSRF-Token: sap"), "");
        tokens.learn(fields, "app.test", "/odata", List.of(), List.of("x-csrf-token: Required"), "");
        assertEquals("Fetch", header(send("GET /odata HTTP/1.1", "", "X-CSRF-Token: Fetch"), "X-CSRF-Token"));
        assertEquals("sap", header(send("POST /odata HTTP/1.1", "", "X-CSRF-Token: old"), "X-CSRF-Token"));
    }

    @Test
    void doubleSubmitSendsTheCookieThatBelongsToTheToken() {
        tokens.learn(fields, "app.test", "/", List.of(), List.of("Set-Cookie: XSRF-TOKEN=a%3D; Path=/", "Set-Cookie: csrftoken=dj; Path=/", HTML),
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
