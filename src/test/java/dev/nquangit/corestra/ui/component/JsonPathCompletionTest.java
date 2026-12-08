package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.http.extract.JsonBodyExtractor;
import dev.nquangit.corestra.http.inject.JsonBodyInjector;
import dev.nquangit.corestra.ui.component.JsonPathCompletion.Candidate;
import dev.nquangit.corestra.ui.component.JsonPathCompletion.Dialect;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonPathCompletionTest {
    private static final String BODY = "{\"data\":{\"token\":\"abc\",\"items\":[{\"id\":7}]},\"a.b\":1}";

    @Test
    void listsNodesInDocumentOrderAndSkipsUnaddressableKeys() {
        List<String> extract = JsonPathCompletion.candidates(BODY).stream()
                .map(candidate -> candidate.render(Dialect.EXTRACT, "")).toList();
        assertEquals(List.of("data", "data.token", "data.items", "$.data.items[0]", "$.data.items[0].id"), extract);
    }

    @Test
    void rendersEachDialectAndTheSyntaxTheUserStarted() {
        Candidate id = JsonPathCompletion.candidates(BODY).stream()
                .filter(candidate -> candidate.segments().size() == 4).findFirst().orElseThrow();
        assertEquals("$.data.items[0].id", id.render(Dialect.EXTRACT, "it"));
        assertEquals("data.items[0].id", id.render(Dialect.INJECT, "it"));
        assertEquals("$.data.items[0].id", id.render(Dialect.INJECT, "$.d"));
        assertEquals("pointer:/data/items/0/id", id.render(Dialect.EXTRACT, "pointer:"));
        assertEquals("7", id.preview());
    }

    @Test
    void renderedPathsResolveWithTheRuntimeExtractorAndInjector() {
        for (Candidate candidate : JsonPathCompletion.candidates(BODY)) {
            for (String typed : List.of("", "$", "pointer:")) {
                String path = candidate.render(Dialect.EXTRACT, typed);
                assertTrue(new JsonBodyExtractor().extract(BODY, path, "v").isSuccess(), path);
            }
        }
        Candidate token = JsonPathCompletion.candidates(BODY).get(1);
        String injected = new JsonBodyInjector().inject(BODY, token.render(Dialect.INJECT, ""), "zzz",
                dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy.OVERWRITE).body();
        assertTrue(injected.contains("zzz"), injected);
    }

    @Test
    void filterPutsPrefixMatchesFirstAndDropsExactMatch() {
        List<Candidate> candidates = JsonPathCompletion.candidates(BODY);
        List<String> labels = JsonPathCompletion.filter(candidates, Dialect.INJECT, "data.items");
        assertTrue(labels.getFirst().startsWith("data.items[0]"), labels.toString());
        List<String> contains = JsonPathCompletion.filter(candidates, Dialect.INJECT, "TOK");
        assertEquals(1, contains.size());
        assertTrue(contains.getFirst().startsWith("data.token"), contains.toString());
        assertEquals(List.of(), JsonPathCompletion.candidates("not json"));
    }

    @Test
    void previewKeepsLongValues() {
        String value = "x".repeat(100);

        List<Candidate> candidates = JsonPathCompletion.candidates("{\"data\":{\"value\":\"" + value + "\"}}");

        assertEquals("{1 fields}", candidates.getFirst().preview());
        assertEquals("\"" + value + "\"", candidates.get(1).preview());
    }
}
