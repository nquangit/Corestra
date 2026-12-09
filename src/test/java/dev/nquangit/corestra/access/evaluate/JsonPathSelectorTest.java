package dev.nquangit.corestra.access.evaluate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonPathSelectorTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String DOC = """
            {"data":{"token":"abc","a.b":"dotted"},
             "items":[{"id":1,"role":"admin","name":"x"},{"id":2,"role":"user","name":"y"}],
             "meta":{"deep":{"id":9}}}""";

    private static List<String> texts(String path) throws Exception {
        return JsonPathSelector.select(MAPPER.readTree(DOC), path).stream().map(JsonPathSelector::comparableText).toList();
    }

    @Test
    void legacyDotPathsKeepWorking() throws Exception {
        assertEquals(List.of("abc"), texts("data.token"));
        assertEquals(List.of("2"), texts("items.1.id"));
        assertEquals(List.of("1", "2"), texts("items.id"));
        assertEquals(List.of("1", "2"), texts("items[*].id"));
        assertEquals(List.of("abc"), texts("$.data.token"));
    }

    @Test
    void fullJsonPathSyntax() throws Exception {
        assertEquals(List.of("1", "2", "9"), texts("$..id"));
        assertEquals(List.of("x"), texts("$.items[?(@.role=='admin')].name"));
        assertEquals(List.of("dotted"), texts("$.data['a.b']"));
        assertEquals(List.of("dotted"), texts("$['data']['a.b']"));
        assertEquals(List.of("y"), texts("$.items[-1].name"));
        assertEquals(List.of("x", "y"), texts("$.items[0,1].name"));
        assertEquals(List.of("x"), texts("items[?(@.id==1)].name"));
        // existence filters build an internal Jayway configuration: must not need json-smart
        assertEquals(List.of("1", "2"), texts("$.items[?(@.role)].id"));
    }

    @Test
    void pointerAndMissing() throws Exception {
        assertEquals(List.of("abc"), texts("pointer:/data/token"));
        assertEquals(List.of(), texts("$.nope.deeper"));
        assertEquals(List.of(), texts("$.items[?(@.role=='root')].name"));
        assertEquals(List.of(), texts("$.items[?(@.role=="));
    }

    @Test
    void validation() {
        assertTrue(JsonPathSelector.validate("$.items[?(@.role=='admin')].name").isEmpty());
        assertTrue(JsonPathSelector.validate("items.0.id").isEmpty());
        assertTrue(JsonPathSelector.validate("$.items[?(@.role==").isPresent());
    }

    @Test
    void locationsPointAtParentAndKey() throws Exception {
        JsonNode root = MAPPER.readTree(DOC);
        List<JsonPathSelector.Location> found = JsonPathSelector.locations(root, "$..role");
        assertEquals(2, found.size());
        assertEquals("role", found.get(0).field());
        assertEquals(root.get("items").get(0), found.get(0).parent());
        List<JsonPathSelector.Location> elements = JsonPathSelector.locations(root, "$.items[?(@.id==2)]");
        assertEquals(1, elements.get(0).index());
        assertEquals(root.get("items"), elements.get(0).parent());
    }
}
