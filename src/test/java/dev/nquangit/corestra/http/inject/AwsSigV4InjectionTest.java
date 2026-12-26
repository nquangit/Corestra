package dev.nquangit.corestra.http.inject;

import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.InjectRule.Target;
import dev.nquangit.corestra.flow.rule.InjectRule.ValueSourceType;
import dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy;
import dev.nquangit.corestra.interaction.InteractionAbortedException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** AWS SigV4 as an inject rule: ordering, templated credentials and secret-free diagnostics. */
class AwsSigV4InjectionTest {
    private static final String SECRET = AwsSigV4SignerTest.SECRET;
    private static final String TOKEN = "TOKEN-SECRET-777";
    private static final String CONFIG = "accessKey={{credentials.ak}}\nsecretKey={{credentials.sk}}\n"
            + "sessionToken={{credentials.token}}\nregion=us-east-1\nservice=service";
    private static final Map<String, String> CREDENTIALS = Map.of(
            "credentials.ak", "AKIDEXAMPLE", "credentials.sk", SECRET, "credentials.token", TOKEN);

    private final InjectionService service = new InjectionService(
            (name, config) -> { throw new InteractionAbortedException("no prompt"); }, AwsSigV4SignerTest.SUITE_CLOCK);

    @Test
    void signsAfterEveryOtherRuleEvenWhenListedFirst() {
        InjectRule header = new InjectRule("h", "Api key", true, Target.REQUEST_HEADER, "X-Api-Key",
                ValueSourceType.STATIC, "", "k-1", WriteStrategy.OVERWRITE);
        InjectRule query = new InjectRule("q", "Page", true, Target.REQUEST_QUERY_PARAMETER, "page",
                ValueSourceType.STATIC, "", "2", WriteStrategy.OVERWRITE);
        RequestMutationResult result = service.apply(List.of(sigV4(CONFIG), header, query), CREDENTIALS,
                new InjectionService.MutableHttpRequest("GET /items HTTP/1.1", List.of("Host: example.amazonaws.com"), ""));

        String authorization = header(result.headers(), "Authorization");
        assertTrue(authorization.contains("SignedHeaders=host;x-amz-date;x-amz-security-token;x-api-key,"), authorization);
        AwsSigV4Signer.Result direct = new AwsSigV4Signer(AwsSigV4SignerTest.SUITE_CLOCK).sign(result.requestLine(),
                List.of("Host: example.amazonaws.com", "X-Api-Key: k-1"), "", "",
                AwsSigV4Config.parse(CONFIG.replace("{{credentials.ak}}", "AKIDEXAMPLE")
                        .replace("{{credentials.sk}}", SECRET).replace("{{credentials.token}}", TOKEN)));
        assertEquals(direct.authorization(), authorization, "the signature covers the final query and header");
        assertTrue(result.requestLine().contains("page=2"));
    }

    @Test
    void storedTemplateAuthorityIsSignedWhenNoHostHeaderIsPresent() {
        RequestMutationResult result = service.apply(List.of(sigV4(CONFIG.replace("sessionToken={{credentials.token}}\n", ""))),
                CREDENTIALS, new InjectionService.MutableHttpRequest("GET / HTTP/1.1", List.of(), "", "example.amazonaws.com"));
        assertTrue(header(result.headers(), "Authorization")
                .endsWith("Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31"));
    }

    @Test
    void diagnosticsAndErrorsNeverContainSecrets() {
        RequestMutationResult signed = service.apply(List.of(sigV4(CONFIG)), CREDENTIALS,
                new InjectionService.MutableHttpRequest("GET / HTTP/1.1", List.of("Host: h"), ""));
        assertTrue(signed.diagnostics().stream().anyMatch(d -> d.contains("Credential=AKIDEXAMPLE/20150830/us-east-1/service")));
        String broken = "secretKey=" + SECRET + "\n" + SECRET + "\nsessionToken=" + TOKEN;
        RequestMutationResult skipped = service.apply(List.of(sigV4(broken)), Map.of(),
                new InjectionService.MutableHttpRequest("GET / HTTP/1.1", List.of("Host: h"), ""));
        assertEquals(List.of("Host: h"), skipped.headers());
        IllegalArgumentException required = assertThrows(IllegalArgumentException.class, () -> service.applyRequired(
                List.of(sigV4(broken)), Map.of(), new InjectionService.MutableHttpRequest("GET / HTTP/1.1", List.of("Host: h"), "")));
        IllegalArgumentException noHost = assertThrows(IllegalArgumentException.class, () -> service.applyRequired(
                List.of(sigV4(CONFIG)), CREDENTIALS, new InjectionService.MutableHttpRequest("GET / HTTP/1.1", List.of(), "")));
        for (String text : List.of(String.join("\n", signed.diagnostics()), String.join("\n", skipped.diagnostics()),
                required.getMessage(), noHost.getMessage())) {
            assertFalse(text.contains(SECRET), text);
            assertFalse(text.contains(TOKEN), text);
        }
    }

    @Test
    void sigV4RuleNeedsNoSelector() {
        assertEquals("", sigV4(CONFIG).targetSelector());
        assertFalse(Target.REQUEST_AWS_SIGV4.usesTargetSelector());
    }

    private static InjectRule sigV4(String config) {
        return new InjectRule("sig", "Sign", true, Target.REQUEST_AWS_SIGV4, "",
                ValueSourceType.TEMPLATE, "", config, WriteStrategy.OVERWRITE);
    }

    private static String header(List<String> headers, String name) {
        return headers.stream().filter(h -> h.regionMatches(true, 0, name + ":", 0, name.length() + 1))
                .map(h -> h.substring(name.length() + 1).strip()).findFirst().orElseThrow();
    }

    @Test
    void theSignedHashIsTheHashOfTheBytesSent() throws Exception {
        String config = CONFIG.replace("sessionToken={{credentials.token}}\n", "") + "\ncontentSha256=true";
        InjectRule name = new InjectRule("n", "Name", true, Target.REQUEST_JSON_PATH, "name",
                ValueSourceType.STATIC, "", "T\u00fa Qu\u1ebf", WriteStrategy.OVERWRITE);
        for (String body : List.of("{\"name\":\"x\"}", "{\"name\":\"x\",\"file\":\"\u0089\u00ff\"}")) {
            RequestMutationResult result = service.applyRequired(List.of(sigV4(config), name), CREDENTIALS,
                    new InjectionService.MutableHttpRequest("POST / HTTP/1.1", List.of("Host: h"), body));
            byte[] sent = dev.nquangit.corestra.http.WireText.bytes(dev.nquangit.corestra.http.WireText.edited(body, result.body()));
            assertEquals(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(sent)),
                    header(result.headers(), "X-Amz-Content-Sha256"));
        }
    }

    @Test
    void anExtractedVietnameseValueIsPercentEncodedOnce() {
        for (String value : List.of("Qu\u1ebf", "Qu\u00e1\u00ba\u00bf")) { // typed, and as read from a response
            assertEquals("a=Qu%E1%BA%BF", new QueryParameterInjector().injectPairs("a=1", "a", value, WriteStrategy.OVERWRITE).target());
        }
    }
}
