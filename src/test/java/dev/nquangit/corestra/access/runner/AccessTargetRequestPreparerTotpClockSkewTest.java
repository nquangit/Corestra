package dev.nquangit.corestra.access.runner;

import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.access.variable.DefaultRuntimeValueProvider;
import dev.nquangit.corestra.access.variable.RenderMode;
import dev.nquangit.corestra.access.variable.ScopedVariableStore;
import dev.nquangit.corestra.access.variable.TemplateRenderer;
import dev.nquangit.corestra.access.variable.VariableResolver;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Access requests compute send-time TOTP codes in the clock of their rendered target host. */
class AccessTargetRequestPreparerTotpClockSkewTest {
    private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    private static final long SKEW = 120_000L;
    private final TemplateRenderer templates = new TemplateRenderer(new VariableResolver(new DefaultRuntimeValueProvider(), false));
    private final AccessRequestTemplateRenderer renderer = new AccessRequestTemplateRenderer(templates);

    @BeforeEach
    void setUp() {
        TotpClockSkew.reset();
        TotpClockSkew.setEnabled(true);
        long now = System.currentTimeMillis();
        TotpClockSkew.observe("api.example.test",
                DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(now + SKEW).atZone(ZoneOffset.UTC)), false, now);
    }

    @AfterEach
    void tearDown() {
        TotpClockSkew.reset();
    }

    @Test
    void templatedHostIsRenderedBeforeLookingUpItsSkew() {
        AccessTargetRequestPreparer preparer = new AccessTargetRequestPreparer(renderer,
                new AccessScopedVariableStoreFactory(), new ManualAuthApplier(templates), new StoredRequestHttpRequestAdapter());

        PreparedAccessRequest prepared = preparer.prepare(template("{{env.host}}"), AuthProfile.manual("a", "A", "user"),
                null, null, Map.of("host", "api.example.test", "otp", SECRET), Map.of(), Map.of(), RenderMode.STRICT, List.of());

        String header = prepared.request().orElseThrow().headerLines().getFirst();
        long server = System.currentTimeMillis() + SKEW;
        assertTrue(List.of("X-Otp: " + Totp.code(SECRET, server - 2_000L), "X-Otp: " + Totp.code(SECRET, server),
                "X-Otp: " + Totp.code(SECRET, server + 2_000L)).contains(header), header);
    }

    @Test
    void renderHostResolvesPlaceholdersAndRejectsUnresolvedOnes() {
        ScopedVariableStore store = ScopedVariableStore.empty().withEnv("host", "api.example.test");
        assertEquals("api.example.test", renderer.renderHost(template("{{env.host}}"), store, RenderMode.STRICT));
        assertEquals("literal.example", renderer.renderHost(template("literal.example"), store, RenderMode.STRICT));
        assertNull(renderer.renderHost(template("{{env.missing}}"), store, RenderMode.STRICT));
    }

    private static AccessRequestTemplate template(String host) {
        StoredRequestTemplate request = new StoredRequestTemplate("GET", "https", host, 443, "/",
                List.of("X-Otp: {{totp:env.otp}}"), "");
        return new AccessRequestTemplate("t", "T", request, Set.of(), OperationMetadata.unknown(),
                "flow-1", "step-1", "hash-1", true);
    }
}
