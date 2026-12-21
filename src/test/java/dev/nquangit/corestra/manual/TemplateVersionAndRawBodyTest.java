package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.*;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.persistence.FlowExportSanitizer;
import dev.nquangit.corestra.access.security.RedactionService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Export, Manual import, the Manual editor codec and rendering keep a captured HTTP/2 request line and binary body. */
class TemplateVersionAndRawBodyTest {
    private static final byte[] BINARY = {0, (byte) 0xff, (byte) 0xfe, 'a', 0x7f, (byte) 0x80};
    private static final StoredRequestTemplate H2 = new StoredRequestTemplate("POST", "https", "app.test", 443, "/upload",
            List.of("Content-Type: application/octet-stream", "X-Id: 7"), "\u0000\uFFFD\uFFFDa\u007F\uFFFD", "HTTP/2", BINARY);

    @Test void exportSanitizerKeepsVersionAndBytes() {
        StoredRequestTemplate out = new FlowExportSanitizer(new RedactionService()).sanitizeRequest(H2, true);
        assertEquals("HTTP/2", out.httpVersion());
        assertArrayEquals(BINARY, out.rawBody());
    }

    @Test void manualImportInliningAHeaderKeepsVersionAndBytes() {
        var step = new FlowStep("s", "S", true, "", H2, List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        var before = new FlowDefinition("f", "F", "", true, List.of(step), null, null, null);
        var rule = new InjectRule("r", "id", true, InjectRule.Target.REQUEST_HEADER, "X-Id",
                InjectRule.ValueSourceType.VARIABLE, "id", "", InjectRule.WriteStrategy.OVERWRITE, List.of());
        var after = new FlowDefinition("f", "F", "", true, List.of(step.withInjectRules(List.of(rule))), null, null, null);

        StoredRequestTemplate out = new ManualFlowImporter().inlineChangedInjectRules(before, after).steps().getFirst().requestTemplate();

        assertTrue(out.headerLines().contains("X-Id: {{id}}"), out.headerLines().toString());
        assertEquals("HTTP/2", out.httpVersion());
        assertArrayEquals(BINARY, out.rawBody());
    }

    @Test void codecWritesTheVersionAndAnUneditedBodyKeepsItsBytes() {
        String text = ManualRequestCodec.format(H2);
        assertTrue(text.startsWith("POST /upload HTTP/2\r\n"), text);

        StoredRequestTemplate parsed = ManualRequestCodec.parse(ManualRequestCodec.origin(H2), text.replace("X-Id: 7", "X-Id: 8"), H2);
        assertEquals("HTTP/2", parsed.httpVersion());
        assertArrayEquals(BINARY, parsed.rawBody());
        assertTrue(parsed.headerLines().contains("X-Id: 8"));

        StoredRequestTemplate edited = ManualRequestCodec.parse(ManualRequestCodec.origin(H2), text.replace("a\u007F", "b"), H2);
        assertNull(edited.rawBody(), "an edited body is sent as text");
        assertEquals("HTTP/1.1", ManualRequestCodec.parse("https://app.test:443", "GET / HTTP/1.1\r\n\r\n", H2).httpVersion());
    }

    @Test void renderingKeepsTheVersionAndAnUnchangedBody() {
        StoredRequestTemplate out = ManualRequestTemplate.render(H2, java.util.Map.of());
        assertEquals("HTTP/2", out.httpVersion());
        assertArrayEquals(BINARY, out.rawBody());
    }
}
