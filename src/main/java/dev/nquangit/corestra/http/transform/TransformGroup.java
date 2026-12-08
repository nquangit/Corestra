package dev.nquangit.corestra.http.transform;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A named, project-scoped transform chain reusable from other chains. */
public record TransformGroup(
        @JsonProperty("name") String name,
        @JsonProperty("transforms") List<String> transforms) {
    /** Validates the name and stores an immutable copy of the transform chain. */
    public TransformGroup {
        if (name == null || !name.matches("[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("transform group name must match [A-Za-z0-9_.-]+");
        }
        transforms = transforms == null ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(transforms));
    }
}
