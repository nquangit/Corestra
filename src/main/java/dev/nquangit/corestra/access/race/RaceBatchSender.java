package dev.nquangit.corestra.access.race;

import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;

import java.util.List;
import java.util.Optional;

/**
 * Sends the requests of one race iteration together, as one parallel batch.
 */
public interface RaceBatchSender {
    /** @return why a batch cannot be sent right now (e.g. the project sends through the proxy pipeline), or empty */
    Optional<String> unavailableReason();

    /**
     * Sends every request in one batch.
     *
     * @param requests requests of one iteration, all to the same host
     * @return responses in request order; {@code null} where no response came back
     */
    List<HttpResponse> sendAll(List<HttpRequest> requests);
}
