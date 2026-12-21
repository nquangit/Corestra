package dev.nquangit.corestra.access.template;

import dev.nquangit.corestra.flow.StoredRequestTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphQlTemplatesTest {
    private static StoredRequestTemplate json(String body) {
        return new StoredRequestTemplate("POST", "https", "api.test", 443, "/graphql",
                List.of("Content-Type: application/json"), body, "HTTP/2", (byte[]) null);
    }

    @Test
    void splitsABatchIntoOneRequestPerOperationKeepingPlaceholdersAndVersion() {
        StoredRequestTemplate batch = json("[{\"query\":\"query A { a }\"},"
                + "{\"query\":\"mutation B($id: ID!) { b(id: $id) }\",\"variables\":{\"id\":{{data.userId}},\"n\":\"{{data.name}}\"}}]");
        List<GraphQlTemplates.Part> parts = GraphQlTemplates.split(batch);
        assertEquals(2, parts.size());
        assertEquals("query A", parts.get(0).label());
        assertEquals("{\"query\":\"query A { a }\"}", parts.get(0).request().body());
        assertEquals("mutation B", parts.get(1).label());
        assertEquals("{\"query\":\"mutation B($id: ID!) { b(id: $id) }\",\"variables\":{\"id\":{{data.userId}},\"n\":\"{{data.name}}\"}}",
                parts.get(1).request().body());
        assertEquals("HTTP/2", parts.get(1).request().httpVersion());
        assertEquals("/graphql", parts.get(1).request().pathAndQuery());
        assertTrue(GraphQlTemplates.split(json("{\"query\":\"{ a }\"}")).isEmpty(), "not a batch");
        assertTrue(GraphQlTemplates.split(json("[{\"query\":\"{ a }\"}]")).isEmpty(), "one operation");
    }

    @Test
    void aliasVariantsRepeatTheRootFieldWithOtherArgumentValues() {
        StoredRequestTemplate request = json("{\"query\":\"query U($id: ID!) { me: user(id: $id) { name } other }\","
                + "\"variables\":{\"id\":{{data.userId}}}}");
        assertEquals(List.of("user", "other"), GraphQlTemplates.fieldNames(request));
        assertEquals(List.of("id"), GraphQlTemplates.arguments(request, 0));
        StoredRequestTemplate variants = GraphQlTemplates.aliasVariants(request, 0, "id", List.of("7", "alice\"x"));
        assertEquals("{\"query\":\"query U($id: ID!) { me: user(id: $id) { name } v1: user(id: 7) { name }"
                + " v2: user(id: \\\"alice\\\\\\\"x\\\") { name } other }\",\"variables\":{\"id\":{{data.userId}}}}", variants.body());
        assertEquals("HTTP/2", variants.httpVersion());
    }

    @Test
    void aliasVariantsOnAGraphQlBodyKeepStringLiterals() {
        StoredRequestTemplate request = new StoredRequestTemplate("POST", "https", "api.test", 443, "/graphql",
                List.of("Content-Type: application/graphql"), "{ order(orderId: \"A-1\", full: true) { total } }");
        assertEquals(List.of("orderId", "full"), GraphQlTemplates.arguments(request, 0));
        assertEquals("{ order(orderId: \"A-1\", full: true) { total } v1: order(orderId: \"42\", full: true) { total } }",
                GraphQlTemplates.aliasVariants(request, 0, "orderId", List.of("42")).body());
    }

    @Test
    void aliasVariantsExplainWhatIsMissing() {
        StoredRequestTemplate noArgs = json("{\"query\":\"{ me { id } }\"}");
        assertTrue(GraphQlTemplates.arguments(noArgs, 0).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> GraphQlTemplates.aliasVariants(noArgs, 0, "id", List.of("1")));
        assertThrows(IllegalArgumentException.class, () -> GraphQlTemplates.aliasVariants(json("[{\"query\":\"{ a(id: 1) }\"},"
                + "{\"query\":\"{ b }\"}]"), 0, "id", List.of("1")));
        assertThrows(IllegalArgumentException.class, () -> GraphQlTemplates.aliasVariants(json("{\"a\":1}"), 0, "id", List.of("1")));
        assertThrows(IllegalArgumentException.class, () -> GraphQlTemplates.aliasVariants(json("{\"query\":\"{ a(id: 1) }\"}"),
                0, "id", List.of()));
    }
}
