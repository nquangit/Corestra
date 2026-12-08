package dev.nquangit.corestra.http.transform;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Process registry that connects transform consumers to project-scoped persistence. */
public final class TransformGroups {
    // shortcut: process-wide registry because many call sites do new ValueTransformService(); pass groups explicitly if a second project can be open in one JVM
    private static Supplier<List<TransformGroup>> source = List::of;
    private static Consumer<List<TransformGroup>> sink = ignored -> { };

    private TransformGroups() { }

    /** Installs the active project's persistence boundaries. */
    public static synchronized void install(Supplier<List<TransformGroup>> source,
                                            Consumer<List<TransformGroup>> sink) {
        TransformGroups.source = Objects.requireNonNull(source, "source");
        TransformGroups.sink = Objects.requireNonNull(sink, "sink");
    }

    /** Disconnects the active project and restores an empty registry. */
    public static synchronized void reset() {
        source = List::of;
        sink = ignored -> { };
    }

    /** Returns an immutable snapshot of all active project groups. */
    public static List<TransformGroup> all() {
        Supplier<List<TransformGroup>> current;
        synchronized (TransformGroups.class) {
            current = source;
        }
        List<TransformGroup> groups = current.get();
        return groups == null ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(groups));
    }

    /** Validates and persists a replacement group list. */
    public static void save(List<TransformGroup> groups) {
        List<TransformGroup> copy = groups == null ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(groups));
        Set<String> names = new HashSet<>();
        for (TransformGroup group : copy) {
            Objects.requireNonNull(group, "transform group");
            if (!names.add(group.name().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("duplicate transform group name '" + group.name() + "'");
            }
        }
        Consumer<List<TransformGroup>> current;
        synchronized (TransformGroups.class) {
            current = sink;
        }
        current.accept(copy);
    }

    /** Finds a group by case-insensitive name. */
    public static Optional<TransformGroup> find(String name) {
        if (name == null) return Optional.empty();
        String wanted = name.strip();
        return all().stream().filter(group -> group.name().equalsIgnoreCase(wanted)).findFirst();
    }

    /** Returns whether a transform specification is a {@code group:NAME} reference. */
    public static boolean isReference(String specification) {
        if (specification == null) return false;
        String stripped = specification.stripLeading();
        int separator = stripped.indexOf(':');
        return separator >= 0 && stripped.substring(0, separator).equalsIgnoreCase("group");
    }

    /** Extracts and trims the name from a {@code group:NAME} reference. */
    public static String referenceName(String specification) {
        if (!isReference(specification)) {
            throw new IllegalArgumentException("not a transform group reference");
        }
        String stripped = specification.stripLeading();
        return stripped.substring(stripped.indexOf(':') + 1).strip();
    }

    /** Builds a canonical reference for a valid group name. */
    public static String reference(String name) {
        return "group:" + new TransformGroup(name, List.of()).name();
    }
}
