package dev.nquangit.corestra.ui.access;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.nquangit.corestra.persistence.StoredJson;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * The stored record an open form was filled from. A save puts only the fields the user changed on top of the record
 * as stored now, so a login, an import or a list action that ran meanwhile is not undone. EDT only.
 */
final class RecordBase<T> {
    /** Not saved: only the user can decide. {@link #anyway} is the button that saves after all. */
    static final class ChangedElsewhere extends RuntimeException {
        final String anyway;

        ChangedElsewhere(String message, String anyway) {
            super(message);
            this.anyway = anyway;
        }
    }

    private static final ObjectMapper JSON = StoredJson.mapper("Record drawer");

    private final String kind;
    private final Class<T> type;
    private final Function<T, Optional<T>> reader;
    private T stored;
    private T loaded;
    private boolean merging;
    private boolean outdated;

    /**
     * @param reader reads a record as stored now
     * @param stored the record the form was filled from, null for a new one
     * @param loaded what the untouched form describes, null when that is invalid
     */
    RecordBase(String kind, Class<T> type, Function<T, Optional<T>> reader, T stored, T loaded) {
        this.kind = kind;
        this.type = type;
        this.reader = reader;
        this.stored = stored;
        this.loaded = loaded;
    }

    T stored() {
        return stored;
    }

    T loaded() {
        return loaded;
    }

    boolean deleted() {
        return stored != null && reader.apply(stored).isEmpty();
    }

    /** The form no longer shows what is stored. */
    boolean changed() {
        return stored != null && (outdated || !reader.apply(stored).equals(Optional.of(stored)));
    }

    /** {@code Auth Profile "Alice"}. */
    String title() {
        return kind + " \"" + JSON.valueToTree(stored).path("name").asText() + "\"";
    }

    /**
     * What to store for the form's record {@code mine}.
     *
     * @param anyway the user already answered {@link ChangedElsewhere}: their values win, a deleted record is new
     */
    T merge(T mine, boolean anyway) {
        merging = false;
        if (stored == null) return mine;
        T now = reader.apply(stored).orElse(null);
        if (now == null) {
            if (anyway) return mine;
            throw new ChangedElsewhere(title() + " was deleted while it was open here.", "Save as new");
        }
        ObjectNode result = JSON.valueToTree(now);
        JsonNode before = JSON.valueToTree(stored);
        JsonNode shown = loaded == null ? before : JSON.valueToTree(loaded);
        JsonNode edited = JSON.valueToTree(mine);
        Set<String> fields = new LinkedHashSet<>();
        edited.fieldNames().forEachRemaining(fields::add);
        shown.fieldNames().forEachRemaining(fields::add); // default values may be left out of the JSON
        List<String> both = new ArrayList<>();
        for (String field : fields) {
            JsonNode value = edited.get(field);
            if (Objects.equals(value, shown.get(field))) continue;
            JsonNode current = result.get(field);
            if (!Objects.equals(current, before.get(field)) && !Objects.equals(current, value)) both.add(label(field));
            if (value == null) result.remove(field);
            else result.set(field, value);
        }
        if (!both.isEmpty() && !anyway) {
            throw new ChangedElsewhere(title() + " was also changed elsewhere: " + String.join(", ", both)
                    + ".\nYour values would replace those; other changes made elsewhere stay.", "Use my values");
        }
        merging = !now.equals(stored);
        return JSON.convertValue(result, type);
    }

    /** After a save: {@code stored} is the record written, {@code loaded} what the form describes now. */
    void saved(T stored, T loaded) {
        this.stored = stored;
        this.loaded = loaded;
        outdated |= merging; // the form does not show the values merged in
        merging = false;
    }

    private static String label(String field) {
        return "state".equals(field) ? "session values"
                : field.replaceAll("Id$", "").replaceAll("([A-Z])", " $1").toLowerCase(Locale.ROOT);
    }
}
