package dev.nquangit.corestra.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.nquangit.corestra.flow.StoredRequestTemplate;

import java.util.List;
import java.util.Objects;

/**
 * An Auth Provider's "who am I" request: sent as an actor (provider injection + its Auth State, {@code {{auth.*}}} and
 * {@code {{credentials.*}}} rendered) to prove the session works. The Access pre-run actor check uses it instead of the
 * validate flow.
 *
 * @param request      the request ({@code {{placeholders}}} allowed)
 * @param successRules the response is good when any rule (or AND group) matches; empty = any 2xx status
 */
public record AuthWhoami(@JsonProperty("request") StoredRequestTemplate request,
                         @JsonProperty("successRules") List<AuthSuccessRule> successRules) {
    public AuthWhoami {
        Objects.requireNonNull(request, "request");
        successRules = successRules == null ? List.of() : List.copyOf(successRules);
    }
}
