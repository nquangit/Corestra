package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.FlowStep;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Raw facts for two lanes, step by step. Deliberately no verdict: the tester judges. */
public final class ManualLaneComparison {
    private ManualLaneComparison() { }

    /** Whether the two response bodies are byte-identical; MISSING when a lane has no response for the step. */
    public enum Body { IDENTICAL, DIFFERENT, MISSING }

    /** One step. Status/size are -1 when the lane has no response for the step. */
    public record Row(String stepId, String stepName, int statusA, int statusB, int sizeA, int sizeB, Body body) {
        /** Size of B minus size of A, or null when either side is missing. */
        public Integer deltaLength() { return sizeA < 0 || sizeB < 0 ? null : sizeB - sizeA; }
    }

    /**
     * Compares raw HTTP responses (status line, headers, blank line, body) per step id.
     *
     * @param steps flow steps in display order
     * @param laneA raw responses of lane A by step id
     * @param laneB raw responses of lane B by step id
     * @return one row per step
     */
    public static List<Row> compare(List<FlowStep> steps, Map<String, byte[]> laneA, Map<String, byte[]> laneB) {
        ArrayList<Row> rows = new ArrayList<>();
        for (FlowStep step : steps) {
            byte[] a = laneA.get(step.id()), b = laneB.get(step.id());
            Body body = a == null || b == null ? Body.MISSING
                    : Arrays.equals(body(a), body(b)) ? Body.IDENTICAL : Body.DIFFERENT;
            rows.add(new Row(step.id(), step.name(), status(a), status(b), a == null ? -1 : a.length,
                    b == null ? -1 : b.length, body));
        }
        return List.copyOf(rows);
    }

    /** Bytes after the first blank line (CRLFCRLF, or LFLF); empty when there is none. */
    static byte[] body(byte[] raw) {
        for (int i = 0; i + 1 < raw.length; i++) {
            if (raw[i] == '\n' && raw[i + 1] == '\n') return Arrays.copyOfRange(raw, i + 2, raw.length);
            if (i + 3 < raw.length && raw[i] == '\r' && raw[i + 1] == '\n' && raw[i + 2] == '\r' && raw[i + 3] == '\n')
                return Arrays.copyOfRange(raw, i + 4, raw.length);
        }
        return new byte[0];
    }

    /** Status code from "HTTP/x y ...", or -1. */
    static int status(byte[] raw) {
        if (raw == null) return -1;
        String line = new String(raw, 0, Math.min(raw.length, 64), StandardCharsets.ISO_8859_1).split("\r?\n", 2)[0];
        String[] parts = line.split(" ", 3);
        try { return parts.length > 1 ? Integer.parseInt(parts[1].strip()) : -1; }
        catch (NumberFormatException e) { return -1; }
    }
}
