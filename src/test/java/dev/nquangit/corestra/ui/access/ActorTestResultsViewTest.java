package dev.nquangit.corestra.ui.access;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ActorTestResultsViewTest {
    @Test
    void statusAndBodyLengthComeFromTheRawResponse() {
        String raw = "HTTP/1.1 403 Forbidden\r\nContent-Type: text/plain\r\n\r\nnope é";
        assertEquals("403", ActorTestResultsView.statusCode(raw));
        assertEquals("7", ActorTestResultsView.bodyLength(raw)); // UTF-8 bytes
        assertEquals("200", ActorTestResultsView.statusCode("HTTP/2 200\n\n{}"));
        assertEquals("2", ActorTestResultsView.bodyLength("HTTP/2 200\n\n{}"));
        assertEquals("", ActorTestResultsView.statusCode(""));
        assertEquals("", ActorTestResultsView.bodyLength(null));
    }
}
