package dev.nquangit.corestra.access.race;

/**
 * How the workers of one race iteration are put on the wire.
 */
public enum RaceSendMode {
    /**
     * One parallel batch through Burp ({@code http().sendRequests}): the single-packet attack on HTTP/2,
     * a parallel send on HTTP/1 (synchronisation there is Burp's, undocumented in Montoya). Used when every request goes to the same host and the start
     * is synchronized; otherwise the race falls back to {@link #THREADS} and says why.
     */
    SINGLE_PACKET,

    /** One thread per worker released together by a start gate (latch), each sending on its own. */
    THREADS
}
