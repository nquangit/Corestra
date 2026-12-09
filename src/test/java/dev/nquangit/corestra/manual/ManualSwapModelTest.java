package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.manual.ManualLaneRunner.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ManualSwapModelTest {
    private static final InjectRule HEADER = new InjectRule("i", "acct", true, InjectRule.Target.REQUEST_HEADER, "X-Acct",
            InjectRule.ValueSourceType.VARIABLE, "data.accountId", "", InjectRule.WriteStrategy.OVERWRITE);
    private static final FlowStep STEP = new FlowStep("s3", "Transfer", true, "", new StoredRequestTemplate("POST", "https", "api.test", 443,
            "/transfer?to={{to|urlEncode}}&t={{runtime.uuid}}", List.of("Authorization: Bearer {{auth.token}}", "X-Otp: {{totp:otp}}"),
            "{\"amount\":{{amount}},\"lit\":\"\\{{no}}\",\"v\":\"{{pkce.verifier}}\"}"), List.of(), List.of(HEADER), List.of(), FlowStep.StepErrorStrategy.CONTINUE_FLOW);

    private static ManualSwapModel model() {
        var options = ManualRunOptions.defaults();
        var flow = new FlowDefinition("f", "F", "", true, List.of(STEP), null, null, null);
        return new ManualSwapModel(new Pause(flow, 0, STEP, List.of(
                new LaneSnapshot(new Lane("a", Map.of("to", "10021", "amount", "5", "auth.token", "ta", "data.accountId", "1", "extra", "x"), ManualTestRunner.State.empty(), options), "ra", null),
                new LaneSnapshot(new Lane("b", Map.of("to", "10057", "amount", "5", "auth.token", "tb", "data.accountId", "2"), ManualTestRunner.State.empty(), options), "rb", null))));
    }

    @Test void rowsAreTheKeysTheStepUses() {
        assertEquals(List.of("to", "auth.token", "otp", "amount", "data.accountId"), ManualSwapModel.usedKeys(STEP));
        assertEquals(List.of("to", "otp", "amount", "data.accountId"), model().rows(true, false));
        assertEquals(List.of("to", "auth.token", "otp", "amount", "data.accountId", "extra"), model().rows(false, true));
        assertEquals(List.of("to", "auth.token", "otp", "amount"), ManualSwapModel.usedKeys(STEP.withManualInjectRulesEnabled(false)));
    }

    @Test void copySwapSwapAllUndoAndChangedTracking() {
        var m = model();
        assertFalse(m.dirty());
        m.copy("to", "a", "b");
        assertEquals("10021", m.value("b", "to")); assertTrue(m.changed("b", "to")); assertFalse(m.changed("a", "to"));
        m.copy("amount", "a", "b"); // same value: no event
        m.copy("extra", "b", "a"); // absent in b: removed in a
        assertNull(m.value("a", "extra")); assertTrue(m.changed("a", "extra"));
        m.edit("a", "amount", "999");
        m.swapAll(m.rows(true, false), "a", "b");
        assertEquals("999", m.value("b", "amount")); assertEquals("5", m.value("a", "amount"));
        assertEquals("2", m.value("a", "data.accountId")); assertEquals("1", m.value("b", "data.accountId"));
        assertEquals(List.of(
                new ManualSwapModel.SwapEvent("s3", "to", "a", "b", "10021"),
                new ManualSwapModel.SwapEvent("s3", "extra", "b", "a", null),
                new ManualSwapModel.SwapEvent("s3", "amount", "a", "b", "999"), new ManualSwapModel.SwapEvent("s3", "amount", "b", "a", "5"),
                new ManualSwapModel.SwapEvent("s3", "data.accountId", "a", "b", "1"), new ManualSwapModel.SwapEvent("s3", "data.accountId", "b", "a", "2")), m.events());
        var decision = m.decision(Action.CONTINUE);
        assertEquals(Set.of("a", "b"), decision.variables().keySet());
        assertEquals("tb", decision.variables().get("b").get("auth.token"), "full maps, untouched keys kept");
        assertEquals(Map.of(), decision.sessionFrom());
        m.undo();
        assertFalse(m.dirty()); assertTrue(m.events().isEmpty()); assertEquals("x", m.value("a", "extra"));
        assertEquals(Map.of(), m.decision(Action.SKIP_STEP).variables());
    }

    @Test void swapSessionsIsAPermutationAndUndoable() {
        var m = model();
        m.swapSessions("a", "b");
        assertTrue(m.dirty());
        assertEquals(Map.of("a", "b", "b", "a"), m.decision(Action.CONTINUE).sessionFrom());
        m.swapSessions("a", "b");
        assertEquals(Map.of(), m.decision(Action.CONTINUE).sessionFrom());
        m.swapSessions("b", "a"); m.undo();
        assertEquals("a", m.sessionOf("a"));
        assertThrows(IllegalArgumentException.class, () -> m.swapSessions("a", "zzz"));
    }
}
