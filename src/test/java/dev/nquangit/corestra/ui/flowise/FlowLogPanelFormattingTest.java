package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FlowLogPanelFormattingTest {
    @Test
    void requestLineKeepsTheCompleteFirstLine() {
        String path = "/" + "segment/".repeat(100);
        FlowExecutionLog.Entry entry = new FlowExecutionLog.Entry(
                "run", "flow", "Flow", "step", true, "", 200, 1L, 2L,
                "GET " + path + " HTTP/1.1\r\nHost: example.test\r\n\r\n", "");

        assertEquals("GET " + path + " HTTP/1.1", FlowLogPanel.requestLine(entry));
    }
}
