package dev.nquangit.corestra.http.graphql;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphQlTest {

    private static List<String> fields(GraphQlOperation op) {
        return op.rootFields().stream().map(GraphQlOperation.Field::name).toList();
    }

    @Test
    void jsonObjectWithNamedMutation() {
        String body = "{\"query\":\"mutation UpdateUser($id: ID!, $input: UserInput = {a: [1]}) { updateUser(id: $id, input: $input) { id name } }\","
                + "\"variables\":{\"id\":\"42\",\"input\":{\"name\":\"x\"}}}";
        List<GraphQlOperation> ops = GraphQl.parse("application/json", body);
        assertEquals(1, ops.size());
        GraphQlOperation op = ops.getFirst();
        assertEquals("mutation", op.type());
        assertEquals("UpdateUser", op.name());
        assertEquals(List.of("updateUser"), fields(op));
        assertEquals(List.of("id", "input"), op.variableNames());
        assertEquals("42", op.variables().get("id").asText());
        assertEquals("mutation UpdateUser", op.label());
        assertFalse(op.batched());
    }

    @Test
    void anonymousShorthandQueryWithAliasesAndFragments() {
        String query = "# leading comment\n{ me: user(id: \"1 } {\") { ...F } second: user(id: 2) { id } ... on Query { viewer { id } } ...Root }"
                + " fragment Root on Query { node(id: 3) { id } } fragment F on User { id }";
        GraphQlOperation op = GraphQl.parse("application/graphql", query).getFirst();
        assertEquals("query", op.type());
        assertEquals("", op.name());
        assertEquals(List.of("user", "user", "viewer", "node"), fields(op));
        assertEquals("me", op.rootFields().get(0).alias());
        assertEquals("second", op.rootFields().get(1).responseKey());
        assertEquals("viewer", op.rootFields().get(2).responseKey());
        assertEquals("query user,user,viewer,node", op.label());
        // Spans point into the query text; fields from named fragments have none.
        var me = op.rootFields().get(0);
        assertEquals("me: user(id: \"1 } {\") { ...F }", query.substring(me.start(), me.end()));
        assertEquals(-1, op.rootFields().get(3).start());
    }

    @Test
    void operationNameSelectsTheOperation() {
        String body = "{\"operationName\":\"B\",\"query\":\"query A { a } subscription B { b }\"}";
        GraphQlOperation op = GraphQl.parse("application/json", body).getFirst();
        assertEquals("subscription", op.type());
        assertEquals("B", op.name());
        assertEquals(List.of("b"), fields(op));
    }

    @Test
    void withoutOperationNameTheFirstNamedOperationWins() {
        GraphQlOperation op = GraphQl.parse(null, "{\"query\":\"{ x } query Named { y }\"}").getFirst();
        assertEquals("Named", op.name());
        assertEquals(List.of("y"), fields(op));
    }

    @Test
    void batchArray() {
        String body = "[{\"query\":\"query A { a }\"},{\"query\":\"mutation B { b }\",\"variables\":\"{\\\"k\\\":1}\"}]";
        List<GraphQlOperation> ops = GraphQl.parse("application/json; charset=utf-8", body);
        assertEquals(2, ops.size());
        assertTrue(ops.get(0).batched());
        assertEquals(0, ops.get(0).index());
        assertEquals(1, ops.get(1).index());
        assertEquals("mutation", ops.get(1).type());
        assertEquals(1, ops.get(1).variables().get("k").asInt());
        assertEquals("{\"query\":\"mutation B { b }\",\"variables\":\"{\\\"k\\\":1}\"}", ops.get(1).envelope());
        assertEquals("query A, mutation B", GraphQl.label(ops));
    }

    @Test
    void blockStringsAndCommentsDoNotBreakBraces() {
        String query = "mutation M { add(text: \"\"\"a } \\\"\"\" b {\"\"\") # } comment {\n { id } other }";
        GraphQlOperation op = GraphQl.parse("application/graphql", query).getFirst();
        assertEquals(List.of("add", "other"), fields(op));
    }

    @Test
    void persistedQueryWithoutText() {
        String body = "{\"operationName\":\"GetUser\",\"variables\":{\"id\":7},\"extensions\":{\"persistedQuery\":{\"version\":1}}}";
        GraphQlOperation op = GraphQl.parse("application/json", body).getFirst();
        assertEquals("", op.type());
        assertEquals("GetUser", op.name());
        assertEquals("operation GetUser", op.label());
        assertEquals(7, op.variables().get("id").asInt());
    }

    @Test
    void getRequestQueryString() {
        List<GraphQlOperation> ops = GraphQl.parseRequest("GET",
                "/graphql?query=query%20Q%20%7B%20me%20%7B%20id%20%7D%20%7D&variables=%7B%22a%22%3A1%7D", "", "");
        assertEquals("Q", ops.getFirst().name());
        assertEquals(1, ops.getFirst().variables().get("a").asInt());
        assertTrue(GraphQl.parseRequest("GET", "/graphql?x=1", "", "").isEmpty());
    }

    @Test
    void jsonThatIsNotGraphQlIsEmpty() {
        assertTrue(GraphQl.parse("application/json", "{\"user\":\"a\"}").isEmpty());
        assertTrue(GraphQl.parse("application/json", "[1,2]").isEmpty());
        assertTrue(GraphQl.parse("text/plain", "query A { a }").isEmpty());
        assertTrue(GraphQl.parse(null, null).isEmpty());
        assertTrue(GraphQl.parse(null, "").isEmpty());
    }

    @Test
    void malformedInputNeverThrows() {
        for (String query : List.of("{", "}", "query", "query A {", "mutation ( { }", "{ a(b: \"unterminated }",
                "{ a(b: \"\"\"open }", "fragment F on X { a }", "type User { id: ID }", "{ ... }", "{ a: }", "query A($x: [Int!]! = [ ) { a }",
                "\uFEFF", "{ a } extra garbage }", "{ ...A } fragment A on Q { ...A }", "{ a(x: 1.2e }",
                "query \u0000 { a }")) {
            List<GraphQlOperation> ops = GraphQl.parse("application/graphql", query);
            assertTrue(ops.size() <= 1, query);
        }
        assertTrue(GraphQl.parse("application/json", "{\"query\":").isEmpty());
        assertTrue(GraphQl.parse("application/json", "{\"query\":\"{\"}").isEmpty());
        assertTrue(GraphQl.parse("application/json", "{\"query\":5}").isEmpty());
        // A batch keeps the elements that parse.
        assertEquals(1, GraphQl.parse("application/json", "[{\"query\":\"{ a }\"},{\"query\":\"{\"}, 3]").size());
    }

    @Test
    void recursiveFragmentsStop() {
        GraphQlOperation op = GraphQl.parse("application/graphql", "{ ...A } fragment A on Q { a ...B } fragment B on Q { ...A b }").getFirst();
        assertEquals(List.of("a", "b"), fields(op));
    }

    /** Runs on a small-stack thread, like a busy proxy thread; returns the result or the throwable's class name. */
    private static Object onSmallStack(java.util.function.Supplier<Object> work) throws InterruptedException {
        Object[] out = new Object[1];
        Thread thread = new Thread(null, () -> {
            try {
                out[0] = work.get();
            } catch (Throwable t) {
                out[0] = t.getClass().getName();
            }
        }, "small-stack", 256 * 1024);
        thread.start();
        thread.join();
        return out[0];
    }

    @Test
    void deepNestingIsRefusedNotAStackOverflow() throws InterruptedException {
        for (int n : new int[]{100, 20_000}) {
            String q = "{" + "...{".repeat(n) + "a" + "}".repeat(n) + "}";
            assertEquals(List.of(), onSmallStack(() -> GraphQl.parse("application/json", "{\"query\":\"" + q + "\"}")), "inline " + n);
            StringBuilder f = new StringBuilder("query Q{...f0}");
            for (int i = 0; i < n; i++) f.append(" fragment f").append(i).append(" on T{...f").append(i + 1).append('}');
            f.append(" fragment f").append(n).append(" on T{a}");
            assertEquals(List.of(), onSmallStack(() -> GraphQl.parse("application/graphql", f.toString())), "fragments " + n);
        }
        // Within the limit both still parse.
        String q = "{" + "...{".repeat(40) + "a" + "}".repeat(40) + "}";
        assertEquals(List.of("a"), fields(GraphQl.parse("application/graphql", q).getFirst()));
        StringBuilder f = new StringBuilder("query Q{...f0}");
        for (int i = 0; i < 40; i++) f.append(" fragment f").append(i).append(" on T{...f").append(i + 1).append('}');
        f.append(" fragment f40 on T{a}");
        assertEquals(List.of("a"), fields(GraphQl.parse("application/graphql", f.toString()).getFirst()));
    }

    @Test
    void tooManyTokensIsRefused() {
        String many = "{ a(" + "x: 1 ".repeat(GraphQl.MAX_TOKENS) + ") }";
        assertTrue(GraphQl.parse("application/graphql", many).isEmpty());
        assertEquals(1, GraphQl.parse("application/graphql", "{ a(" + "x: 1 ".repeat(1000) + ") }").size());
    }

    @Test
    void looksLikeGraphQlWithoutContentType() {
        assertTrue(GraphQl.isGraphQl(null, "{\"query\":\"{ a }\"}"));
        assertFalse(GraphQl.isGraphQl(null, "{\"a\":1}"));
    }
}
