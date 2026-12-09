package dev.nquangit.corestra.manual;

import java.util.Objects;

/** The tester's own judgement of one step, stored per project by {@link ManualMarkStore}; Corestra never sets it. */
@com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
public record ManualMark(Kind kind, String note) {
    /** Mark choices shown in the Compare table. */
    public enum Kind {
        NONE("—"), VULNERABLE("Vulnerable"), OK("OK"), NOTE("Note");

        private final String label;

        Kind(String label) { this.label = label; }

        @Override
        public String toString() { return label; }
    }

    public static final ManualMark NONE = new ManualMark(Kind.NONE, "");

    public ManualMark {
        kind = Objects.requireNonNullElse(kind, Kind.NONE);
        note = note == null ? "" : note.strip();
    }

    /** True when neither a mark nor a note was given. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isEmpty() { return kind == Kind.NONE && note.isEmpty(); }

    /** Short text for a row name, e.g. "Vulnerable: reads other user's order"; empty when unmarked. */
    public String label() {
        if (isEmpty()) return "";
        String text = kind == Kind.NONE ? note : note.isEmpty() ? kind.toString() : kind + ": " + note;
        return text.length() > 80 ? text.substring(0, 79) + "…" : text;
    }
}
