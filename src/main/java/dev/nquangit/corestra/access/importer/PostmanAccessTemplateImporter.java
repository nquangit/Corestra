package dev.nquangit.corestra.access.importer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.id.UuidAccessIdGenerator;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.AccessRequestTemplateAnalyzer;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.access.template.OperationType;
import dev.nquangit.corestra.access.template.RequestTemplateHasher;
import dev.nquangit.corestra.variable.DefaultRuntimeValueProvider;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.flow.StoredRequestTemplate;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Imports Postman Collection v2.1 JSON documents into access templates.
 */
public final class PostmanAccessTemplateImporter implements AccessTemplateImporter {
    private static final Pattern VARIABLE = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.-]+)\\s*}}");
    // Postman path variables: a whole segment ":name".
    private static final Pattern PATH_VARIABLE = Pattern.compile("(?<=/):([A-Za-z_][A-Za-z0-9_.-]*)(?=[/?#]|$)");
    private final ObjectMapper objectMapper;
    private final ImportedTemplateFactory templateFactory;
    private final ImportVariableMapper variableMapper;

    /**
     * Creates a Postman importer with default services.
     */
    public PostmanAccessTemplateImporter() {
        this(new UuidAccessIdGenerator());
    }

    /**
     * Creates a Postman importer with deterministic ID generation.
     *
     * @param idGenerator template ID generator
     */
    public PostmanAccessTemplateImporter(AccessIdGenerator idGenerator) {
        this(
                new ObjectMapper(),
                new ImportedTemplateFactory(
                        idGenerator,
                        new AccessRequestTemplateAnalyzer(new TemplateRenderer(
                                new VariableResolver(new DefaultRuntimeValueProvider()))),
                        new RequestTemplateHasher()),
                new ImportVariableMapper());
    }

    PostmanAccessTemplateImporter(
            ObjectMapper objectMapper,
            ImportedTemplateFactory templateFactory,
            ImportVariableMapper variableMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.templateFactory = Objects.requireNonNull(templateFactory, "templateFactory");
        this.variableMapper = Objects.requireNonNull(variableMapper, "variableMapper");
    }

    /**
     * Imports Postman collection JSON templates.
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
        JsonNode root;
        try {
            root = objectMapper.readTree(source.content());
        } catch (JsonProcessingException exception) {
            errors.add(new ImportError(source.name(), "Invalid Postman collection JSON: " + exception.getOriginalMessage()));
            return new ImportResult(List.of(), warnings, errors, 1);
        }
        if (!root.path("item").isArray()) {
            errors.add(new ImportError(source.name(), "Postman collection has no item array."));
            return new ImportResult(List.of(), warnings, errors, 1);
        }
        List<AccessRequestTemplate> templates = new ArrayList<>();
        int[] skipped = new int[]{0};
        warnEvents(root, source.name(), warnings);
        importItems(root.path("item"), "", resolvedOptions, collectionVariables(root), templates, warnings, errors, skipped);
        return new ImportResult(templates, warnings, errors, skipped[0]);
    }

    private void importItems(
            JsonNode items,
            String folder,
            ImportOptions options,
            Map<String, String> variables,
            List<AccessRequestTemplate> templates,
            List<ImportWarning> warnings,
            List<ImportError> errors,
            int[] skipped) {
        if (!items.isArray()) {
            return;
        }
        for (JsonNode item : items) {
            String name = item.path("name").asText("Imported request");
            String location = folder.isBlank() ? name : folder + " / " + name;
            warnEvents(item, location, warnings);
            if (item.path("item").isArray()) {
                importItems(item.path("item"), location, options, variables, templates, warnings, errors, skipped);
                continue;
            }
            JsonNode request = item.path("request");
            if (request.isMissingNode()) {
                warnings.add(new ImportWarning(location, "Skipped item without request."));
                skipped[0]++;
                continue;
            }
            try {
                templates.add(importRequest(location, request, options, variables, warnings));
            } catch (RuntimeException exception) {
                errors.add(new ImportError(location, "Skipped invalid Postman request: " + exception.getMessage()));
                skipped[0]++;
            }
        }
    }

    private AccessRequestTemplate importRequest(
            String name,
            JsonNode request,
            ImportOptions options,
            Map<String, String> variables,
            List<ImportWarning> warnings) {
        if (request.isTextual()) {
            ParsedUrl parsedUrl = parseUrl(request, options, variables, warnings, name);
            StoredRequestTemplate stored = new StoredRequestTemplate(
                    "GET",
                    parsedUrl.scheme(),
                    parsedUrl.host(),
                    parsedUrl.port(),
                    parsedUrl.pathAndQuery(),
                    List.of(),
                    "");
            return templateFactory.create(name, stored, metadata("GET"), !options.disabledByDefault());
        }
        if (!request.path("auth").isMissingNode() && !request.path("auth").isNull()) {
            warnings.add(new ImportWarning(name, "Postman auth helper was not executed or imported."));
        }
        String method = request.path("method").asText("GET").toUpperCase(Locale.ROOT);
        ParsedUrl parsedUrl = parseUrl(request.path("url"), options, variables, warnings, name);
        List<String> headers = headers(request.path("header"), warnings, name);
        Body body = body(request.path("body"), warnings, name);
        if (!body.contentType().isBlank() && headers.stream()
                .noneMatch(header -> header.toLowerCase(Locale.ROOT).startsWith("content-type:"))) {
            headers = new ArrayList<>(headers);
            headers.add("Content-Type: " + body.contentType());
        }
        StoredRequestTemplate stored = new StoredRequestTemplate(
                method,
                parsedUrl.scheme(),
                parsedUrl.host(),
                parsedUrl.port(),
                parsedUrl.pathAndQuery(),
                headers,
                body.value());
        return templateFactory.create(name, stored, metadata(method), !options.disabledByDefault());
    }

    private List<String> headers(JsonNode headers, List<ImportWarning> warnings, String location) {
        if (!headers.isArray()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (JsonNode header : headers) {
            if (header.path("disabled").asBoolean(false)) {
                continue;
            }
            String key = header.path("key").asText("");
            if (key.isBlank()) {
                continue;
            }
            String value = variableMapper.replacePostmanVariables(
                    header.path("value").asText(""),
                    warnings,
                    location + " header " + key);
            result.add(key + ": " + value);
        }
        return List.copyOf(result);
    }

    private Body body(JsonNode body, List<ImportWarning> warnings, String location) {
        if (body.isMissingNode() || body.isNull()) {
            return Body.empty();
        }
        String mode = body.path("mode").asText("");
        if ("raw".equals(mode)) {
            String raw = variableMapper.replacePostmanVariables(body.path("raw").asText(""), warnings, location + " body");
            String contentType = body.path("options").path("raw").path("language").asText("").equalsIgnoreCase("json")
                    ? "application/json"
                    : "";
            return new Body(raw, contentType);
        }
        if ("urlencoded".equals(mode)) {
            List<String> pairs = new ArrayList<>();
            for (JsonNode item : body.path("urlencoded")) {
                if (item.path("disabled").asBoolean(false)) {
                    continue;
                }
                String key = item.path("key").asText("");
                String value = variableMapper.replacePostmanVariables(
                        item.path("value").asText(""),
                        warnings,
                        location + " body");
                if (!key.isBlank()) {
                    pairs.add(key + "=" + value);
                }
            }
            return new Body(String.join("&", pairs), "application/x-www-form-urlencoded");
        }
        warnings.add(new ImportWarning(location, "Unsupported Postman body mode was not imported: " + mode));
        return Body.empty();
    }

    private ParsedUrl parseUrl(
            JsonNode url,
            ImportOptions options,
            Map<String, String> variables,
            List<ImportWarning> warnings,
            String location) {
        if (url.isTextual()) {
            String raw = expandAuthority(url.asText(), variables);
            return withPathVariables(parseUrl(variableMapper.replacePostmanVariables(raw, warnings, location + " url"),
                    options, warnings, location), warnings, location);
        }
        if (!url.isObject()) {
            warnings.add(new ImportWarning(location, "URL missing; using import defaults."));
            return new ParsedUrl(options.defaultScheme(), options.defaultHost(), options.defaultPort(), "/");
        }
        String path = joinUrlParts(url.path("path"), "/", warnings, location + " path");
        if (path.isEmpty() && url.path("raw").isTextual()) {
            return parseUrl(url.path("raw"), options, variables, warnings, location);
        }
        String host = expand(rawParts(url.path("host")), variables);
        ParsedUrl base;
        if (host.isBlank()) {
            warnings.add(new ImportWarning(location, "URL host missing; using import default host."));
            String scheme = url.path("protocol").asText(options.defaultScheme());
            base = new ParsedUrl(scheme, options.defaultHost(), defaultPortForScheme(scheme), "/");
        } else {
            String origin = host.contains("://") ? host : url.path("protocol").asText(options.defaultScheme()) + "://" + host;
            base = parseUrl(variableMapper.replacePostmanVariables(origin, warnings, location + " host"),
                    options, warnings, location);
        }
        int port = base.port();
        String portText = expand(url.path("port").asText(""), variables).strip();
        if (!portText.isEmpty()) {
            try {
                port = Integer.parseInt(portText);
            } catch (NumberFormatException exception) {
                warnings.add(new ImportWarning(location, "URL port " + portText + " is not a number; using default port."));
            }
        }
        String basePath = base.pathAndQuery().replaceAll("/+$", "");
        List<String> query = new ArrayList<>();
        for (JsonNode queryParam : url.path("query")) {
            if (queryParam.path("disabled").asBoolean(false)) {
                continue;
            }
            String key = queryParam.path("key").asText("");
            if (key.isBlank()) {
                continue;
            }
            String value = variableMapper.replacePostmanVariables(
                    queryParam.path("value").asText(""),
                    warnings,
                    location + " query");
            query.add(key + "=" + value);
        }
        String fullPath = basePath + "/" + path;
        return withPathVariables(new ParsedUrl(base.scheme(), base.host(), port,
                query.isEmpty() ? fullPath : fullPath + "?" + String.join("&", query)), warnings, location);
    }

    /** The collection's own variables (root {@code variable} array), used only to resolve URL hosts. */
    private static Map<String, String> collectionVariables(JsonNode root) {
        Map<String, String> variables = new LinkedHashMap<>();
        for (JsonNode variable : root.path("variable")) {
            String key = variable.path("key").asText("");
            if (!key.isBlank() && !variable.path("disabled").asBoolean(false) && variable.path("value").isValueNode()) {
                variables.put(key, variable.path("value").asText(""));
            }
        }
        return variables;
    }

    /** {@code {{name}}} → the collection's value when it has one; other text unchanged. */
    private static String expand(String text, Map<String, String> variables) {
        Matcher matcher = VARIABLE.matcher(text);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String value = variables.get(matcher.group(1));
            matcher.appendReplacement(result, Matcher.quoteReplacement(value == null ? matcher.group() : value));
        }
        return matcher.appendTail(result).toString();
    }

    /** Expands collection variables in the URL's host part only (path and query variables stay placeholders). */
    private String expandAuthority(String raw, Map<String, String> variables) {
        String url = Objects.requireNonNullElse(raw, "").strip();
        int schemeEnd = url.indexOf("://");
        int start = schemeEnd < 0 ? 0 : schemeEnd + 3;
        int pathStart = indexOfPathStart(url.substring(start));
        int end = pathStart < 0 ? url.length() : start + pathStart;
        String authority = expand(url.substring(start, end), variables);
        // A base URL variable brings its own scheme.
        return (authority.contains("://") ? "" : url.substring(0, start)) + authority + url.substring(end);
    }

    private static String rawParts(JsonNode parts) {
        if (parts.isTextual()) {
            return parts.asText();
        }
        List<String> values = new ArrayList<>();
        parts.forEach(part -> {
            if (!part.asText("").isBlank()) {
                values.add(part.asText());
            }
        });
        return String.join(".", values);
    }

    /** Postman path variables ({@code /:accountId}) become mapped placeholders. */
    private ParsedUrl withPathVariables(ParsedUrl url, List<ImportWarning> warnings, String location) {
        String pathAndQuery = url.pathAndQuery();
        int queryStart = pathAndQuery.indexOf('?');
        String path = queryStart < 0 ? pathAndQuery : pathAndQuery.substring(0, queryStart);
        Matcher matcher = PATH_VARIABLE.matcher(path);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(result,
                    Matcher.quoteReplacement(variableMapper.placeholderFor(matcher.group(1), warnings, location + " path")));
        }
        matcher.appendTail(result);
        return new ParsedUrl(url.scheme(), url.host(), url.port(),
                result + (queryStart < 0 ? "" : pathAndQuery.substring(queryStart)));
    }

    private ParsedUrl parseUrl(String rawUrl, ImportOptions options, List<ImportWarning> warnings, String location) {
        String raw = Objects.requireNonNullElse(rawUrl, "").strip();
        if (raw.isBlank()) {
            warnings.add(new ImportWarning(location, "URL blank; using import defaults."));
            return new ParsedUrl(options.defaultScheme(), options.defaultHost(), options.defaultPort(), "/");
        }
        if (raw.contains("://") && !raw.contains("{{")) {
            try {
                URI uri = new URI(raw);
                String scheme = uri.getScheme() == null ? options.defaultScheme() : uri.getScheme();
                String host = uri.getHost() == null ? options.defaultHost() : uri.getHost();
                int port = uri.getPort() > 0 ? uri.getPort() : defaultPortForScheme(scheme);
                String path = uri.getRawPath() == null || uri.getRawPath().isBlank() ? "/" : uri.getRawPath();
                String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
                return new ParsedUrl(scheme, host, port, path + query);
            } catch (URISyntaxException exception) {
                warnings.add(new ImportWarning(location, "URL could not be parsed with URI parser; using fallback parser."));
            }
        }

        String scheme = options.defaultScheme();
        String remainder = raw;
        int schemeIndex = raw.indexOf("://");
        if (schemeIndex > 0) {
            scheme = raw.substring(0, schemeIndex);
            remainder = raw.substring(schemeIndex + 3);
        }
        if (remainder.startsWith("/")) {
            return new ParsedUrl(scheme, options.defaultHost(), options.defaultPort(), remainder);
        }
        int slashIndex = indexOfPathStart(remainder);
        String hostPort = slashIndex < 0 ? remainder : remainder.substring(0, slashIndex);
        String pathAndQuery = slashIndex < 0 ? "/" : remainder.substring(slashIndex);
        if (!pathAndQuery.startsWith("/") && !pathAndQuery.startsWith("?")) {
            pathAndQuery = "/" + pathAndQuery;
        }
        if (pathAndQuery.startsWith("?")) {
            pathAndQuery = "/" + pathAndQuery;
        }
        if (hostPort.contains("{{")) {
            warnings.add(new ImportWarning(location, "URL host " + hostPort
                    + " has no value in the collection variables; using import defaults."));
            return new ParsedUrl(scheme, options.defaultHost(), options.defaultPort(), pathAndQuery);
        }
        String host = hostPort;
        int port = defaultPortForScheme(scheme);
        int colonIndex = hostPort.lastIndexOf(':');
        if (colonIndex > 0 && colonIndex < hostPort.length() - 1 && !hostPort.contains("{{")) {
            host = hostPort.substring(0, colonIndex);
            try {
                port = Integer.parseInt(hostPort.substring(colonIndex + 1));
            } catch (NumberFormatException exception) {
                warnings.add(new ImportWarning(location, "URL port invalid; using default port."));
            }
        }
        if (host.isBlank()) {
            host = options.defaultHost();
        }
        return new ParsedUrl(scheme, host, port, pathAndQuery);
    }

    private String joinUrlParts(JsonNode parts, String delimiter, List<ImportWarning> warnings, String location) {
        if (parts.isTextual()) {
            return variableMapper.replacePostmanVariables(parts.asText(), warnings, location);
        }
        if (!parts.isArray()) {
            return "";
        }
        List<String> values = new ArrayList<>();
        for (JsonNode part : parts) {
            String value = variableMapper.replacePostmanVariables(part.asText(""), warnings, location);
            if (!value.isBlank()) {
                values.add(value);
            }
        }
        return String.join(delimiter, values);
    }

    private void warnEvents(JsonNode item, String location, List<ImportWarning> warnings) {
        JsonNode events = item.path("event");
        if (!events.isArray()) {
            return;
        }
        for (JsonNode event : events) {
            String listen = event.path("listen").asText("script");
            warnings.add(new ImportWarning(location, "Postman " + listen + " script was not executed or imported."));
        }
    }

    private OperationMetadata metadata(String method) {
        String normalized = method.toUpperCase(Locale.ROOT);
        OperationType type = switch (normalized) {
            case "GET", "HEAD", "OPTIONS" -> OperationType.READ_ONLY;
            case "POST", "PUT", "PATCH", "DELETE" -> OperationType.STATE_CHANGING;
            default -> OperationType.UNKNOWN;
        };
        return new OperationMetadata(type, type == OperationType.STATE_CHANGING, false, "");
    }

    private int indexOfPathStart(String value) {
        int slashIndex = value.indexOf('/');
        int queryIndex = value.indexOf('?');
        if (slashIndex < 0) {
            return queryIndex;
        }
        if (queryIndex < 0) {
            return slashIndex;
        }
        return Math.min(slashIndex, queryIndex);
    }

    private int defaultPortForScheme(String scheme) {
        return "http".equalsIgnoreCase(scheme) ? 80 : 443;
    }

    private record ParsedUrl(String scheme, String host, int port, String pathAndQuery) {
    }

    private record Body(String value, String contentType) {
        private static Body empty() {
            return new Body("", "");
        }
    }
}
