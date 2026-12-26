package dev.nquangit.corestra.ui.component;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import java.util.Comparator;
import java.util.List;

/**
 * Context-menu groups, in menu order: items are sorted by group and groups are split by separators. All items use the normal
 * menu text; only Delete is red. No group titles.
 */
public enum MenuGroup {
    /** Add…, Duplicate. */
    CREATE,
    /** Edit, Rename, Enable/Disable, Move, Send mode. */
    EDIT,
    /** Copy placeholder/value, copy/paste rules. */
    CLIPBOARD,
    /** Run, Run to here, breakpoints, send with session. */
    RUN,
    /** Suggest…, Auto-extract…, Analyze & apply, Convert/Promote to Access. */
    SUGGEST,
    /** Remove, Delete…, Clear all…, Clear breakpoints. */
    DELETE;

    /** One menu item and its group. */
    public record Entry(MenuGroup group, JMenuItem item) {
    }

    /** Marks {@code item} as this group's (Delete: red text); returns it. */
    public <T extends JMenuItem> T style(T item) {
        if (this == DELETE) item.setForeground(UiPalette.Tone.BAD.foreground());
        item.putClientProperty(MenuGroup.class, this);
        return item;
    }

    /** Builds a popup: entries sorted by group (stable within a group), styled, with a separator between groups. */
    public static JPopupMenu popup(List<Entry> entries) {
        JPopupMenu menu = new JPopupMenu();
        MenuGroup previous = null;
        for (Entry entry : entries.stream().sorted(Comparator.comparing(Entry::group)).toList()) {
            if (previous != null && previous != entry.group()) menu.addSeparator();
            previous = entry.group();
            menu.add(entry.group().style(entry.item()));
        }
        return menu;
    }

    /** The group {@link #style} gave {@code item}, or null. */
    public static MenuGroup of(JMenuItem item) {
        return item.getClientProperty(MenuGroup.class) instanceof MenuGroup group ? group : null;
    }
}
