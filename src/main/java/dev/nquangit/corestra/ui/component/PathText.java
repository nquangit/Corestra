package dev.nquangit.corestra.ui.component;

import java.awt.FontMetrics;

/** Cuts a path or host in the middle, because the end tells two requests apart. */
public final class PathText {
    private PathText() {
    }

    /** "/api/v2…/88214/vouchers": two thirds of the room go to the end. */
    public static String middle(FontMetrics metrics, String text, int width) {
        if (metrics.stringWidth(text) <= width) return text;
        int room = width - metrics.stringWidth("…");
        int from = text.length();
        int to = 0;
        while (from > 0 && metrics.stringWidth(text.substring(from - 1)) <= room * 2 / 3) from--;
        while (to < from && metrics.stringWidth(text.substring(0, to + 1)) + metrics.stringWidth(text.substring(from)) <= room) to++;
        return text.substring(0, to) + "…" + text.substring(from);
    }
}
