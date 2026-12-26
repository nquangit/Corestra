package dev.nquangit.corestra.ui.manual;

import dev.nquangit.corestra.manual.ManualRunProgress;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.Icon;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.List;
import java.util.function.Supplier;

/** Last-run dot of a manual flow tab: the most severe state across its actors, read when painted. */
final class FlowStatusDot implements Icon {
    private static final int SIZE = 8;
    /** Last-run state per actor lane, in lane order; null/empty or null entries = not run. */
    private final Supplier<List<ManualRunProgress.State>> states;

    FlowStatusDot(Supplier<List<ManualRunProgress.State>> states) { this.states = states; }

    @Override public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(color(mostSevere(states.get())));
        g2.fillOval(x, y, SIZE, SIZE);
        g2.dispose();
    }
    @Override public int getIconWidth() { return SIZE; }
    @Override public int getIconHeight() { return SIZE; }

    /** "Not run", "Last run: Completed" or, with two or more actors, every actor's state. */
    static String tooltip(List<ManualRunProgress.State> states) {
        if (states == null || states.isEmpty()) return "Not run";
        List<String> labels = states.stream().map(s -> s == null ? "Not run" : s.label()).toList();
        return states.size() > 1 ? "Last run per actor: " + String.join(" · ", labels)
                : states.getFirst() == null ? "Not run" : "Last run: " + labels.getFirst();
    }

    /** Failed, then running, then completed; null when nothing ran. */
    static ManualRunProgress.State mostSevere(List<ManualRunProgress.State> states) {
        if (states == null) return null;
        for (var state : List.of(ManualRunProgress.State.FAILED, ManualRunProgress.State.RUNNING, ManualRunProgress.State.COMPLETED))
            if (states.contains(state)) return state;
        return null;
    }

    static Color color(ManualRunProgress.State state) {
        Color color = state == null ? null : switch (state) {
            case COMPLETED -> UiPalette.Tone.OK.foreground();
            case FAILED -> UiPalette.Tone.BAD.foreground();
            case RUNNING -> UiPalette.Tone.WARN.foreground();
            default -> null;
        };
        return color != null ? color : UiPalette.disabled();
    }
}
