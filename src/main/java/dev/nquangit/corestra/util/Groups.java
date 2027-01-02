package dev.nquangit.corestra.util;

import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/** Headings of lists and popups that show users under their group (company). */
public final class Groups {
    /** Heading over who is in no group, only where groups exist. */
    public static final String NONE = "No group";

    private Groups() { }

    /** Whether anyone is in a group; without one the lists stay as they are. */
    public static <T> boolean used(List<T> items, Function<T, String> group) {
        return items.stream().anyMatch(item -> !group.apply(item).isEmpty());
    }

    /** {@code items} by group name, who is in none last; the order inside a group stays. */
    public static <T> List<T> ordered(List<T> items, Function<T, String> group) {
        return items.stream().sorted(Comparator.comparing((T item) -> group.apply(item).isEmpty())
                .thenComparing(group, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    /** {@code label} ("maker · ACME Corp #2") as it stands below the heading of its {@code group}: "maker #2". */
    public static String below(String name, String group, String label) {
        String full = name + " · " + group;
        return label.startsWith(full) ? name + label.substring(full.length()) : label;
    }

    public static String heading(String group) {
        return group.isEmpty() ? NONE : group;
    }
}
