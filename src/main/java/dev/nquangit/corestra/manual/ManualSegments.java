package dev.nquangit.corestra.manual;

import dev.nquangit.corestra.flow.FlowStep;

import java.util.*;

/**
 * Splits a manual run range at runtime breakpoints. A breakpoint on step k pauses BEFORE step k, so k starts a new
 * segment. Each segment runs as its own {@link ManualTestRunner} range, which means retry-current/retry-from-start,
 * jumps and other actions act inside one segment only: "retry from start" restarts at the segment's first step and
 * nothing jumps across a segment boundary. Break and fatal failures end the lane (see
 * {@link ManualLaneRunner#runWithBreakpoints}).
 */
public final class ManualSegments {
    private ManualSegments() { }

    /** Inclusive step range; {@code pauseBefore} = a breakpoint sits on {@code first}. */
    public record Segment(int first, int last, boolean pauseBefore) { }

    /**
     * Breakpoints on disabled steps are ignored unless {@code singleStep} (where the range runs regardless of the enabled
     * flag). A leading segment with no runnable step is dropped, so a range never pauses after sending nothing.
     */
    public static List<Segment> split(List<FlowStep> steps, int first, int last, boolean singleStep, Set<String> breakpoints) {
        if (first < 0 || last >= steps.size() || first > last) throw new IllegalArgumentException("Select a valid request range");
        List<Segment> segments = new ArrayList<>();
        int start = first;
        for (int i = first + 1; i <= last; i++) {
            if (!isBreak(steps.get(i), singleStep, breakpoints)) continue;
            segments.add(new Segment(start, i - 1, isBreak(steps.get(start), singleStep, breakpoints)));
            start = i;
        }
        segments.add(new Segment(start, last, isBreak(steps.get(start), singleStep, breakpoints)));
        if (segments.size() > 1 && !runnable(steps, segments.getFirst().first(), segments.getFirst().last(), singleStep)) segments.removeFirst();
        return List.copyOf(segments);
    }

    /** Whether {@code [first,last]} would send at least one request. */
    static boolean runnable(List<FlowStep> steps, int first, int last, boolean singleStep) {
        for (int i = first; i <= last; i++) if (singleStep || steps.get(i).enabled()) return true;
        return false;
    }

    private static boolean isBreak(FlowStep step, boolean singleStep, Set<String> breakpoints) {
        return breakpoints.contains(step.id()) && (singleStep || step.enabled());
    }
}
