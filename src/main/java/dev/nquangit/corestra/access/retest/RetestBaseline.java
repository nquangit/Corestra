package dev.nquangit.corestra.access.retest;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Objects;

/** A named snapshot of matrix results that a later Retest is compared with. Never edited once saved. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RetestBaseline(String id, String name, long createdAtEpochMillis, List<RetestEntry> entries) {
    public RetestBaseline {
        id = Objects.requireNonNullElse(id, "");
        name = Objects.requireNonNullElse(name, "");
        entries = entries == null ? List.of() : List.copyOf(entries);
    }
}
