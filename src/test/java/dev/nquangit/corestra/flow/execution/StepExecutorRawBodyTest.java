package dev.nquangit.corestra.flow.execution;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.internal.MontoyaObjectFactory;
import burp.api.montoya.internal.ObjectFactoryLocator;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.ManualTestMessages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Captured binary bodies and HTTP versions are replayed as captured. */
@ResourceLock("MontoyaObjectFactory")
class StepExecutorRawBodyTest {
    private static final byte[] RAW = {'-', '-', 'b', (byte) 0xff, 0, (byte) 0xd8};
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
        return new StoredRequestTemplate("POST", "https", "api.test", 443, "/up", List.of("Content-Length: 6"), "--b\u00ff\u0000\u00d8",
                "HTTP/2", RAW);
    }

    @Test void unchangedBodyIsSentAsTheCapturedBytes() {
        var executor = new StepExecutor(new ExtractionService(), new InjectionService());
        executor.buildMontoyaRequest(captured(), "POST /up HTTP/2", captured().headerLines(), captured().body());
        assertArrayEquals(RAW, (byte[]) bodies.getFirst());
    }

    @Test void aBodyEditedByARuleIsSentAsText() {
        var executor = new StepExecutor(new ExtractionService(), new InjectionService());
        executor.buildMontoyaRequest(captured(), "POST /up HTTP/2", captured().headerLines(), "edited");
        assertEquals("edited", bodies.getFirst());
    }

    @Test void theStoredHttpVersionIsOnTheRequestLine() {
        var executor = new StepExecutor(new ExtractionService(), new InjectionService());
        executor.execute(new dev.nquangit.corestra.flow.FlowStep("s", "s", true, "", captured(), List.of(), List.of(), List.of(),
                dev.nquangit.corestra.flow.FlowStep.StepErrorStrategy.FAIL_FLOW),
                ExecutionContext.start("r", "f", java.util.Map.of(StepExecutor.RENDER_ONLY_STEP, "s"), 0L),
                request -> { throw new IllegalStateException("render only"); });
        assertTrue(raws.getFirst().startsWith("POST /up HTTP/2\r\n"), raws.getFirst());
    }
}
