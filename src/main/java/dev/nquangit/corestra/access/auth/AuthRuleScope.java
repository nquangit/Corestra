package dev.nquangit.corestra.access.auth;

/** Which responses a failure rule judges. */
public enum AuthRuleScope {
    /** Both the auth flow's response and target / live responses (the behaviour before this option existed). */
    ANY,
    /** Only the response of the login / refresh / validate flow. */
    AUTH_FLOW,
    /** Only target responses (Access runs, Session Handler live traffic). */
    TARGET
}
