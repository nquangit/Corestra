package dev.nquangit.corestra.http.csrf;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.inject.InjectionService.MutableHttpRequest;
import dev.nquangit.corestra.http.inject.RequestMutationResult;
import dev.nquangit.corestra.http.transform.ValueTransformService;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The CSRF tokens one session has received, read from its own responses, and their use in its requests. Memory only; never
 * sends anything. A request field is replaced only when it is already there; without a known token it stays as it is.
 */
public final class CsrfTokens {
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private static final int MAX_TOKENS = 500;
    private static final int MAX_ISSUED = 2_000;
    private static final ObjectMapper JSON = new ObjectMapper();

    /** {@code form} = path the token's form posts to, blank for a token of the whole page (meta, header, JSON). */
    private record Key(String host, String name, String form, boolean cookie) { }

    private record Token(String value, String page) { }

    /** The request to send, what was replaced and what could not be (both for people; empty = no CSRF field in it). */
    public record Applied(MutableHttpRequest request, List<String> replaced, List<String> missing) { }

    private final InjectionService injections;
    private final ValueTransformService transforms = new ValueTransformService();
    /** Oldest first. */
    private final LinkedHashMap<Key, Token> tokens = new LinkedHashMap<>();
    /** Values this session received → already sent once. */
    private final LinkedHashMap<String, Boolean> issued = new LinkedHashMap<>();

    public CsrfTokens(InjectionService injections) {
        this.injections = injections;
    }

    /** Remembers the tokens in a response to {@code target} (path with query) on {@code host}; returns their names. */
    public synchronized Set<String> learn(CsrfFields fields, String host, String target, List<String> headers, String body) {
        Set<String> wanted = fields.names().stream().flatMap(name -> CsrfFields.sources(name).stream()).collect(Collectors.toSet());
        Set<String> found = new LinkedHashSet<>();
        String page = path(target);
        String type = "";
        for (String line : headers) {
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String name = CsrfFields.key(line.substring(0, colon));
            String value = line.substring(colon + 1).strip();
            if (name.equals("content-type")) type = value.toLowerCase(Locale.ROOT);
            // SAP answers "Required" when the token is missing: not a token.
            if (wanted.contains(name) && !value.equalsIgnoreCase("required")) put(found, host, name, "", false, value, page);
        }
        fields.names().stream().map(CsrfFields::cookie).filter(java.util.Objects::nonNull).distinct().forEach(cookie -> {
            int line = ExtractionService.setCookieLine(headers, cookie);
            if (line < 0) return;
            String pair = headers.get(line).substring(headers.get(line).indexOf(':') + 1).split(";", 2)[0];
            put(found, host, cookie, "", true, pair.substring(pair.indexOf('=') + 1).strip(), page);
        });
        if (body == null || body.isEmpty() || body.length() > MAX_BODY) return found;
        if (type.contains("json")) {
            try { json(JSON.readTree(body), wanted, found, host, page); }
            catch (JsonProcessingException | StackOverflowError notJson) { /* no token in it */ }
        } else if (type.isEmpty() || type.contains("html")) {
            html(body, wanted, found, host, target, page);
        }
        return found;
    }

    private void json(JsonNode node, Set<String> wanted, Set<String> found, String host, String page) {
        node.properties().forEach(entry -> {
            if (entry.getValue().isTextual() && wanted.contains(CsrfFields.key(entry.getKey())))
                put(found, host, entry.getKey(), "", false, entry.getValue().textValue(), page);
        });
        node.forEach(child -> { if (child.isContainerNode()) json(child, wanted, found, host, page); });
    }

    private void html(String body, Set<String> wanted, Set<String> found, String host, String target, String page) {
        String formHost = host, form = "";
        for (int at = body.indexOf('<'); at >= 0; at = body.indexOf('<', at + 1)) {
            if (body.startsWith("<!--", at)) {
                int end = body.indexOf("-->", at);
                if (end < 0) return;
                at = end;
                continue;
            }
            if (body.regionMatches(true, at, "</form", 0, 6)) { formHost = host; form = ""; continue; }
            boolean opens = tag(body, at, "form"), input = tag(body, at, "input"), meta = tag(body, at, "meta");
            if (!opens && !input && !meta) continue;
            Map<String, String> attributes = attributes(body, at);
            if (opens) {
                formHost = host;
                form = page;
                String action = attributes.getOrDefault("action", "");
                if (!action.isBlank()) try {
                    URI resolved = URI.create("https://" + host + target.split("[?#]", 2)[0]).resolve(action.strip().split("[?#]", 2)[0]);
                    if (resolved.getHost() != null) formHost = resolved.getHost();
                    form = path(resolved.getRawPath());
                } catch (IllegalArgumentException odd) { form = path(action.strip()); }
            } else {
                String name = attributes.getOrDefault("name", "");
                String value = attributes.getOrDefault(input ? "value" : "content", "");
                if (wanted.contains(CsrfFields.key(name))) put(found, input ? formHost : host, name, input ? form : "", false, value, page);
            }
        }
    }

    private static boolean tag(String body, int at, String name) {
        int end = at + 1 + name.length();
        return end < body.length() && body.regionMatches(true, at + 1, name, 0, name.length())
                && !Character.isLetterOrDigit(body.charAt(end)) && body.charAt(end) != '-';
    }

    private static final Pattern ATTRIBUTE = Pattern.compile("([^\\s=\"'<>/]+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+)))?");

    private Map<String, String> attributes(String body, int at) {
        int end = at;
        for (char quote = 0; end < body.length(); end++) {
            char c = body.charAt(end);
            if (quote != 0) { if (c == quote) quote = 0; }
            else if (c == '"' || c == '\'') quote = c;
            else if (c == '>') break;
        }
        Map<String, String> found = new LinkedHashMap<>();
        Matcher matcher = ATTRIBUTE.matcher(body.substring(at + 1, end));
        while (matcher.find()) {
            String value = matcher.group(2) != null ? matcher.group(2) : matcher.group(3) != null ? matcher.group(3)
                    : matcher.group(4) != null ? matcher.group(4) : "";
            found.putIfAbsent(matcher.group(1).toLowerCase(Locale.ROOT), value.indexOf('&') < 0 ? value : transforms.apply(value, List.of("htmlDecode")).value());
        }
        return found;
    }

    private void put(Set<String> found, String host, String name, String form, boolean cookie, String value, String page) {
        if (value.isBlank()) return;
        Key key = new Key(host.toLowerCase(Locale.ROOT), CsrfFields.key(name), form, cookie);
        tokens.remove(key); // newest last
        tokens.put(key, new Token(value, page));
        if (tokens.size() > MAX_TOKENS) tokens.remove(tokens.firstEntry().getKey());
        issued.putIfAbsent(value, false);
        if (issued.size() > MAX_ISSUED) issued.remove(issued.firstEntry().getKey());
        found.add(name);
    }

    /** Puts this session's newest token into every CSRF field {@code request} to {@code host} already has. */
    public synchronized Applied apply(CsrfFields fields, String host, MutableHttpRequest request) {
        List<InjectRule> rules = new ArrayList<>();
        List<String> replaced = new ArrayList<>(), missing = new ArrayList<>();
        String target = request.requestLine().split(" ", 3).length > 1 ? request.requestLine().split(" ", 3)[1] : "/";
        String body = request.body() == null ? "" : request.body();
        String type = request.headers().stream().filter(line -> line.regionMatches(true, 0, "Content-Type:", 0, 13))
                .map(line -> line.substring(13).strip()).findFirst().orElse("");
        boolean form = type.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded");
        JsonNode json = null;
        if (type.toLowerCase(Locale.ROOT).contains("json") && body.length() <= MAX_BODY) {
            try { json = JSON.readTree(body); } catch (JsonProcessingException | StackOverflowError notJson) { /* left alone */ }
        }
        String multipart = body;
        String host_ = host.toLowerCase(Locale.ROOT);
        for (String name : fields.names()) {
            for (String line : request.headers()) {
                int colon = line.indexOf(':');
                if (colon <= 0 || !line.substring(0, colon).strip().equalsIgnoreCase(name)) continue;
                String current = line.substring(colon + 1).strip();
                if (!current.equalsIgnoreCase("fetch")) // SAP: this request asks for a token
                    use(rules, replaced, missing, host_, target, name, current, InjectRule.Target.REQUEST_HEADER,
                            line.substring(0, colon).strip());
            }
            int query = target.indexOf('?');
            if (query >= 0) for (String current : pairs(target.substring(query + 1), name))
                use(rules, replaced, missing, host_, target, name, current, InjectRule.Target.REQUEST_QUERY_PARAMETER, name);
            if (form) for (String current : pairs(body, name))
                use(rules, replaced, missing, host_, target, name, current, InjectRule.Target.REQUEST_FORM_FIELD, name);
            if (json != null) {
                for (JsonNode current : json.findValues(name)) if (current.isTextual())
                    use(rules, replaced, missing, host_, target, name, current.textValue(), InjectRule.Target.REQUEST_JSON_PATH,
                            "$..['" + name.replace("\\", "\\\\").replace("'", "\\'") + "']");
            }
            if (type.toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
                Matcher part = Pattern.compile("(?i)(Content-Disposition:[^\\r\\n]*;\\s*name=\"" + Pattern.quote(name)
                        + "\"[^\\r\\n]*\\r\\n(?:[^\\r\\n]+\\r\\n)*\\r\\n)([^\\r\\n]*)(?=\\r\\n--)").matcher(multipart);
                if (part.find()) {
                    // shortcut: text-only uploads; a body with other bytes needs a byte-level edit before this ships
                    if (!multipart.chars().allMatch(c -> c < 128)) {
                        missing.add(name + ": not replaced, the multipart body holds binary data");
                    } else {
                        String value = use(null, replaced, missing, host_, target, name, part.group(2), null, name);
                        if (value != null) multipart = multipart.substring(0, part.start(2)) + value + multipart.substring(part.end(2));
                    }
                }
            }
        }
        if (rules.isEmpty() && multipart.equals(body)) return new Applied(request, distinct(replaced), distinct(missing));
        RequestMutationResult result = injections.apply(rules, Map.of(),
                new MutableHttpRequest(request.requestLine(), request.headers(), multipart));
        List<String> problems = new ArrayList<>(missing);
        problems.addAll(result.problems());
        return new Applied(new MutableHttpRequest(result.requestLine(), result.headers(), result.body()), distinct(replaced), distinct(problems));
    }

    /** Picks the token for one field; adds its rule ({@code rules} null = the caller writes it) and returns it, or null to leave the field. */
    private String use(List<InjectRule> rules, List<String> replaced, List<String> missing, String host, String target, String name,
                       String current, InjectRule.Target where, String selector) {
        if (current.contains("{{")) return null; // the user says where this value comes from
        // A token this session received and has not sent yet belongs to the page it came with: a newer page must not replace it.
        if (Boolean.FALSE.equals(issued.get(current))) {
            issued.put(current, true);
            return null;
        }
        String cookieName = CsrfFields.cookie(name);
        Token cookie = cookieName == null ? null : tokens.get(new Key(host, CsrfFields.key(cookieName), "", true));
        Token token = newest(host, path(target), name);
        String value = token != null ? token.value() : null;
        if (value == null && cookie != null) {
            token = cookie;
            value = urlDecoded(cookie.value());
        }
        if (value == null) {
            missing.add(name + ": no token seen yet on " + host + "; open the page that has it with this session first");
            return null;
        }
        boolean sentBefore = Boolean.TRUE.equals(issued.put(value, true));
        if (cookie != null && rules != null) rules.add(rule(cookieName, InjectRule.Target.REQUEST_COOKIE, cookieName, cookie.value()));
        if (value.equals(current)) return null;
        replaced.add(name + " from " + token.page() + (sentBefore ? " (already sent once; reopen the page if it is one-time)" : ""));
        if (rules != null) rules.add(rule(name, where, selector, value));
        return value;
    }

    /** Token of the form that posts here, else of a whole page, else of any other form; within each the newest. */
    private Token newest(String host, String path, String name) {
        List<String> sources = CsrfFields.sources(name);
        Token form = null, page = null, other = null;
        int pageRank = Integer.MAX_VALUE, otherRank = Integer.MAX_VALUE;
        for (Map.Entry<Key, Token> entry : tokens.entrySet()) {
            Key key = entry.getKey();
            int rank = sources.indexOf(key.name());
            if (key.cookie() || rank < 0 || !key.host().equals(host)) continue;
            if (rank == 0 && key.form().equals(path)) form = entry.getValue();
            else if (key.form().isEmpty()) { if (rank <= pageRank) { page = entry.getValue(); pageRank = rank; } }
            else if (rank <= otherRank) { other = entry.getValue(); otherRank = rank; }
        }
        return form != null ? form : page != null ? page : other;
    }

    private static InjectRule rule(String name, InjectRule.Target where, String selector, String value) {
        return new InjectRule("csrf-" + where + "-" + name, "CSRF " + name, true, where, selector, InjectRule.ValueSourceType.STATIC, "",
                value, InjectRule.WriteStrategy.OVERWRITE);
    }

    private static List<String> pairs(String text, String name) {
        List<String> values = new ArrayList<>();
        for (String pair : text.split("&")) {
            int equals = pair.indexOf('=');
            if (urlDecoded(equals < 0 ? pair : pair.substring(0, equals)).equals(name)) values.add(equals < 0 ? "" : urlDecoded(pair.substring(equals + 1)));
        }
        return values;
    }

    private static String urlDecoded(String text) {
        try { return URLDecoder.decode(text, StandardCharsets.UTF_8); }
        catch (IllegalArgumentException malformed) { return text; }
    }

    private static String path(String target) {
        String path = target == null ? "" : target.split("[?#]", 2)[0];
        return path.isEmpty() ? "/" : path;
    }

    private static List<String> distinct(List<String> lines) {
        return lines.stream().distinct().toList();
    }
}
