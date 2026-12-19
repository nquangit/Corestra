package dev.nquangit.corestra.watch;

import java.util.List;

/** Detects which account of a multi-account watch sent a live request (null when unknown). */
@FunctionalInterface
public interface WatchTriggering {
    /**
     * @param watch       matched watch
     * @param headerLines the live request's header lines
     * @param messageId   Burp message id, or -1 when the request did not come through Burp's HTTP handlers
     * @return Auth Profile id of the sender, or null
     */
    String account(WatchDefinition watch, List<String> headerLines, int messageId);
}
