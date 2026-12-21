package dev.nquangit.corestra.flow;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.persistence.FlowSerializer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class StoredRequestTemplateFidelityTest {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0, (byte) 0xff, '\r', '\n'};

    private static StoredRequestTemplate captured() {
        return new StoredRequestTemplate("POST", "https", "api.test", 443, "/upload", List.of("Content-Type: image/png"),
                "\u0089PNG", "HTTP/2", PNG);
    }

    @Test void httpVersionAndRawBodyRoundTripThroughFlowPersistence() {
        var step = new FlowStep("s", "Upload", true, "", captured(), List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        var flow = new FlowDefinition("f", "F", "", true, List.of(step), null, null, null);
        FlowSerializer serializer = new FlowSerializer();

        StoredRequestTemplate restored = serializer.deserialize(serializer.serialize(List.of(flow))).getFirst().steps().getFirst().requestTemplate();

        assertEquals(captured(), restored);
        assertEquals("HTTP/2", restored.httpVersion());
        assertArrayEquals(PNG, restored.rawBody());
    }

    @Test void plainHttp11TemplatesSerializeAsBeforeAndOldJsonDefaultsToHttp11() throws Exception {
        var plain = new StoredRequestTemplate("GET", "https", "api.test", 443, "/", List.of(), "");
        String json = new ObjectMapper().writeValueAsString(plain);
        assertFalse(json.contains("httpVersion"), json);
        assertFalse(json.contains("bodyBase64"), json);
        StoredRequestTemplate old = new ObjectMapper().readValue(
                "{\"method\":\"GET\",\"scheme\":\"https\",\"host\":\"a\",\"port\":443,\"pathAndQuery\":\"/\",\"headerLines\":[],\"body\":\"\"}",
                StoredRequestTemplate.class);
        assertEquals("HTTP/1.1", old.httpVersion());
        assertNull(old.rawBody());
        assertEquals("HTTP/1.1", new StoredRequestTemplate("GET", "https", "a", 443, "/", List.of(), "", " http/1.1 ", (byte[]) null).httpVersion());
    }

    @Test void copiesKeepTheVersionAndKeepRawBytesOnlyWhileTheBodyIsUnchanged() {
        StoredRequestTemplate moved = captured().with("POST", "https", "other.test", 8443, "/u", List.of(), captured().body());
        assertEquals("HTTP/2", moved.httpVersion());
        assertArrayEquals(PNG, moved.rawBody());
        StoredRequestTemplate edited = captured().with("POST", "https", "api.test", 443, "/upload", List.of(), "changed");
        assertEquals("HTTP/2", edited.httpVersion());
        assertNull(edited.rawBody());
    }
}
