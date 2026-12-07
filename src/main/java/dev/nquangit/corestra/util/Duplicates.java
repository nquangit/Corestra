package dev.nquangit.corestra.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Naming and placement shared by every "Duplicate" row action. */
public final class Duplicates {
    private Duplicates() {
    }

    /** Returns "name (copy)", or "name (copy N)" with the first N that is not already taken. */
    public static String copyName(String name, Collection<String> taken) {
        String base = name == null || name.isBlank() ? "Untitled" : name.strip();
        String candidate = base + " (copy)";
        for (int n = 2; taken.contains(candidate); n++) {
            candidate = base + " (copy " + n + ")";
        }
        return candidate;
    }

    /** Returns a copy of {@code list} with {@code copy} inserted right after {@code index}. */
    public static <T> List<T> insertAfter(List<T> list, int index, T copy) {
        ArrayList<T> updated = new ArrayList<>(list);
        updated.add(Math.min(index + 1, updated.size()), copy);
        return List.copyOf(updated);
    }
}
