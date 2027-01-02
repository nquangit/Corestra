package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.ui.component.Chevron;
import dev.nquangit.corestra.ui.component.FocusRing;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RowMore;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.util.Groups;

import javax.swing.DefaultListSelectionModel;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.ListModel;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Group (company) headings in lists of Session profiles. Their order is the matching priority, so nothing is sorted: a
 * heading stands above each run of neighbours of one group, and a group may have several.
 */
final class SessionGroups {
    /**
     * One run.
     *
     * @param group   "" = nobody's group
     * @param members everyone of the run, also while it is folded
     * @param split   the group has another run elsewhere in the list
     */
    record Heading(String group, List<SessionProfile> members, boolean folded, boolean split) {
        String title() { return Groups.heading(group); }
        String key() { return SessionGroups.key(group); }

        /** Nothing, so that typing a letter in the list never stops at a heading. */
        @Override public String toString() { return ""; }
    }

    /** How a group is kept among the folded ones; a space = "No group", which no group can be called and a blank line would lose. */
    private static String key(String group) {
        return group.isEmpty() ? " " : group.toLowerCase(Locale.ROOT);
    }

    private final String preference;
    private final Set<String> folded = new LinkedHashSet<>();
    private BiConsumer<String, String> writer = (key, value) -> { };

    /** @param preference key of the folded groups in the user's preferences */
    SessionGroups(String preference) {
        this.preference = preference;
    }

    void usePreferences(Function<String, String> reader, BiConsumer<String, String> writer) {
        folded.clear();
        String stored = reader.apply(preference);
        if (stored != null) stored.lines().forEach(folded::add);
        this.writer = writer;
    }

    /**
     * The rows: headings and profiles. Without any group, and for who stands above the first one (General), no heading.
     *
     * @param keep id of the profile that is open: it stays listed when its group is folded; "" = none
     * @param all  show every group open (a filter is on)
     */
    List<Object> rows(List<SessionProfile> profiles, Function<SessionProfile, String> groupOf, String keep, boolean all) {
        List<Object> rows = new ArrayList<>();
        List<List<SessionProfile>> runs = new ArrayList<>();
        String previous = null;
        for (SessionProfile profile : profiles) {
            String group = groupOf.apply(profile);
            if (!group.equalsIgnoreCase(previous)) runs.add(new ArrayList<>());
            runs.getLast().add(profile);
            previous = group;
        }
        for (List<SessionProfile> run : runs) {
            String group = groupOf.apply(run.getFirst());
            boolean plain = group.isEmpty() && run == runs.getFirst();
            boolean closed = !plain && !all && folded(group);
            if (!plain) rows.add(new Heading(group, List.copyOf(run), closed, !group.isEmpty()
                    && runs.stream().filter(other -> groupOf.apply(other.getFirst()).equalsIgnoreCase(group)).count() > 1));
            run.stream().filter(profile -> !closed || profile.id().equals(keep)).forEach(rows::add);
        }
        return rows;
    }

    boolean folded(String group) {
        return folded.contains(key(group));
    }

    boolean anyFolded() {
        return !folded.isEmpty();
    }

    void fold(String group, boolean fold) {
        if (fold ? folded.add(key(group)) : folded.remove(key(group))) save();
    }

    void foldAll(List<String> groups) {
        folded.clear();
        groups.forEach(group -> folded.add(key(group)));
        save();
    }

    private void save() {
        writer.accept(preference, String.join("\n", folded));
    }

    /** Where a drop before row {@code index} puts a profile, counted in profiles; behind a folded group = behind all of it. */
    static int position(List<?> rows, int index) {
        int position = 0;
        boolean closed = false;
        for (Object row : rows.subList(0, Math.min(index, rows.size()))) {
            if (row instanceof Heading heading) {
                closed = heading.folded();
                if (closed) position += heading.members().size();
            } else if (!closed) position++;
        }
        return position;
    }

    /** What the heading's right click offers; not for a filtered list, where every group stands open. */
    static JPopupMenu menu(Heading heading, Runnable together, Runnable collapseAll, Runnable expandAll) {
        List<MenuGroup.Entry> items = new ArrayList<>();
        if (heading.split()) items.add(item(togetherText(heading.group()), together));
        items.add(item("Collapse all groups", collapseAll));
        items.add(item("Expand all groups", expandAll));
        return MenuGroup.popup(items);
    }

    private static MenuGroup.Entry item(String label, Runnable action) {
        JMenuItem item = new JMenuItem(label);
        item.addActionListener(event -> action.run());
        return new MenuGroup.Entry(MenuGroup.EDIT, item);
    }

    static String togetherText(String group) {
        return "Bring " + dev.nquangit.corestra.ui.component.ChooserPopup.clip(group, 40) + " together…";
    }

    /** Asks, because the order decides which session a request gets; true when it was done. */
    static boolean bringTogether(Component parent, SessionManager sessions, String group) {
        return MessageDialogs.ask(parent, "Move every session of \"" + group + "\" right below its first one?\n"
                        + "The order is the priority: the first enabled profile whose scope matches gets the request.",
                "Bring together", "Bring together", "Keep") && sessions.bringGroupTogether(group);
    }

    /** Selection that walks past headings. */
    static final class Selection extends DefaultListSelectionModel implements RowMore.Headings {
        private final ListModel<?> model;

        Selection(ListModel<?> model) {
            this.model = model;
            setSelectionMode(SINGLE_SELECTION);
        }

        @Override public boolean heading(int index) {
            return model.getElementAt(index) instanceof Heading;
        }

        @Override public void setSelectionInterval(int index0, int index1) {
            int lead = getLeadSelectionIndex();
            int step = lead >= 0 && index1 < lead ? -1 : 1;
            int target = index1;
            while (target >= 0 && target < model.getSize() && heading(target)) target += step;
            if (target < 0 || target >= model.getSize()) { // only headings that way, as End has below a folded last group
                target = index1;
                while (target >= 0 && target < model.getSize() && heading(target)) target -= step;
            }
            if (target >= 0 && target < model.getSize()) super.setSelectionInterval(target, target);
        }

        @Override public void addSelectionInterval(int index0, int index1) {
            setSelectionInterval(index0, index1);
        }
    }

    /** A heading as it is painted, in a list and on its own; the look of the Auth Profiles headings. */
    static class Strip extends JComponent implements dev.nquangit.corestra.ui.component.PaintedHints.Source {
        private final SessionManager sessions;
        private Heading heading;
        private int visibleWidth = Integer.MAX_VALUE;

        Strip(SessionManager sessions) {
            this.sessions = sessions;
        }

        Strip show(Heading heading, Font font, int visibleWidth) {
            this.heading = heading;
            this.visibleWidth = visibleWidth > 0 ? visibleWidth : Integer.MAX_VALUE;
            setFont(font);
            setFocusable(false);
            getAccessibleContext().setAccessibleName(heading.title() + ", " + count() + (heading.folded() ? ", collapsed" : ", expanded"));
            return this;
        }

        Heading heading() { return heading; }

        @Override public javax.accessibility.AccessibleContext getAccessibleContext() { // JComponent itself has none
            if (accessibleContext == null) accessibleContext = new AccessibleJComponent() {
                @Override public javax.accessibility.AccessibleRole getAccessibleRole() {
                    return isFocusable() ? javax.accessibility.AccessibleRole.PUSH_BUTTON : javax.accessibility.AccessibleRole.LABEL;
                }
            };
            return accessibleContext;
        }

        /** What is not written out: a cut name, and what "to check" means. */
        @Override public String hintAt(java.awt.Point point) {
            int attention = heading.folded() ? attention() : 0;
            FontMetrics metrics = getFontMetrics(getFont().deriveFont(Font.BOLD));
            boolean cut = metrics.stringWidth(heading.title()) + metrics.getHeight() * 2 > Math.min(getWidth(), visibleWidth);
            String check = attention == 0 ? null : attention == 1 ? "1 session is expired or has a login problem"
                    : attention + " sessions are expired or have a login problem";
            return !cut ? check : check == null ? heading.title() : heading.title() + " · " + check;
        }

        @Override public String getToolTipText(java.awt.event.MouseEvent event) {
            return dev.nquangit.corestra.ui.component.Tooltips.text(hintAt(event.getPoint()));
        }

        private String count() {
            return heading.members().size() == 1 ? "1 session" : heading.members().size() + " sessions";
        }

        @Override public Dimension getPreferredSize() {
            return new Dimension(1, Math.round(getFontMetrics(getFont()).getHeight() * 1.75f));
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            UiTheme.smoothText(g);
            int width = Math.min(getWidth(), visibleWidth);
            int middle = getHeight() / 2;
            g.setColor(UiPalette.panel());
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setColor(UiPalette.line());
            g.drawLine(0, 0, getWidth(), 0);
            g.drawLine(0, getHeight() - 1, getWidth(), getHeight() - 1);
            Font bold = getFont().deriveFont(Font.BOLD);
            FontMetrics metrics = g.getFontMetrics(bold);
            int fh = metrics.getHeight();
            int pad = Math.max(5, fh / 2);
            int size = Math.max(6, fh / 2);
            setForeground(UiPalette.text());
            new Chevron(heading.folded(), size).paintIcon(this, g, pad, middle - size / 2);
            int x = pad + size + Math.max(5, fh / 3);
            int right = width - pad;
            int baseline = middle - fh / 2 + metrics.getAscent();
            FontMetrics plain = g.getFontMetrics(getFont());
            int attention = heading.folded() ? attention() : 0;
            if (attention > 0) {
                String text = attention + " to check";
                int pill = StatusPill.width(text, plain);
                if (right - pill - pad < x + metrics.stringWidth(heading.title())) { // the name is cut last
                    text = String.valueOf(attention);
                    pill = StatusPill.width(text, plain);
                }
                if (right - pill > x + fh * 4) {
                    g.setFont(getFont());
                    StatusPill.paint(g, text, UiPalette.Tone.WARN, right - pill, middle - (fh + 4) / 2, pill, fh + 4, 1f);
                    right -= pill + pad;
                }
            }
            g.setFont(bold);
            g.setColor(UiPalette.text());
            String title = fit(heading.title(), metrics, right - x);
            g.drawString(title, x, baseline);
            x += metrics.stringWidth(title) + Math.max(6, fh / 3);
            g.setFont(getFont());
            g.setColor(UiPalette.muted());
            if (x + plain.stringWidth(count()) <= right) g.drawString(count(), x, baseline);
            if (isFocusOwner()) FocusRing.paint(g, 0, 0, getWidth(), getHeight(), 6);
            g.dispose();
        }

        /** How many of a folded run would show a red or amber pill. */
        private int attention() {
            long now = System.currentTimeMillis();
            return (int) heading.members().stream().map(profile -> SessionQuickPanel.status(sessions, profile, now).tone())
                    .filter(tone -> tone == UiPalette.Tone.BAD || tone == UiPalette.Tone.WARN).count();
        }

        static String fit(String text, FontMetrics metrics, int width) {
            if (metrics.stringWidth(text) <= width) return text;
            int end = text.length();
            while (end > 0 && metrics.stringWidth(text.substring(0, end) + "…") > width) end--;
            return end == 0 ? "" : text.substring(0, end) + "…";
        }
    }
}
