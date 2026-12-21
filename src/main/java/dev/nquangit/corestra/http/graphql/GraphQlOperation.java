package dev.nquangit.corestra.http.graphql;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * One GraphQL operation found in a request.
 *
 * @param index         position in a batch (0 when not batched)
 * @param type          {@code query}, {@code mutation}, {@code subscription}, or empty for a persisted query sent without text
 * @param name          explicit {@code operationName}, else the selected operation's name; empty = anonymous
 * @param rootFields    root fields of the selected operation (inline fragments and named fragment spreads resolved)
 * @param variableNames variables the operation declares, in order
 * @param variables     the request's {@code variables} object (empty object when absent)
 * @param query         the whole GraphQL document text (empty for a persisted query)
 * @param envelope      the JSON object this operation came from, compact ({@code {"query":…}} for {@code application/graphql})
 * @param batched       whether the body was a JSON array
 */
public record GraphQlOperation(int index, String type, String name, List<Field> rootFields, List<String> variableNames,
                               JsonNode variables, String query, String envelope, boolean batched) {
    public GraphQlOperation {
        type = Objects.requireNonNullElse(type, "");
        name = Objects.requireNonNullElse(name, "");
        rootFields = List.copyOf(rootFields);
        variableNames = List.copyOf(variableNames);
        Objects.requireNonNull(variables, "variables");
        query = Objects.requireNonNullElse(query, "");
        envelope = Objects.requireNonNullElse(envelope, "");
    }

    /**
     * A root field.
     *
     * @param name  field name
     * @param alias alias, empty when none
     * @param start offset of the field (alias included) in {@link #query()}, -1 when it comes from a named fragment
     * @param end   offset just after its arguments/selection set, -1 when it comes from a named fragment
     */
    public record Field(String name, String alias, int start, int end) {
        /** The key the field has in the response: the alias, else the name. */
        public String responseKey() {
            return alias.isEmpty() ? name : alias;
        }
    }

    /** {@code mutation UpdateUser}; anonymous = type + root fields ({@code query user,viewer}); persisted = {@code operation Name}. */
    public String label() {
        if (type.isEmpty()) return ("operation " + name).strip();
        String what = name.isEmpty() ? rootFields.stream().map(Field::name).collect(Collectors.joining(",")) : name;
        return (type + " " + what).strip();
    }
}
