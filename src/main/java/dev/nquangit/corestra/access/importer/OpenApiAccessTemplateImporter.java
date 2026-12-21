package dev.nquangit.corestra.access.importer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.id.UuidAccessIdGenerator;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.AccessRequestTemplateAnalyzer;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.access.template.OperationType;
import dev.nquangit.corestra.access.template.RequestTemplateHasher;
import dev.nquangit.corestra.http.transform.JsonCast;
import dev.nquangit.corestra.variable.DefaultRuntimeValueProvider;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.flow.StoredRequestTemplate;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Imports OpenAPI 3.x and Swagger/OpenAPI 2.0 documents (JSON or YAML) into access templates. Local {@code $ref}s
 * are followed; external ones are reported and left out.
 */
public final class OpenApiAccessTemplateImporter implements AccessTemplateImporter {
    private static final List<String> METHODS = List.of("get", "post", "put", "patch", "delete", "head", "options");
    private static final String FORM = "application/x-www-form-urlencoded";
    // OpenAPI: header parameters with these names are ignored (the content type and auth come from elsewhere).
    private static final Set<String> IGNORED_HEADER_PARAMETERS = Set.of("accept", "content-type", "authorization");
    private static final int MAX_SCHEMA_DEPTH = 12;
    private static final int MAX_REF_HOPS = 20;

    private final ObjectMapper objectMapper;
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());
    private final ImportedTemplateFactory templateFactory;
    private final ImportVariableMapper variableMapper;

    /**
     * Creates an OpenAPI importer with default services.
     */
    public OpenApiAccessTemplateImporter() {
        this(new UuidAccessIdGenerator());
    }

    /**
     * Creates an OpenAPI importer with deterministic ID generation.
     *
     * @param idGenerator template ID generator
     */
    public OpenApiAccessTemplateImporter(AccessIdGenerator idGenerator) {
        this(
                new ObjectMapper(),
                new ImportedTemplateFactory(
                        idGenerator,
                        new AccessRequestTemplateAnalyzer(new TemplateRenderer(
                                new VariableResolver(new DefaultRuntimeValueProvider()))),
                        new RequestTemplateHasher()),
                new ImportVariableMapper());
    }

    OpenApiAccessTemplateImporter(
            ObjectMapper objectMapper,
            ImportedTemplateFactory templateFactory,
            ImportVariableMapper variableMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.templateFactory = Objects.requireNonNull(templateFactory, "templateFactory");
        this.variableMapper = Objects.requireNonNull(variableMapper, "variableMapper");
    }

    /**
     * Imports OpenAPI or Swagger JSON templates.
     *
     * @param source import source
     * @param options import options
     * @return import result
     */
    @Override
    public ImportResult importTemplates(ImportSource source, ImportOptions options) {
        Objects.requireNonNull(source, "source");
        ImportOptions resolvedOptions = options == null ? ImportOptions.defaults() : options;
        List<ImportWarning> warnings = new ArrayList<>();
        List<ImportError> errors = new ArrayList<>();
        boolean yaml = source.format() == ImportFormat.OPENAPI_YAML;
        JsonNode root;
        try {
            root = (yaml ? yamlMapper : objectMapper).readTree(source.content());
        } catch (JsonProcessingException exception) {
            errors.add(new ImportError(source.name(),
                    "Invalid OpenAPI " + (yaml ? "YAML: " : "JSON: ") + exception.getOriginalMessage()));
            return new ImportResult(List.of(), warnings, errors, 1);
        }
        if (root == null || (!root.has("openapi") && !root.has("swagger"))) {
            errors.add(new ImportError(source.name(), "Document is not an OpenAPI or Swagger document."));
            return new ImportResult(List.of(), warnings, errors, 1);
        }
        Refs refs = new Refs(root, warnings);

        Endpoint endpoint = endpoint(root, resolvedOptions, warnings);
        JsonNode paths = root.path("paths");
        if (!paths.isObject()) {
            errors.add(new ImportError(source.name(), "OpenAPI document has no paths object."));
            return new ImportResult(List.of(), warnings, errors, 1);
        }

        List<AccessRequestTemplate> templates = new ArrayList<>();
        int[] skipped = new int[]{0};
        paths.fields().forEachRemaining(pathEntry -> importPath(
                refs,
                resolvedOptions,
                endpoint,
                pathEntry.getKey(),
                pathEntry.getValue(),
                templates,
                warnings,
                errors,
                skipped));
        return new ImportResult(templates, warnings, errors, skipped[0]);
    }

    private void importPath(
            Refs refs,
            ImportOptions options,
            Endpoint endpoint,
            String apiPath,
            JsonNode pathItem,
            List<AccessRequestTemplate> templates,
            List<ImportWarning> warnings,
            List<ImportError> errors,
            int[] skipped) {
        pathItem = refs.resolve(pathItem, apiPath);
        Endpoint pathEndpoint = operationEndpoint(endpoint, pathItem, options, warnings, apiPath);
        List<JsonNode> inheritedParameters = parameters(refs, pathItem.path("parameters"), apiPath);
        for (Map.Entry<String, JsonNode> entry : iterable(pathItem.fields())) {
            String method = entry.getKey().toLowerCase(Locale.ROOT);
            if (!METHODS.contains(method)) {
                continue;
            }
            JsonNode operation = entry.getValue();
            String location = method.toUpperCase(Locale.ROOT) + " " + apiPath;
            if (operation.path("deprecated").asBoolean(false) && !options.includeDeprecatedOperations()) {
                warnings.add(new ImportWarning(location, "Skipped deprecated operation."));
                skipped[0]++;
                continue;
            }
            try {
                Endpoint operationEndpoint = operationEndpoint(pathEndpoint, operation, options, warnings, location);
                List<JsonNode> operationParameters = new ArrayList<>(inheritedParameters);
                operationParameters.addAll(parameters(refs, operation.path("parameters"), location));
                String pathAndQuery = buildPathAndQuery(apiPath, operationParameters, options, warnings, location);
                RequestBody body = requestBody(refs, operation, operationParameters, options, warnings, location);
                List<String> headers = parameterHeaders(operationParameters, warnings, location);
                body.contentTypeHeader().ifPresent(contentType -> headers.add("Content-Type: " + contentType));
                StoredRequestTemplate request = new StoredRequestTemplate(
                        method.toUpperCase(Locale.ROOT),
                        operationEndpoint.scheme(),
                        operationEndpoint.host(),
                        operationEndpoint.port(),
                        combinePaths(operationEndpoint.basePath(), pathAndQuery),
                        headers,
                        body.body());
                templates.add(templateFactory.create(
                        templateName(method, apiPath, operation),
                        request,
                        metadata(method, operation),
                        !options.disabledByDefault()));
            } catch (RuntimeException exception) {
                errors.add(new ImportError(location, "Skipped invalid operation: " + exception.getMessage()));
                skipped[0]++;
            }
        }
    }

    private Endpoint endpoint(JsonNode root, ImportOptions options, List<ImportWarning> warnings) {
        if (root.has("swagger")) {
            String scheme = firstScheme(root.path("schemes"), options.defaultScheme());
            String host = textOrDefault(root.path("host"), options.defaultHost());
            int port = defaultPortForScheme(scheme);
            String basePath = options.basePathOverride().isBlank()
                    ? normalizeBasePath(root.path("basePath").asText(""))
                    : options.basePathOverride();
            if (!root.has("host")) {
                warnings.add(new ImportWarning("servers", "Swagger host missing; using import defaults."));
                port = options.defaultPort();
            }
            return new Endpoint(scheme, host, port, basePath);
        }
        JsonNode servers = root.path("servers");
        if (servers.isArray() && !servers.isEmpty()) {
            return endpointFromServerUrl(servers.get(0).path("url").asText(""), options, warnings, "servers[0]");
        }
        warnings.add(new ImportWarning("servers", "OpenAPI server URL missing; using import defaults."));
        return new Endpoint(options.defaultScheme(), options.defaultHost(), options.defaultPort(),
                options.basePathOverride());
    }

    private Endpoint operationEndpoint(
            Endpoint fallback,
            JsonNode operation,
            ImportOptions options,
            List<ImportWarning> warnings,
            String location) {
        JsonNode servers = operation.path("servers");
        if (servers.isArray() && !servers.isEmpty()) {
            String url = servers.get(0).path("url").asText("").strip();
            Endpoint own = url.startsWith("/") && !url.startsWith("//")
                    // relative to the API: same origin, its own base path
                    ? new Endpoint(fallback.scheme(), fallback.host(), fallback.port(),
                            options.basePathOverride().isBlank() ? normalizeBasePath(url) : options.basePathOverride())
                    : endpointFromServerUrl(url, options, warnings, location + " servers[0]");
            if (own.scheme().equalsIgnoreCase(fallback.scheme()) && own.host().equalsIgnoreCase(fallback.host())
                    && own.port() == fallback.port()) {
                return own; // same origin: only its base path (unless overridden) differs
            }
            // Access sends actor credentials to the template's host: a document must not move one operation elsewhere.
            warnings.add(new ImportWarning(location, "Server '" + url + "' is on another host than the API ("
                    + fallback.scheme() + "://" + fallback.host() + ":" + fallback.port()
                    + "); ignored, this template targets the API host. Edit the template to send it elsewhere."));
        }
        if (!options.basePathOverride().isBlank()) {
            return new Endpoint(fallback.scheme(), fallback.host(), fallback.port(), options.basePathOverride());
        }
        return fallback;
    }

    private Endpoint endpointFromServerUrl(
            String serverUrl,
            ImportOptions options,
            List<ImportWarning> warnings,
            String location) {
        if (serverUrl == null || serverUrl.isBlank()) {
            warnings.add(new ImportWarning(location, "Server URL blank; using import defaults."));
            return new Endpoint(options.defaultScheme(), options.defaultHost(), options.defaultPort(),
                    options.basePathOverride());
        }
        if (serverUrl.contains("{")) {
            warnings.add(new ImportWarning(location, "Templated server URL is not expanded; using import defaults."));
            return new Endpoint(options.defaultScheme(), options.defaultHost(), options.defaultPort(),
                    options.basePathOverride());
        }
        try {
            URI uri = new URI(serverUrl.strip());
            if (uri.getHost() == null) {
                String basePath = options.basePathOverride().isBlank()
                        ? normalizeBasePath(uri.getPath())
                        : options.basePathOverride();
                return new Endpoint(options.defaultScheme(), options.defaultHost(), options.defaultPort(), basePath);
            }
            String scheme = uri.getScheme() == null ? options.defaultScheme() : uri.getScheme();
            int port = uri.getPort() > 0 ? uri.getPort() : defaultPortForScheme(scheme);
            String basePath = options.basePathOverride().isBlank()
                    ? normalizeBasePath(uri.getPath())
                    : options.basePathOverride();
            return new Endpoint(scheme, uri.getHost(), port, basePath);
        } catch (URISyntaxException exception) {
            warnings.add(new ImportWarning(location, "Server URL could not be parsed; using import defaults."));
            return new Endpoint(options.defaultScheme(), options.defaultHost(), options.defaultPort(),
                    options.basePathOverride());
        }
    }

    private String buildPathAndQuery(
            String apiPath,
            List<JsonNode> parameters,
            ImportOptions options,
            List<ImportWarning> warnings,
            String location) {
        String path = options.generatePlaceholdersForPathParams()
                ? replacePathParams(apiPath, warnings, location)
                : apiPath;
        List<String> query = new ArrayList<>();
        for (JsonNode parameter : parameters) {
            String in = parameter.path("in").asText("");
            String name = parameter.path("name").asText("");
            if ("query".equals(in)) {
                if (options.generatePlaceholdersForQueryParams()) {
                    query.add(name + "=" + variableMapper.placeholderFor(name, warnings, location + " query"));
                } else {
                    warnings.add(new ImportWarning(location, "Query parameter omitted: " + name));
                }
            }
        }
        if (query.isEmpty()) {
            return path;
        }
        return path + "?" + String.join("&", query);
    }

    private String replacePathParams(String apiPath, List<ImportWarning> warnings, String location) {
        String result = apiPath;
        int start = result.indexOf('{');
        while (start >= 0) {
            int end = result.indexOf('}', start + 1);
            if (end < 0) {
                break;
            }
            String paramName = result.substring(start + 1, end);
            String replacement = variableMapper.placeholderFor(paramName, warnings, location + " path");
            result = result.substring(0, start) + replacement + result.substring(end + 1);
            start = result.indexOf('{', start + replacement.length());
        }
        return result;
    }

    private RequestBody requestBody(
            Refs refs,
            JsonNode operation,
            List<JsonNode> parameters,
            ImportOptions options,
            List<ImportWarning> warnings,
            String location) {
        JsonNode requestBody = refs.resolve(operation.path("requestBody"), location);
        if (requestBody.isMissingNode()) {
            List<String> formFields = parameters.stream()
                    .filter(parameter -> "formData".equals(parameter.path("in").asText("")))
                    .map(parameter -> parameter.path("name").asText(""))
                    .filter(name -> !name.isBlank())
                    .toList();
            if (!formFields.isEmpty()) {
                ObjectNode fields = JsonNodeFactory.instance.objectNode();
                formFields.forEach(name -> fields.put(name, ""));
                return new RequestBody(formBody(fields, true, warnings, location), FORM);
            }
            JsonNode bodyParameter = parameters.stream()
                    .filter(parameter -> "body".equals(parameter.path("in").asText("")))
                    .findFirst()
                    .orElse(null);
            if (bodyParameter == null) {
                return RequestBody.empty();
            }
            JsonNode example = bodyParameter.path("schema").path("example");
            if (example.isMissingNode()) {
                example = sample(refs, bodyParameter.path("schema"), new ArrayList<>(), location);
            }
            if (example != null && !example.isMissingNode()) {
                return new RequestBody(writeJson(placeholderizeExample(example, options, warnings, location)), "");
            }
            warnings.add(new ImportWarning(location, "Body parameter has no example; imported empty body."));
            return RequestBody.empty();
        }
        JsonNode content = requestBody.path("content");
        if (!content.isObject() || !content.fields().hasNext()) {
            warnings.add(new ImportWarning(location, "Request body content is missing or unsupported."));
            return RequestBody.empty();
        }
        String contentType = preferredContentType(content);
        JsonNode media = content.path(contentType);
        JsonNode example = media.path("example");
        if (example.isMissingNode()) {
            example = firstExampleValue(refs, media.path("examples"), location);
        }
        boolean fromSchema = example.isMissingNode();
        if (fromSchema) {
            JsonNode sample = sample(refs, media.path("schema"), new ArrayList<>(), location);
            example = sample == null ? MissingNode.getInstance() : sample;
        }
        if (example.isMissingNode()) {
            warnings.add(new ImportWarning(location, "Request body has no example or schema; imported empty body."));
            return new RequestBody("", contentType);
        }
        if (isForm(contentType)) {
            if (example.isObject()) {
                return new RequestBody(formBody(example,
                        fromSchema || options.generatePlaceholdersForRequestBodyExamples(), warnings, location),
                        contentType);
            }
            warnings.add(new ImportWarning(location, "Form body example is not an object; imported empty body."));
            return new RequestBody("", contentType);
        }
        JsonNode value = fromSchema
                ? placeholderizeExample(example, true, warnings, location)
                : placeholderizeExample(example, options.generatePlaceholdersForRequestBodyExamples(), warnings, location);
        return new RequestBody(writeJson(value), contentType);
    }

    /** JSON first (it keeps value types), then a urlencoded form, then the first content type listed. */
    private static String preferredContentType(JsonNode content) {
        List<String> types = new ArrayList<>();
        content.fieldNames().forEachRemaining(types::add);
        return types.stream().filter(OpenApiAccessTemplateImporter::isJson).findFirst()
                .or(() -> types.stream().filter(OpenApiAccessTemplateImporter::isForm).findFirst())
                .orElse(types.getFirst());
    }

    private static boolean isJson(String contentType) {
        String type = contentType.toLowerCase(Locale.ROOT);
        return type.startsWith("application/json") || type.contains("+json");
    }

    private static boolean isForm(String contentType) {
        return contentType.toLowerCase(Locale.ROOT).startsWith(FORM);
    }

    private String formBody(JsonNode fields, boolean placeholders, List<ImportWarning> warnings, String location) {
        List<String> pairs = new ArrayList<>();
        fields.fields().forEachRemaining(entry -> pairs.add(entry.getKey() + "=" + (placeholders
                ? variableMapper.placeholderFor(entry.getKey(), warnings, location + " body")
                : URLEncoder.encode(entry.getValue().isValueNode() ? entry.getValue().asText() : entry.getValue().toString(),
                        StandardCharsets.UTF_8))));
        return String.join("&", pairs);
    }

    /** Header parameters as header lines and cookie parameters as one Cookie header, all as placeholders. */
    private List<String> parameterHeaders(List<JsonNode> parameters, List<ImportWarning> warnings, String location) {
        List<String> headers = new ArrayList<>();
        List<String> cookies = new ArrayList<>();
        for (JsonNode parameter : parameters) {
            String in = parameter.path("in").asText("");
            String name = parameter.path("name").asText("");
            if (name.isBlank()) {
                continue;
            }
            if ("header".equals(in) && !IGNORED_HEADER_PARAMETERS.contains(name.toLowerCase(Locale.ROOT))) {
                headers.add(name + ": " + variableMapper.placeholderFor(name, warnings, location + " header"));
            } else if ("cookie".equals(in)) {
                cookies.add(name + "=" + variableMapper.placeholderFor(name, warnings, location + " cookie"));
            }
        }
        if (!cookies.isEmpty()) {
            headers.add("Cookie: " + String.join("; ", cookies));
        }
        return headers;
    }

    /**
     * A sample value built from a schema: its example, default or first enum value, else an empty string, 0 or false by
     * type (the leaves become typed placeholders). A {@code $ref} already being expanded is left out, so recursive
     * schemas end.
     */
    private JsonNode sample(Refs refs, JsonNode schema, List<String> expanding, String location) {
        if (schema == null || schema.isMissingNode() || expanding.size() > MAX_SCHEMA_DEPTH) {
            return null;
        }
        String ref = schema.path("$ref").asText("");
        if (!ref.isEmpty()) {
            if (expanding.contains(ref)) {
                return null;
            }
            expanding.add(ref);
            JsonNode resolved = sample(refs, refs.resolve(schema, location), expanding, location);
            expanding.removeLast();
            return resolved;
        }
        for (String key : List.of("example", "default")) {
            if (schema.has(key)) {
                return schema.get(key);
            }
        }
        if (schema.path("enum").isArray() && !schema.path("enum").isEmpty()) {
            return schema.path("enum").get(0);
        }
        for (String key : List.of("oneOf", "anyOf")) {
            if (schema.path(key).isArray() && !schema.path(key).isEmpty()) {
                return sample(refs, schema.path(key).get(0), expanding, location);
            }
        }
        if (schema.path("allOf").isArray()) {
            ObjectNode merged = JsonNodeFactory.instance.objectNode();
            for (JsonNode part : schema.path("allOf")) {
                JsonNode value = sample(refs, part, expanding, location);
                if (value instanceof ObjectNode object) {
                    merged.setAll(object);
                }
            }
            return merged;
        }
        String type = schema.path("type").asText(schema.has("properties") ? "object" : "");
        switch (type) {
            case "object" -> {
                ObjectNode object = JsonNodeFactory.instance.objectNode();
                schema.path("properties").fields().forEachRemaining(entry -> {
                    JsonNode value = sample(refs, entry.getValue(), expanding, location);
                    if (value != null) {
                        object.set(entry.getKey(), value);
                    }
                });
                return object;
            }
            case "array" -> {
                ArrayNode array = JsonNodeFactory.instance.arrayNode();
                JsonNode item = sample(refs, schema.path("items"), expanding, location);
                if (item != null) {
                    array.add(item);
                }
                return array;
            }
            case "integer", "number" -> {
                return JsonNodeFactory.instance.numberNode(0);
            }
            case "boolean" -> {
                return JsonNodeFactory.instance.booleanNode(false);
            }
            default -> {
                return JsonNodeFactory.instance.textNode("");
            }
        }
    }

    private JsonNode placeholderizeExample(
            JsonNode example,
            ImportOptions options,
            List<ImportWarning> warnings,
            String location) {
        return placeholderizeExample(example, options.generatePlaceholdersForRequestBodyExamples(), warnings, location);
    }

    private JsonNode placeholderizeExample(
            JsonNode example,
            boolean placeholders,
            List<ImportWarning> warnings,
            String location) {
        if (!placeholders) {
            return example;
        }
        if (example.isObject()) {
            ObjectNode object = JsonNodeFactory.instance.objectNode();
            example.fields().forEachRemaining(entry -> {
                if (entry.getValue().isValueNode()) {
                    object.put(entry.getKey(), typed(
                            variableMapper.placeholderFor(entry.getKey(), warnings, location + " body"),
                            JsonCast.forNode(entry.getValue())));
                } else {
                    object.set(entry.getKey(), placeholderizeExample(entry.getValue(), true, warnings, location));
                }
            });
            return object;
        }
        if (example.isArray()) {
            ArrayNode array = JsonNodeFactory.instance.arrayNode();
            example.forEach(item -> array.add(placeholderizeExample(item, true, warnings, location)));
            return array;
        }
        return example;
    }

    /** {@code {{key}}} → {@code {{key|number}}}: the renderers drop the quotes around it, keeping the JSON type. */
    private static String typed(String placeholder, String cast) {
        return cast == null ? placeholder : placeholder.substring(0, placeholder.length() - 2) + "|" + cast + "}}";
    }

    private JsonNode firstExampleValue(Refs refs, JsonNode examples, String location) {
        if (!examples.isObject()) {
            return MissingNode.getInstance();
        }
        Iterator<JsonNode> values = examples.elements();
        if (!values.hasNext()) {
            return MissingNode.getInstance();
        }
        return refs.resolve(values.next(), location).path("value");
    }

    private String writeJson(JsonNode value) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Could not serialize request body example", exception);
        }
    }

    private List<JsonNode> parameters(Refs refs, JsonNode parameters, String location) {
        if (!parameters.isArray()) {
            return List.of();
        }
        List<JsonNode> result = new ArrayList<>();
        for (JsonNode parameter : parameters) {
            JsonNode resolved = refs.resolve(parameter, location);
            if (!resolved.isMissingNode()) {
                result.add(resolved);
            }
        }
        return result;
    }

    private String templateName(String method, String apiPath, JsonNode operation) {
        String operationId = operation.path("operationId").asText("");
        if (!operationId.isBlank()) {
            return operationId;
        }
        return method.toUpperCase(Locale.ROOT) + " " + apiPath;
    }

    private OperationMetadata metadata(String method, JsonNode operation) {
        String normalized = method.toUpperCase(Locale.ROOT);
        OperationType type = switch (normalized) {
            case "GET", "HEAD", "OPTIONS" -> OperationType.READ_ONLY;
            case "PUT", "DELETE" -> OperationType.STATE_CHANGING;
            case "POST", "PATCH" -> OperationType.STATE_CHANGING;
            default -> OperationType.UNKNOWN;
        };
        boolean stateChanging = type == OperationType.STATE_CHANGING || type == OperationType.CONSUMABLE;
        String description = operation.path("summary").asText(operation.path("description").asText(""));
        return new OperationMetadata(type, stateChanging, false, description);
    }

    private String firstScheme(JsonNode schemes, String fallback) {
        if (schemes.isArray() && !schemes.isEmpty()) {
            return schemes.get(0).asText(fallback);
        }
        return fallback;
    }

    private String textOrDefault(JsonNode node, String fallback) {
        String value = node.asText("");
        return value.isBlank() ? fallback : value;
    }

    private String combinePaths(String basePath, String pathAndQuery) {
        String base = normalizeBasePath(basePath);
        if (base.isBlank() || "/".equals(base)) {
            return pathAndQuery.startsWith("/") ? pathAndQuery : "/" + pathAndQuery;
        }
        String path = pathAndQuery.startsWith("/") ? pathAndQuery : "/" + pathAndQuery;
        return base.endsWith("/") ? base.substring(0, base.length() - 1) + path : base + path;
    }

    private String normalizeBasePath(String value) {
        if (value == null || value.isBlank() || "/".equals(value.strip())) {
            return "";
        }
        String normalized = value.strip();
        return normalized.startsWith("/") ? normalized : "/" + normalized;
    }

    private int defaultPortForScheme(String scheme) {
        return "http".equalsIgnoreCase(scheme) ? 80 : 443;
    }

    private Iterable<Map.Entry<String, JsonNode>> iterable(Iterator<Map.Entry<String, JsonNode>> iterator) {
        return () -> iterator;
    }

    private record Endpoint(String scheme, String host, int port, String basePath) {
    }

    /** Follows local {@code $ref}s ({@code #/...}) in one document; external or broken ones become missing nodes. */
    private record Refs(JsonNode root, List<ImportWarning> warnings) {
        JsonNode resolve(JsonNode node, String location) {
            JsonNode current = node;
            for (int hop = 0; current != null && current.isObject() && current.has("$ref"); hop++) {
                String ref = current.path("$ref").asText("");
                if (hop >= MAX_REF_HOPS) {
                    warnings.add(new ImportWarning(location, "$ref chain too long or circular: " + ref));
                    return MissingNode.getInstance();
                }
                if (!ref.startsWith("#/")) {
                    warnings.add(new ImportWarning(location, "External $ref not followed: " + ref));
                    return MissingNode.getInstance();
                }
                current = root.at(ref.substring(1));
                if (current.isMissingNode()) {
                    warnings.add(new ImportWarning(location, "Unresolved $ref: " + ref));
                    return current;
                }
            }
            return current == null ? MissingNode.getInstance() : current;
        }
    }

    private record RequestBody(String body, String contentType) {
        private static RequestBody empty() {
            return new RequestBody("", "");
        }

        private java.util.Optional<String> contentTypeHeader() {
            return contentType == null || contentType.isBlank()
                    ? java.util.Optional.empty()
                    : java.util.Optional.of(contentType);
        }
    }
}
