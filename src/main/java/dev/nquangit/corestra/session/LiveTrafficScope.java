package dev.nquangit.corestra.session;

/** Scope choices of "Use for live traffic…" on an Auth Profile. */
public enum LiveTrafficScope {
    /** Every request in Burp's target scope. */
    BURP_TARGET_SCOPE,
    /** Requests to the hosts the provider's login flow talks to. */
    LOGIN_FLOW_HOSTS,
    /** Only requests carrying {@code X-Corestra-User: <name>} (the generated default). */
    ACTOR_HEADER
}
