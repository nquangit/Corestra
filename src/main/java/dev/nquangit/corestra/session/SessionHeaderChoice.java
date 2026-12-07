package dev.nquangit.corestra.session;

/** A request header that routes a request to a session: {@code label} is shown, never an id. */
public record SessionHeaderChoice(String label, String header, String value) {
    /** Menu text: the label plus the header line it inserts. */
    public String displayText() {
        return label + "  (" + header + ": " + value + ")";
    }
}
