package dev.nquangit.corestra.session;

/** Where a Session Handler profile gets its authentication from. New values are appended. */
public enum SessionAuthSource {
    /** The profile's own auth flow, state and local rules. */
    STANDALONE,
    /** A shared Auth Profile; with no Auth Profile chosen the profile is an idle slot that does nothing until bound. */
    LINKED
}
