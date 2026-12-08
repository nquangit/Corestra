package dev.nquangit.corestra.http.inject;

import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.flow.rule.InjectRule.Target;
import dev.nquangit.corestra.flow.rule.InjectRule.ValueSourceType;
import dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.http.transform.TotpClockSkew;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** InjectionService renders send-time TOTP codes in the clock of the request's Host. */
class InjectionServiceTotpClockSkewTest {
    private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    private static final long SKEW = 120_000L;
    private final InjectionService service = new InjectionService();

    @BeforeEach
    void setUp() {
        TotpClockSkew.reset();
        TotpClockSkew.setEnabled(true);
        long now = System.currentTimeMillis();
        String serverDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(now + SKEW).atZone(ZoneOffset.UTC));
        TotpClockSkew.observe("skewed.example", serverDate, false, now);
    }

    @AfterEach
    void tearDown() {
        TotpClockSkew.reset();
    }

    @Test
    void codeUsesTheLearnedOffsetOfTheHostHeaderOnly() {
        assertTrue(serverCodes().contains(render("skewed.example:443")));
        assertTrue(localCodes().contains(render("other.example")));
    }

    @Test
    void callerServiceHostWinsOverADifferentHostHeader() {
        // Service 10.0.0.5-style send: the caller's scope names the learned host, the Host header does not.
        assertTrue(serverCodes().contains(TotpClockSkew.forHost("skewed.example", () -> render("other.example"))));
        assertTrue(localCodes().contains(TotpClockSkew.forHost("other.example", () -> render("skewed.example"))));
    }

    @Test
    void missingHostHeaderWithoutScopeKeepsLocalTime() {
        assertTrue(localCodes().contains(render(null)));
        assertTrue(serverCodes().contains(TotpClockSkew.forHost("skewed.example", () -> render(null))));
    }

    @Test
    void disabledCorrectionKeepsLocalTime() {
        TotpClockSkew.setEnabled(false);
        assertTrue(localCodes().contains(render("skewed.example")));
    }

    private String render(String host) {
        InjectRule rule = new InjectRule("otp", "otp", true, Target.REQUEST_HEADER, "X-Otp",
                ValueSourceType.TEMPLATE, "", "{{totp:otp}}", WriteStrategy.OVERWRITE);
        var result = service.apply(List.of(rule), Map.of("otp", SECRET),
                new InjectionService.MutableHttpRequest("GET / HTTP/1.1", host == null ? List.of() : List.of("Host: " + host), ""));
        return result.headers().stream().filter(h -> h.startsWith("X-Otp: ")).findFirst().orElseThrow().substring(7);
    }

    // Accept either side of a 30 s boundary crossed while the test runs (Date has 1 s resolution).
    private static List<String> serverCodes() {
        long now = System.currentTimeMillis() + SKEW;
        return List.of(Totp.code(SECRET, now - 2_000L), Totp.code(SECRET, now), Totp.code(SECRET, now + 2_000L));
    }

    private static List<String> localCodes() {
        long now = System.currentTimeMillis();
        return List.of(Totp.code(SECRET, now - 2_000L), Totp.code(SECRET, now));
    }
}
