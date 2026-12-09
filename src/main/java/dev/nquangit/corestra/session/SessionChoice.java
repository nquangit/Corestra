package dev.nquangit.corestra.session;

/** An existing session choice; contains display metadata only, never tokens or credentials. */
public record SessionChoice(
        String profileId,
        String label,
        long expiresAtEpochMillis,
        String note,
        boolean selectable) {
    /** Creates a usable choice without a status note. */
    public SessionChoice(String profileId, String label, long expiresAtEpochMillis) {
        this(profileId, label, expiresAtEpochMillis, "", true);
    }

    /** Keeps status text non-null for Swing renderers. */
    public SessionChoice {
        note = note == null ? "" : note;
    }

    /** Displays an unambiguous operator-facing session name. */
    @Override public String toString() { return label; }
}
