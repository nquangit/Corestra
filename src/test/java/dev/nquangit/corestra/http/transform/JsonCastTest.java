package dev.nquangit.corestra.http.transform;

import dev.nquangit.corestra.access.variable.RenderMode;
import dev.nquangit.corestra.access.variable.ScopedVariableStore;
import dev.nquangit.corestra.access.variable.TemplateRenderer;
import dev.nquangit.corestra.access.variable.VariableResolver;
import dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy;
import dev.nquangit.corestra.flow.rule.InjectValueTemplate;
import dev.nquangit.corestra.http.inject.JsonBodyInjector;
import dev.nquangit.corestra.manual.ManualRequestTemplate;
import dev.nquangit.corestra.session.RequestTemplateRenderer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class JsonCastTest {
    private final ValueTransformService service = new ValueTransformService();

    @Test
    void castsValidateTheValueAndNeverEchoIt() {
        assertEquals("-1.5e3", service.apply(" -1.5e3 ", List.of("number")).value());
        assertEquals("false", service.apply("false", List.of("bool")).value());
        assertEquals("{\"a\":[1,null]}", service.apply("{\"a\":[1,null]}", List.of("json")).value());
        for (var bad : List.of(List.of("secret-007", "number"), List.of("007", "number"), List.of("yes", "bool"),
                List.of("{\"a\":", "json"), List.of("1 2", "json"), List.of("", "json"))) {
            var result = service.apply(bad.get(0), List.of(bad.get(1)));
            assertFalse(result.success(), bad.toString());
            assertFalse(result.error().contains("secret"), result.error());
        }
        assertEquals(Optional.of("number"), JsonCast.of(List.of("trim", " Number ")));
        assertEquals(Optional.empty(), JsonCast.of(List.of("number", "trim")));
    }

    @Test
    void quotesAroundAWholeJsonStringAreDroppedInEveryRenderer() {
        String body = "{\"id\":\"{{data.id|number}}\",\"on\":\"{{data.on|bool}}\",\"text\":\"{{data.id}}\","
                + "\"mid\":\"n={{data.id|number}}\",\"esc\":\"\\\"{{data.id|number}}\\\"\"}";
        String expected = "{\"id\":42,\"on\":true,\"text\":\"42\",\"mid\":\"n=42\",\"esc\":\"\\\"42\\\"\"}";
        Map<String, String> values = Map.of("data.id", "42", "data.on", "true");

        assertEquals(expected, ManualRequestTemplate.render(body, values));
        assertEquals(expected, InjectValueTemplate.render(body, values));
        assertEquals(expected, RequestTemplateRenderer.render(body, values, 0L).text());
        ScopedVariableStore store = ScopedVariableStore.empty().withData("id", "42").withData("on", "true");
        assertEquals(expected, new TemplateRenderer(new VariableResolver(key -> Optional.empty()))
                .render(body, store, RenderMode.STRICT).rendered());
    }

    @Test
    void invalidCastValuesAreNotSent() {
        String body = "{\"id\":\"{{data.id|number}}\"}";
        assertThrows(IllegalArgumentException.class, () -> ManualRequestTemplate.render(body, Map.of("data.id", "1,2")));
        var session = RequestTemplateRenderer.render(body, Map.of("data.id", "1,2"), 0L);
        assertEquals(List.of("{{data.id|number}}"), session.unresolved());
        assertEquals(body, session.text());
    }

    @Test
    void jsonPathRulesWriteTheCastTypeEvenOverStringsAndNewFields() {
        JsonBodyInjector injector = new JsonBodyInjector();
        String body = "{\"id\":\"1\",\"tags\":[]}";
        assertEquals("{\"id\":1024,\"tags\":[]}", injector.inject(body, "id", "1024", WriteStrategy.OVERWRITE, "number").body());
        assertEquals("{\"id\":\"1\",\"tags\":[],\"admin\":true}",
                injector.inject(body, "admin", "true", WriteStrategy.OVERWRITE, "bool").body());
        assertEquals("{\"id\":\"1\",\"tags\":{\"a\":1.50}}",
                injector.inject(body, "$.tags", "{\"a\":1.50}", WriteStrategy.OVERWRITE, "json").body());
        assertEquals("{\"id\":\"1024\",\"tags\":[]}", injector.inject(body, "id", "1024", WriteStrategy.OVERWRITE).body(),
                "without a cast the existing string type is kept");
    }
}
