package dev.nquangit.corestra.access.runner;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.integration.ManualTestMessages;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.variable.ScopedVariableStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An HTTP/2 template with a binary body survives Access rendering, auth and sending. */
@ResourceLock("MontoyaObjectFactory")
class StoredRequestHttpRequestAdapterRawBodyTest {
    private static final byte[] RAW = {'-', '-', 'b', (byte) 0xff, 0, (byte) 0xd8};
    private static final TemplateRenderer TEMPLATES = new TemplateRenderer(new VariableResolver(key -> Optional.empty()));
    private static final AccessRequestTemplateRenderer RENDERER = new AccessRequestTemplateRenderer(TEMPLATES);
    private MontoyaObjectFactory previous;
    private final List<String> raws = new ArrayList<>();
    private final List<Object> bodies = new ArrayList<>();

    @BeforeEach void setup() {
        previous = ObjectFactoryLocator.FACTORY;
        ObjectFactoryLocator.FACTORY = ManualTestMessages.proxy(MontoyaObjectFactory.class, (p, m, a) -> switch (m.getName()) {
            case "httpService" -> ManualTestMessages.service((String) a[0], (int) a[1], (boolean) a[2]);
            case "byteArray" -> ManualTestMessages.bytes((byte[]) a[0]);
            case "httpRequest" -> {
                raws.add(a[a.length - 1].toString());
                yield ManualTestMessages.proxy(HttpRequest.class, (q, n, b) -> {
                    if (n.getName().equals("withBody")) bodies.add(b[0] instanceof ByteArray bytes ? bytes.getBytes() : b[0]);
                    return switch (n.getName()) { case "withBody" -> q; case "toString" -> "raw"; default -> null; };
                });
            }
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    @AfterEach void restore() { ObjectFactoryLocator.FACTORY = previous; }

    private static StoredRequestTemplate captured() {
        return new StoredRequestTemplate("POST", "https", "api.test", 443, "/up", List.of("Content-Length: 6"),
                "--b\u00ff\u0000\u00d8", "HTTP/2", RAW);
    }

    @Test void capturedBytesAndVersionAreSentAfterRenderingAndAuth() {
        AccessRequestTemplate template = new AccessRequestTemplate("t", "up", captured(), java.util.Set.of(),
                OperationMetadata.unknown(), null, null, null, true);
        StoredRequestTemplate rendered = RENDERER.render(template, ScopedVariableStore.empty(), RenderMode.STRICT).renderedRequest();
        StoredRequestTemplate authorized = new ManualAuthApplier(TEMPLATES).apply(rendered, new AuthState(Map.of(), Map.of("X-A", "1"), Map.of("s", "1"), 0, 0),
                ScopedVariableStore.empty(), RenderMode.STRICT);

        new StoredRequestHttpRequestAdapter().toHttpRequest(authorized);

        assertTrue(raws.getFirst().startsWith("POST /up HTTP/2\r\n"), raws.getFirst());
        assertArrayEquals(RAW, (byte[]) bodies.getFirst());
    }

    @Test void anEditedBodyIsSentAsTextOverTheSameVersion() {
        StoredRequestTemplate edited = captured().with("POST", "https", "api.test", 443, "/up",
                List.of(), "edited");

        new StoredRequestHttpRequestAdapter().toHttpRequest(edited);

        assertTrue(raws.getFirst().startsWith("POST /up HTTP/2\r\n"), raws.getFirst());
        assertEquals("edited", bodies.getFirst());
    }
}
