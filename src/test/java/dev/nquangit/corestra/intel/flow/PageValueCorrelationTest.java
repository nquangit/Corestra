package dev.nquangit.corestra.intel.flow;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionResult;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.intel.RawHttpMessages;
import dev.nquangit.corestra.intel.SuggestionConfidence;
import org.junit.jupiter.api.Test;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Values found in HTML forms, redirects and URL-encoded cookies. */
class PageValueCorrelationTest {
    private static final String HTML = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n\r\n";

    private final ValueCorrelationService service = new ValueCorrelationService();

    // ------------------------------------------------------------------ forms

    @Test
    void phpLoginTokenBecomesOneRegexRuleThatSurvivesAnotherMarkup() {
        FlowStep page = get("page", "/index.php", HTML + """
                <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width"></head><body>
                <form method="post" action="/login.php">
                  <input type="text" name="username" value="">
                  <input type="password" name="password">
                  <input type="hidden" name="csrf_token" value="9f86d081884c7d659a2feaa0c55ad015">
                  <input type="hidden" name="build" value="20260101x">
                  <button type="submit">Sign in</button>
                </form></body></html>""");
        FlowStep login = post("login", "/login.php", null,
                "username", "alice", "password", "Passw0rd!", "csrf_token", "9f86d081884c7d659a2feaa0c55ad015");

        List<CorrelationSuggestion> suggestions = suggest(login, page, login);

        assertEquals(1, suggestions.size(), "only a value the request sends is proposed: " + suggestions);
        CorrelationSuggestion token = suggestions.getFirst();
        ExtractRule rule = token.newExtractRule();
        assertEquals("Form csrf_token", token.location());
        assertEquals("csrf_token", token.variableName());
        assertEquals(SuggestionConfidence.HIGH, token.confidence());
        assertEquals(ExtractRule.ExtractorType.REGEX, rule.extractorType());
        assertEquals(ExtractRule.RegexSource.BODY, rule.regexSource());
        assertEquals(List.of("htmlDecode"), rule.transformChain());
        assertTrue(token.reason().contains("input 'csrf_token'"), token.reason());
        assertEquals(InjectRule.Target.REQUEST_FORM_FIELD, token.injectRule().target());

        for (String markup : List.of(
                "<input value='n3w+tok&#x3D;' id=x name='csrf_token' type=hidden>",
                "<INPUT class=\"a b\" NAME=csrf_token data-value=\"no\" VALUE=n3w+tok&#61;>",
                "<input\n  name = \"csrf_token\"\n  value = \"n3w&#x2B;tok=\"\n/>",
                "<input name=csrf_token value=n3w+tok=/>")) {
            assertEquals("n3w+tok=", value(rule, HTML + "<input name=other value=no>" + markup), markup);
        }
        assertFalse(extract(rule, HTML + "<input name=csrf_token value=\"\"><input name=x value=y>").isSuccess(),
                "an empty field is a visible failure, never another field's value");
        assertFalse(extract(rule, HTML + "<input name=csrf_token2 value=other>").isSuccess());
    }

    @Test
    void aspNetPostbackCarriesViewStateLargerThanFourThousandCharacters() {
        String state = "/wEPDwUKLTI2" + "aB3+/9xY".repeat(9_000) + "==";
        String validation = "/wEdAAUq" + "Zz8+".repeat(40) + "=";
        FlowStep page = get("page", "/Login.aspx", HTML + aspNet(state, validation));
        FlowStep login = post("login", "/Login.aspx", null, "__EVENTTARGET", "", "__VIEWSTATE", state,
                "__VIEWSTATEGENERATOR", "C2EE9ABB", "__EVENTVALIDATION", validation,
                "ctl00$Main$txtUser", "alice", "ctl00$Main$btnLogin", "Login");

        List<CorrelationSuggestion> suggestions = suggest(login, page, login);

        for (String field : List.of("__VIEWSTATE", "__VIEWSTATEGENERATOR", "__EVENTVALIDATION")) {
            CorrelationSuggestion found = byLocation(suggestions, "Form " + field).orElseThrow(() -> new AssertionError(field));
            assertTrue(found.confidence() != SuggestionConfidence.LOW, field);
        }
        CorrelationSuggestion large = byLocation(suggestions, "Form __VIEWSTATE").orElseThrow();
        assertEquals("fresh", value(large.newExtractRule(), HTML + aspNet("fresh", "x")));
        assertTrue(large.displayLabel().length() < 1_000, "a 72 KB value is shortened in the review list");
        assertTrue(large.displayLabel().contains(state.length() + " chars"));
        assertEquals(SuggestionConfidence.LOW,
                byLocation(suggestions, "Form ctl00$Main$btnLogin").orElseThrow().confidence(), "a word is a constant");
        assertTrue(byLocation(suggestions, "Form ctl00$Main$txtUser").isEmpty());
    }

    @Test
    void everyPostbackOfACapturedChainGetsTheStateOfThePageBeforeIt() {
        FlowStep page = get("p1", "/Login.aspx", HTML + aspNet("/wEPfirst001AAAABBBB", "/wEdfirst001AAAABBBB"));
        FlowStep login = post("p2", "/Login.aspx", HTML + aspNet("/wEPsecond02AAAABBBB", "/wEdsecond02AAAABBBB"),
                "__VIEWSTATE", "/wEPfirst001AAAABBBB", "__EVENTVALIDATION", "/wEdfirst001AAAABBBB");
        FlowStep transfer = post("p3", "/Home.aspx", null,
                "__VIEWSTATE", "/wEPsecond02AAAABBBB", "__EVENTVALIDATION", "/wEdsecond02AAAABBBB");
        FlowDefinition flow = flow(page, login, transfer);
        FlowRuleAutoApplier applier = new FlowRuleAutoApplier();

        FlowRuleAutoApplier.Plan plan = applier.analyze(flow, null);
        FlowRuleAutoApplier.Result result = applier.apply(flow, plan, false);

        assertEquals(List.of(), plan.conflicts());
        assertEquals(4, result.extractRules());
        assertEquals(4, result.injectRules());
        assertEquals(List.of("__VIEWSTATE", "__EVENTVALIDATION"), variables(result.flow().steps().get(0)));
        assertEquals(List.of("__VIEWSTATE2", "__EVENTVALIDATION2"), variables(result.flow().steps().get(1)));
        assertEquals("__VIEWSTATE2", result.flow().steps().get(2).injectRules().getFirst().valueSourceKey());
        assertTrue(applier.analyze(result.flow(), null).isEmpty(), "nothing left to wire the second time");
    }

    @Test
    void keycloakSamlAutoPostFormCarriesAssertionAndRelayState() {
        String assertion = Base64.getEncoder().encodeToString(("<samlp:Response ID=\"_a1\">" + "assertion42 ".repeat(900))
                .getBytes(StandardCharsets.UTF_8));
        String relay = "https://sp.test/app?id=42&view=a";
        String page = """
                <HTML><HEAD><TITLE>Authentication Redirect</TITLE></HEAD><BODY Onload="document.forms[0].submit()">
                <FORM METHOD="POST" ACTION="https://sp.test/saml/acs"><INPUT TYPE="HIDDEN" NAME="SAMLResponse" VALUE="%s"/>\
                <INPUT TYPE="HIDDEN" NAME="RelayState" VALUE="%s"/><NOSCRIPT><INPUT TYPE="SUBMIT" VALUE="CONTINUE"/></NOSCRIPT>\
                </FORM></BODY></HTML>""";
        FlowStep idp = post("idp", "/realms/demo/login", HTML + page.formatted(assertion, relay.replace("&", "&amp;")),
                "username", "alice");
        FlowStep acs = post("acs", "/saml/acs", null, "SAMLResponse", assertion, "RelayState", relay);

        List<CorrelationSuggestion> suggestions = suggest(acs, idp, acs);

        assertEquals(List.of("Form SAMLResponse", "Form RelayState"),
                suggestions.stream().map(CorrelationSuggestion::location).toList());
        String next = HTML + page.formatted("bmV3", "/a?b=1&amp;c=2");
        assertEquals("bmV3", value(suggestions.get(0).newExtractRule(), next));
        assertEquals("/a?b=1&c=2", value(suggestions.get(1).newExtractRule(), next));
    }

    @Test
    void keycloakLoginPageCarriesTheParametersOfItsFormAction() {
        String page = """
                <a href="/realms/demo/login-actions/reset-credentials?client_id=webapp&amp;tab_id=%3$s">Forgot?</a>
                <form id="kc-form-login" onsubmit="login.disabled = true; return true;" action="https://kc.test/realms/\
                demo/login-actions/authenticate?session_code=%1$s&amp;execution=%2$s&amp;client_id=webapp&amp;tab_id=%3$s" method="post">
                <input id="username" name="username" value="" type="text" autofocus />
                <input type="hidden" id="id-hidden-input" name="credentialId" /></form>""";
        String execution = "2c5f8c3e-6f0a-4d6b-9f57-0c9a3e1b7d42";
        FlowStep start = get("start", "/realms/demo/protocol/openid-connect/auth?client_id=webapp&response_type=code",
                HTML + page.formatted("Qm9_x-7TzR4kLw", execution, "hOiQbYxkNwE"));
        FlowStep login = post("login", "/realms/demo/login-actions/authenticate?session_code=Qm9_x-7TzR4kLw&execution="
                + execution + "&client_id=webapp&tab_id=hOiQbYxkNwE", null, "username", "alice", "credentialId", "");
        FlowRuleAutoApplier applier = new FlowRuleAutoApplier();
        FlowDefinition flow = flow(start, login);

        FlowRuleAutoApplier.Plan plan = applier.analyze(flow, null);
        FlowStep applied = applier.apply(flow, plan, false).flow().steps().getFirst();

        assertEquals(java.util.Set.of("session_code", "execution", "tab_id"), java.util.Set.copyOf(variables(applied)),
                "a random tab_id without a digit is no constant; client_id is");
        assertTrue(plan.items().getFirst().suggestion().reason().contains("form action parameter"));
        String next = HTML + page.formatted("fr3sh%2Bcode", "e-2", "tab2");
        for (ExtractRule rule : applied.extractRules()) {
            String expected = java.util.Map.of("session_code", "fr3sh+code", "execution", "e-2", "tab_id", "tab2")
                    .get(rule.targetVariableName());
            assertEquals(expected, value(rule, next));
            assertEquals("v1", value(rule, HTML + "<form method=post action='/x?a=1&" + rule.targetVariableName()
                    + "=v1#top' id=f>"));
            assertFalse(extract(rule, HTML + "<form action='/x?" + rule.targetVariableName() + "=ab&#x3D;c'>").isSuccess(),
                    "an entity inside the value fails visibly instead of cutting the value");
            assertFalse(extract(rule, HTML + "<form action='/x?my" + rule.targetVariableName() + "=no'>").isSuccess());
        }
    }

    @Test
    void sameActionParameterInTwoFormsIsReadFromItsOwnForm() {
        String page = "<form id=a action='/register?code=%s'></form><form id=b action='/login?code=%s'></form>";
        FlowStep first = get("page", "/", HTML + page.formatted("registerCode01", "loginCode0002"));
        FlowStep login = post("login", "/login?code=loginCode0002", null, "username", "alice");

        ExtractRule rule = suggest(login, first, login).getFirst().newExtractRule();

        assertEquals("new", value(rule, HTML + page.formatted("other", "new")));
        assertFalse(extract(rule, HTML + "<form id=a action='/register?code=wrong'>").isSuccess());
    }

    @Test
    void secondFormWithTheSameFieldNameIsAnchoredToItsForm() {
        String page = """
                <form action="/search" id="search"><input name="__RequestVerificationToken" type="hidden" value="%s"></form>
                <form action="/Account/Login?ReturnUrl=%%2F%s" id="login">
                  <input name="Email"><input name="__RequestVerificationToken" type="hidden" value="%s" />
                </form>""";
        FlowStep first = get("page", "/", HTML + page.formatted("CfDJ8searchToken001", "a", "CfDJ8loginToken0002"));
        FlowStep login = post("login", "/Account/Login", null, "__RequestVerificationToken", "CfDJ8loginToken0002");

        ExtractRule rule = suggest(login, first, login).getFirst().newExtractRule();

        assertEquals("fresh-login", value(rule, HTML + page.formatted("fresh-search", "other", "fresh-login")));
        assertFalse(extract(rule, HTML + "<form action='/Account/Login'><input name=Email></form>"
                + "<form action='/x'><input name='__RequestVerificationToken' value='wrong'></form>").isSuccess(),
                "the rule never leaves its form");
    }

    @Test
    void firstOfTwoFormsWithTheSameFieldNameIsAnchoredToo() {
        String page = "<form action=/login id=l><input name=tok value='%s'></form>"
                + "<form action=/search id=s><input name=tok value='%s'></form>";
        FlowStep login = post("login", "/login", null, "tok", "loginToken0001");

        for (String other : List.of("searchToken002", "")) {
            ExtractRule rule = suggest(login, get("page", "/", HTML + page.formatted("loginToken0001", other)), login)
                    .getFirst().newExtractRule();
            assertEquals("fresh", value(rule, HTML + "<form action=/search><input name=tok value=no></form>"
                    + "<form action=/login><input name=tok value=fresh></form>"));
            assertFalse(extract(rule, HTML + page.formatted("", "wrong")).isSuccess());
            assertFalse(extract(rule, HTML + "<form action=/search><input name=tok value=wrong></form>").isSuccess());
        }
    }

    @Test
    void theSameFieldReadInOneFormAndThenAmongSeveralIsNotAConflict() {
        FlowStep first = get("p1", "/a", HTML + "<form action=/a><input name=tok value=firstTok0001></form>");
        FlowStep second = post("p2", "/a", HTML + "<form action=/out><input name=tok value=logoutTok003></form>"
                + "<form action=/b><input name=tok value=secondTok002></form>", "tok", "firstTok0001");
        FlowStep third = post("p3", "/b", null, "tok", "secondTok002");

        FlowRuleAutoApplier.Plan plan = new FlowRuleAutoApplier().analyze(flow(first, second, third), null);

        assertEquals(List.of(), plan.conflicts());
        assertEquals(List.of("tok", "tok2"),
                plan.items().stream().map(item -> item.suggestion().variableName()).toList());
    }

    @Test
    void quotesInsideScriptsDoNotHideTheFormsAfterThem() {
        FlowStep page = get("page", "/", HTML + "<script>var h = '<input type=text value=' + v; if (a <b) go();</script>"
                + "<form action=/a><input name=tok value=t0kenValue123></form>");
        FlowStep send = post("send", "/a", null, "tok", "t0kenValue123");

        assertEquals(1, suggest(send, page, send).size());
    }

    @Test
    void sameActionFallsBackToTheFormIdAndUnanchorableDuplicatesAreNotProposed() {
        String byId = "<form action=/go id=a><input name=tok value=firstToken01></form>"
                + "<form action=/go id=b><input name=tok value=secondToken2></form>";
        FlowStep send = post("send", "/go", null, "tok", "secondToken2");

        ExtractRule rule = suggest(send, get("page", "/", HTML + byId), send).getFirst().newExtractRule();
        assertTrue(rule.sourceSelector().contains("\\sid"), rule.sourceSelector());

        String same = "<form action=/go><input name=tok value=firstToken01><input name=tok value=secondToken2></form>";
        assertTrue(suggest(send, get("page", "/", HTML + same), send).isEmpty());
    }

    @Test
    void anActionSharedByAnotherFormWithTheFieldIsNoAnchorForTheFirstFormEither() {
        String fields = "<form action=/settings%s><input name=csrf value=%s></form>";
        String page = fields.formatted(" id=profile name=p", "profileTok001") + fields.formatted(" id=password name=p", "passwordTok02");
        String swapped = fields.formatted(" id=password name=p", "PASSWORD") + fields.formatted(" id=profile name=p", "PROFILE");
        for (String captured : List.of("profileTok001", "passwordTok02")) {
            FlowStep send = post("send", "/settings", null, "csrf", captured);
            ExtractRule rule = suggest(send, get("page", "/", HTML + page), send).getFirst().newExtractRule();
            boolean profile = captured.startsWith("profile");

            assertEquals(profile ? "PROFILE" : "PASSWORD", value(rule, HTML + swapped));
            assertFalse(extract(rule, HTML + fields.formatted(profile ? " id=password" : " id=profile", "wrong")).isSuccess(),
                    "without its form: no match, never the other form's value");
        }
        FlowStep send = post("send", "/settings", null, "csrf", "profileTok001");
        String sameId = fields.formatted(" id=f", "profileTok001") + fields.formatted(" id=F", "passwordTok02");
        assertEquals(List.of(), suggest(send, get("page", "/", HTML + sameId), send), "nothing tells the forms apart");

        String links = "<form id=a action='/go?code=%s'></form><form id=b action='/go?code=%s'></form>";
        FlowStep go = get("go", "/go?code=firstCode001", null);
        ExtractRule parameter = suggest(go, get("page", "/", HTML + links.formatted("firstCode001", "secondCode02")), go)
                .getFirst().newExtractRule();
        assertFalse(extract(parameter, HTML + "<form id=b action='/go?code=wrong'>").isSuccess());
    }

    @Test
    void formsThatShareAnActionAndTheValueStillAnchorAgainstADifferentForm() {
        String page = "<form action=/row><input name=tok value=rowToken0001></form>".repeat(2)
                + "<form action=/logout><input name=tok value=logoutTok002></form>";
        FlowStep send = post("send", "/row", null, "tok", "rowToken0001");

        ExtractRule rule = suggest(send, get("page", "/", HTML + page), send).getFirst().newExtractRule();

        assertFalse(extract(rule, HTML + "<form action=/logout><input name=tok value=wrong></form>").isSuccess());
    }

    @Test
    void aNumberFromAPageIsListedButNeverAppliedByItself() {
        String row = "<form method=post action=/item/delete><input type=hidden name=id value=%s></form>";
        FlowStep send = post("delete", "/item/delete", null, "id", "100236");
        FlowStep rows = get("list", "/items", HTML + row.formatted("100236") + row.formatted("100235"));
        assertEquals(List.of(), suggest(send, rows, send), "nothing tells the rows apart");
        for (String page : List.of(row.formatted("100236"), "<form action='/item/delete?id=100236'></form>")) {
            FlowStep list = get("list", "/items", HTML + page);

            assertEquals(SuggestionConfidence.LOW, suggest(send, list, send).getFirst().confidence(), page);
            assertTrue(new FlowRuleAutoApplier().analyze(flow(list, send), null).isEmpty(), page);
        }
        FlowStep create = get("create", "/new", redirect("/item?id=100236"));
        FlowStep view = get("view", "/item?id=100236", null);
        assertEquals(SuggestionConfidence.MEDIUM, suggest(view, create, view).getFirst().confidence(),
                "a redirect names the one object it leads to");
    }

    @Test
    void underAnotherNameAPageValueMustLookLikeAToken() {
        FlowStep page = get("page", "/", HTML + "<meta name=build content=20261225><meta name=generator content=wp6.4.2>"
                + "<input name=tier value=basic01><input name=tok value=kJ8sLq0ZxTn4vWb2>");
        FlowStep send = post("send", "/a", null, "date", "20261225", "engine", "wp6.4.2", "plan", "basic01",
                "tier", "basic01", "csrf", "kJ8sLq0ZxTn4vWb2");

        List<CorrelationSuggestion> found = suggest(send, page, send);

        for (String field : List.of("date", "engine", "plan")) {
            assertEquals(SuggestionConfidence.LOW, byLocation(found, "Form " + field).orElseThrow().confidence(), field);
        }
        assertEquals(SuggestionConfidence.MEDIUM, byLocation(found, "Form tier").orElseThrow().confidence());
        assertEquals(SuggestionConfidence.HIGH, byLocation(found, "Form csrf").orElseThrow().confidence());
    }

    @Test
    void anUntrustedPageValueDoesNotHideTheRequestThatSentIt() {
        FlowStep list = get("list", "/items", HTML + "<input type=hidden name=id value=100236>");
        FlowStep view = get("view", "/item?id=100236", HTML + "ok");
        FlowStep delete = post("delete", "/item/delete", null, "id", "100236");

        CorrelationSuggestion found = service.suggest(flow(list, view, delete), delete).getFirst();

        assertEquals("view", found.producerStepId(), "editing the id in 'view' still reaches 'delete'");
        assertEquals(SuggestionConfidence.MEDIUM, found.confidence());
        CorrelationSuggestion low = service.suggest(flow(list, view, delete), view).getFirst();
        assertTrue(low.reason().contains("another row"), low.reason());
    }

    @Test
    void anExtractedPageValueIsNotReusedUnderAnotherNameByItself() {
        FlowStep first = get("first", "/", redirect("/list?page=100"));
        FlowStep second = get("second", "/list?page=100", HTML + "ok");
        FlowStep third = get("third", "/buy?price=100", null);
        FlowRuleAutoApplier applier = new FlowRuleAutoApplier();
        FlowDefinition flow = flow(first, second, third);

        FlowDefinition applied = applier.apply(flow, applier.analyze(flow, null), false).flow();

        assertEquals(1, applied.steps().get(1).injectRules().size());
        assertEquals(List.of(), applied.steps().get(2).injectRules());
    }

    @Test
    void aFormNameThatContinuesAfterASpaceIsAnotherForm() {
        String form = "<form name='%s'><input name=tok value=%s></form>";
        FlowStep send = post("send", "/", null, "tok", "loginTok0001");
        ExtractRule rule = suggest(send, get("page", "/", HTML + form.formatted("login", "loginTok0001")
                + form.formatted("login help", "helpTok00002")), send).getFirst().newExtractRule();

        assertEquals("new", value(rule, HTML + "<form name=login><input name=tok value=new></form>"));
        assertFalse(extract(rule, HTML + form.formatted("login help", "wrong")).isSuccess());
    }

    @Test
    void metaCsrfTokenFeedsAHeader() {
        FlowStep page = get("page", "/home", HTML
                + "<head><meta charset=utf-8><meta name=\"csrf-token\" content=\"kJ8sLq0ZxTn4vWb2\" /></head>");
        FlowStep api = step("api", "POST", "/api/save", List.of("X-CSRF-TOKEN: kJ8sLq0ZxTn4vWb2",
                "Content-Type: application/json"), "{}", null);

        CorrelationSuggestion token = suggest(api, page, api).getFirst();

        assertEquals("Header X-CSRF-TOKEN", token.location());
        assertEquals("csrf-token", token.variableName());
        assertEquals("next", value(token.newExtractRule(), HTML + "<meta content='next' name='csrf-token'>"));
    }

    @Test
    void aPageOrRedirectThatOnlyEchoesASentValueKeepsTheRequestAsItsSource() {
        FlowStep login = post("login", "/login", HTML + "<input name=email value='alice42@app.test'>",
                "email", "alice42@app.test");
        FlowStep otp = post("otp", "/otp", null, "email", "alice42@app.test");
        FlowStep search = get("search", "/search?order=ORD10023", redirect("/view?order=ORD10023"));
        FlowStep view = get("view", "/view?order=ORD10023", null);

        for (CorrelationSuggestion found : List.of(byLocation(suggest(otp, login, otp), "Form email").orElseThrow(),
                byLocation(suggest(view, search, view), "Query order").orElseThrow())) {
            assertEquals(ExtractRule.SourceSide.REQUEST, found.newExtractRule().sourceSide());
            assertTrue(found.confidence() != SuggestionConfidence.LOW, found::toString);
        }
    }

    @Test
    void equalValuesKeepTheirOwnField() {
        FlowStep page = get("page", "/items", HTML + "<meta name=theme content=2024><form action=/buy>"
                + "<input name=per_page value=100><input name=from value=1001><input name=to value=1001></form>");
        FlowStep buy = post("buy", "/v1/2024/buy", null, "price", "100", "from", "1001", "to", "1001");

        List<CorrelationSuggestion> suggestions = suggest(buy, page, buy);

        assertEquals(SuggestionConfidence.LOW, byLocation(suggestions, "Form price").orElseThrow().confidence());
        assertEquals(SuggestionConfidence.LOW, byLocation(suggestions, "Path segment 2").orElseThrow().confidence());
        for (String field : List.of("from", "to")) {
            CorrelationSuggestion found = byLocation(suggestions, "Form " + field).orElseThrow();
            assertEquals(SuggestionConfidence.LOW, found.confidence());
            assertEquals(field, found.variableName());
            assertEquals("7" + field, value(found.newExtractRule(),
                    HTML + "<input name=from value=7from><input name=to value=7to>"));
        }
    }

    // ------------------------------------------------------------------ redirects

    @Test
    void oauthRedirectChainCarriesStateAndCode() {
        String authorize = "/authorize?client_id=webapp&redirect_uri=https%3A%2F%2Fapp.test%2Fcb&response_type=code"
                + "&state=xY7kPq%2B2Lm9wRt4%3D&nonce=n0nce5566778899";
        FlowStep start = get("start", "/oauth/login", redirect("https://idp.test" + authorize));
        FlowStep consent = get("consent", authorize,
                redirect("https://app.test/cb?code=SplxlOBeZQQYbYS6WxSbIA&state=xY7kPq%2B2Lm9wRt4%3D"));
        FlowStep callback = get("callback", "/cb?code=SplxlOBeZQQYbYS6WxSbIA&state=xY7kPq%2B2Lm9wRt4%3D", null);
        FlowDefinition flow = flow(start, consent, callback);

        CorrelationSuggestion state = byLocation(service.suggest(flow, callback), "Query state").orElseThrow();
        assertEquals("start", state.producerStepId(), "the step that created the value, not the one that passed it on");
        assertEquals(SuggestionConfidence.HIGH, state.confidence());
        assertEquals(ExtractRule.RegexSource.HEADERS, state.newExtractRule().regexSource());
        assertTrue(state.reason().contains("Location"), state.reason());

        FlowRuleAutoApplier applier = new FlowRuleAutoApplier();
        FlowRuleAutoApplier.Plan plan = applier.analyze(flow, null);
        FlowDefinition applied = applier.apply(flow, plan, false).flow();
        assertEquals(List.of(), plan.conflicts());
        assertEquals(List.of("state", "nonce"), variables(applied.steps().get(0)), "constants stay literal");
        assertEquals(List.of("code"), variables(applied.steps().get(1)));
        assertEquals("a+b=", value(applied.steps().getFirst().extractRules().getFirst(),
                redirect("/authorize?x_state=no&state=a%2Bb%3D")));
    }

    @Test
    void samlRedirectAndFragmentParametersAreRead() {
        String request = "fZJNT8MwDIb/" + "Sy95+".repeat(200) + "=";
        FlowStep sp = get("sp", "/app", redirect("https://idp.test/sso?SAMLRequest="
                + URLEncoder.encode(request, StandardCharsets.UTF_8) + "&RelayState=ss%3Amem%3A7f1a9b"
                + "#access_token=frag1234567890abcd&token_type=bearer"));
        FlowStep idp = step("idp", "GET", "/sso?SAMLRequest=" + URLEncoder.encode(request, StandardCharsets.UTF_8)
                + "&RelayState=ss%3Amem%3A7f1a9b", List.of("Authorization: Bearer frag1234567890abcd"), "", null);

        List<CorrelationSuggestion> suggestions = suggest(idp, sp, idp);

        assertTrue(byLocation(suggestions, "Query SAMLRequest").isPresent(), suggestions::toString);
        assertTrue(byLocation(suggestions, "Query RelayState").isPresent(), suggestions::toString);
        assertEquals("Bearer {{access_token}}",
                byLocation(suggestions, "Header Authorization").orElseThrow().injectRule().staticValue());
    }

    // ------------------------------------------------------------------ cookies

    @Test
    void laravelEncodedCookieFeedsTheDecodedHeaderAndTheRawCookie() {
        FlowStep page = get("page", "/sanctum/csrf-cookie", "HTTP/1.1 204 No Content\r\n"
                + "Set-Cookie: XSRF-TOKEN=eyJpdiI6IkFiQzEyMyJ9abc%3D; path=/; samesite=lax\r\n\r\n");
        FlowStep login = step("login", "POST", "/login", List.of("Cookie: XSRF-TOKEN=eyJpdiI6IkFiQzEyMyJ9abc%3D",
                "X-XSRF-TOKEN: eyJpdiI6IkFiQzEyMyJ9abc=", "Content-Type: application/json"), "{}", null);
        FlowDefinition flow = flow(page, login);

        FlowRuleAutoApplier applier = new FlowRuleAutoApplier();
        FlowRuleAutoApplier.Plan plan = applier.analyze(flow, null);
        FlowStep applied = applier.apply(flow, plan, false).flow().steps().getFirst();

        assertEquals(List.of(), plan.conflicts());
        assertEquals(List.of("XSRF-TOKEN", "XSRF-TOKEN_decoded"), variables(applied));
        ExtractRule decoded = applied.extractRules().get(1);
        assertEquals(ExtractRule.ExtractorType.COOKIE, decoded.extractorType());
        assertEquals(List.of("urldecode"), decoded.transformChain());
    }

    @Test
    void decodedCookieIsAddedCleanlyWhenTheRawOneIsAlreadyExtracted() {
        ExtractRule raw = new ExtractRule("raw", "Cookie", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.COOKIE, "XSRF-TOKEN", "xsrf", List.of());
        FlowStep page = get("page", "/", "HTTP/1.1 200 OK\r\nSet-Cookie: XSRF-TOKEN=abc123%3D\r\n\r\n")
                .withExtractRules(List.of(raw));
        FlowStep login = step("login", "POST", "/login", List.of("X-XSRF-TOKEN: abc123="), "", null);

        FlowRuleAutoApplier.Plan plan = new FlowRuleAutoApplier().analyze(flow(page, login), null);

        assertEquals(1, plan.items().size());
        assertNull(plan.items().getFirst().conflict());
    }

    @Test
    void rawCookieIsAddedCleanlyWhenOnlyTheDecodedOneIsExtracted() {
        FlowStep page = get("page", "/", "HTTP/1.1 200 OK\r\nSet-Cookie: XSRF-TOKEN=abc123%3D\r\n\r\n");
        FlowStep header = step("header", "POST", "/a", List.of("X-XSRF-TOKEN: abc123="), "", null);
        FlowStep cookie = step("cookie", "GET", "/b", List.of("Cookie: XSRF-TOKEN=abc123%3D"), "", null);

        FlowRuleAutoApplier.Plan plan = new FlowRuleAutoApplier().analyze(flow(page, header, cookie), null);

        assertEquals(List.of(), plan.conflicts());
        assertEquals(2, plan.items().size());
    }

    @Test
    void aCookieIssuedAgainByALaterResponseFollowsItLikeThePageToken() {
        String cookie = "laravel_session=enc.oldsid.iv90000";
        String page = "Content-Type: text/html\r\n\r\n<form><input type=hidden name=_token value=TokenOldOldOldOld00001></form>";
        FlowStep form = get("form", "/login", "HTTP/1.1 200 OK\r\nSet-Cookie: " + cookie + "1; path=/\r\n" + page);
        FlowStep script = step("script", "GET", "/lang.js", List.of("Cookie: " + cookie + "1"), "",
                "HTTP/1.1 200 OK\r\nSet-Cookie: " + cookie + "2; path=/\r\n\r\nok");
        FlowStep login = step("login", "POST", "/login", List.of("Cookie: " + cookie + "2",
                "Content-Type: application/x-www-form-urlencoded"), "_token=TokenOldOldOldOld00001&email=a", null);
        FlowRuleAutoApplier applier = new FlowRuleAutoApplier();
        FlowDefinition flow = flow(form, script, login);

        FlowRuleAutoApplier.Plan plan = applier.analyze(flow, null);
        FlowDefinition applied = applier.apply(flow, plan, false).flow();

        assertEquals(List.of(), plan.conflicts());
        assertEquals(List.of("laravel_session2"), variables(applied.steps().get(1)));
        assertEquals(java.util.Set.of("laravel_session2", "_token"), applied.steps().get(2).injectRules().stream()
                .map(InjectRule::valueSourceKey).collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void aSessionIdRegeneratedAtLoginFollowsTheLoginResponse() {
        String cookie = "Cookie: PHPSESSID=";
        FlowStep form = step("form", "GET", "/login", List.of(cookie + "aaaa1111bbbb2222"), "", HTML + "login");
        FlowStep login = step("login", "POST", "/login", List.of(cookie + "aaaa1111bbbb2222"), "",
                "HTTP/1.1 200 OK\r\nSet-Cookie: PHPSESSID=cccc3333dddd4444; path=/\r\n\r\nok");
        FlowStep save = step("save", "POST", "/save", List.of(cookie + "cccc3333dddd4444"), "", null);

        FlowRuleAutoApplier.Plan plan = new FlowRuleAutoApplier().analyze(flow(form, login, save), null);

        assertEquals(List.of(), plan.conflicts());
        assertEquals(List.of("PHPSESSID", "PHPSESSID2"),
                plan.items().stream().map(item -> item.suggestion().variableName()).toList());
    }

    // ------------------------------------------------------------------ priority and cost

    @Test
    void jsonHeaderAndCookieSourcesStillWinOverAPageHoldingTheSameValue() {
        FlowStep api = get("api", "/session", "HTTP/1.1 200 OK\r\nX-Csrf: tok3nValue99\r\n\r\n");
        FlowStep page = get("page", "/home", HTML + "<input name=csrf value=tok3nValue99>");
        FlowStep send = post("send", "/save", null, "csrf", "tok3nValue99");

        CorrelationSuggestion found = suggest(send, api, page, send).getFirst();

        assertEquals("api", found.producerStepId());
        assertEquals(ExtractRule.ExtractorType.HEADER, found.newExtractRule().extractorType());
    }

    @Test
    void twoMegabytePagesStayFast() {
        String token = "<form action=/last><input type=hidden name=tok value=t0kenValue123456></form>";
        FlowStep send = post("send", "/save", null, "tok", "t0kenValue123456");
        List<String> fillers = new ArrayList<>(List.of(
                "<tr><td class=\"cell\">row value</td><td><a href='/item?id=1'>open</a></td></tr>\n",
                "<input type=\"checkbox\" name=\"row\" value=\"r0wValue99\">",
                "<form action=/last><input name=tok value=another00000001>",
                "<input name=tok value=\"\">",
                "<form action=/last ",
                "<form action='/last?a=1&amp;tok=t0kenValue999999&amp;b=2'>",
                "<form action='/last?tok=x&#",
                "&tok=x",
                "<input name=tok value=x' ",
                "<input name=tok ",
                "<meta name=",
                "<",
                " ",
                "aaaaaaaaaaaaaaaa"));
        for (String filler : fillers) {
            String large = HTML + filler.repeat(2_000_000 / filler.length()) + token;
            FlowStep page = get("page", "/big", large);
            assertTimeout(Duration.ofSeconds(4), () -> suggest(send, page, send), "filler: " + filler);
        }
        FlowStep table = get("page", "/big", HTML + fillers.getFirst().repeat(2_000_000 / fillers.getFirst().length()) + token);
        assertEquals(1, suggest(send, table, send).size(), "the token at the end of a 2 MB page is found");
        FlowStep action = get("page", "/big", HTML + "<form action='/a?" + "a=1&amp;".repeat(250_000) + "'>" + token);
        assertTimeout(Duration.ofSeconds(4), () -> suggest(send, action, send));
        String forms = "<form action=/last%s><input name=tok value=another0000%05d>";
        StringBuilder many = new StringBuilder(HTML).append("<form action=/").append("x".repeat(500_000)).append('>');
        for (int index = 0; index < 20_000; index++) {
            many.append(forms.formatted(index % 3, index));
        }
        FlowStep manyForms = get("page", "/big", many + token);
        assertTimeout(Duration.ofSeconds(4), () -> suggest(send, manyForms, send));
        FlowStep beyond = get("page", "/big", HTML + " ".repeat(HtmlFields.MAX_CHARS) + token);
        assertEquals(List.of(), suggest(send, beyond, send), "only the first 2 MB are read");
    }

    // ------------------------------------------------------------------ helpers

    private static String aspNet(String state, String validation) {
        return """
                <form method="post" action="./Login.aspx?ReturnUrl=%%2f" id="aspnetForm">
                <input type="hidden" name="__EVENTTARGET" id="__EVENTTARGET" value="" />
                <input type="hidden" name="__VIEWSTATE" id="__VIEWSTATE" value="%s" />
                <input type="hidden" name="__VIEWSTATEGENERATOR" id="__VIEWSTATEGENERATOR" value="C2EE9ABB" />
                <input type="hidden" name="__EVENTVALIDATION" id="__EVENTVALIDATION" value="%s" />
                <input name="ctl00$Main$txtUser" type="text" id="txtUser" />
                <input type="submit" name="ctl00$Main$btnLogin" value="Login" /></form>""".formatted(state, validation);
    }

    private List<CorrelationSuggestion> suggest(FlowStep target, FlowStep... steps) {
        return service.suggest(flow(steps), target);
    }

    private static Optional<CorrelationSuggestion> byLocation(List<CorrelationSuggestion> suggestions, String location) {
        return suggestions.stream().filter(suggestion -> suggestion.location().equals(location)).findFirst();
    }

    private static List<String> variables(FlowStep step) {
        return step.extractRules().stream().map(ExtractRule::targetVariableName).toList();
    }

    private static ExtractionResult extract(ExtractRule rule, String response) {
        return new ExtractionService().extract(rule, null,
                RawHttpMessages.parse(response.getBytes(StandardCharsets.UTF_8)).orElseThrow());
    }

    private static String value(ExtractRule rule, String response) {
        ExtractionResult result = extract(rule, response);
        assertTrue(result.isSuccess(), result::toString);
        return result.value();
    }

    private static String redirect(String location) {
        return "HTTP/1.1 302 Found\r\nLocation: " + location + "\r\nContent-Length: 0\r\n\r\n";
    }

    private static FlowStep get(String id, String path, String response) {
        return step(id, "GET", path, List.of(), "", response);
    }

    private static FlowStep post(String id, String path, String response, String... fields) {
        StringBuilder body = new StringBuilder();
        for (int index = 0; index < fields.length; index += 2) {
            body.append(index == 0 ? "" : "&").append(URLEncoder.encode(fields[index], StandardCharsets.UTF_8))
                    .append('=').append(URLEncoder.encode(fields[index + 1], StandardCharsets.UTF_8));
        }
        return step(id, "POST", path, List.of("Content-Type: application/x-www-form-urlencoded"), body.toString(), response);
    }

    private static FlowStep step(String id, String method, String path, List<String> headers, String body, String response) {
        return new FlowStep(id, id, true, "", new StoredRequestTemplate(method, "https", "app.test", 443, path, headers, body),
                List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW,
                response == null ? null : Base64.getEncoder().encodeToString(response.getBytes(StandardCharsets.UTF_8)));
    }

    private static FlowDefinition flow(FlowStep... steps) {
        return new FlowDefinition("flow-1", "Flow", "", true, List.of(steps), null, null, null);
    }
}
