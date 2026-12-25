package dev.nquangit.corestra.http.csrf;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.extract.ContentDecoding;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.http.inject.InjectionService.MutableHttpRequest;
import dev.nquangit.corestra.http.inject.RequestMutationResult;
import dev.nquangit.corestra.http.transform.ValueTransformService;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The CSRF tokens one session has received, read from its own responses, and their use in its requests. Memory only; never
 * sends anything. A request field is replaced only when it is already there; without a known token it stays as it is.
 */
public final class CsrfTokens {
    private static final int MAX_HTML = 5 * 1024 * 1024;
    private static final int MAX_JSON = 2 * 1024 * 1024;
    private static final int MAX_TOKENS = 500;
    private static final int MAX_ISSUED = 2_000;
    /** Longest token or form path kept, so a hostile page cannot fill the memory. */
    private static final int MAX_VALUE = 8_192;
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * {@code form} = path the token's form posts to, blank for a token of the whole page (meta, header, JSON); {@code method} =
     * the form's hidden {@code _method}, since "edit" and "delete" often post to one path with a token each.
     */
    private record Key(String host, String name, String form, String method, boolean cookie) { }

    /** {@code cookies} = the CSRF cookies the session held with that page; the server checks them as a pair. */
    private record Token(String value, String page, Map<String, String> cookies) { }

    /** A value this session received; {@code shared} = it was in two places, so it is one token for the whole session. */
    private record Issued(Key first, boolean shared, boolean sent) { }

    private record Page(String host, String path, Map<String, String> cookies, Map<String, String> values, Set<String> found) { }

    /** One request being prepared. {@code browser} = the browser wrote it, so a token this session received is right. */
    private record Send(String host, String path, String method, boolean browser, Map<String, String> cookies, List<InjectRule> rules,
                        Set<String> used, List<String> replaced, List<String> kept, List<String> missing) { }

    /** The request to send, what was replaced, left although it was sent before, and not possible (for people; all empty = no CSRF field in it). */
    public record Applied(MutableHttpRequest request, List<String> replaced, List<String> kept, List<String> missing) { }

    private final InjectionService injections;
    private final ValueTransformService transforms = new ValueTransformService();
    /** Oldest first. */
    private final LinkedHashMap<Key, Token> tokens = new LinkedHashMap<>();
    private final LinkedHashMap<String, Issued> issued = new LinkedHashMap<>();
    /** Host + field name that had different tokens on one page: a token per form, never one for the session. */
    private final Set<String> perForm = new LinkedHashSet<>();
    /** Host + path of the last page skipped for its size. */
    private String tooLarge = "";

    public CsrfTokens(InjectionService injections) {
        this.injections = injections;
    }

    /**
     * Remembers the tokens in a response to {@code target} (path with query) on {@code host}; returns their names.
     * {@code sent} = header lines of the request that got it.
     */
    public synchronized Set<String> learn(CsrfFields fields, String host, String target, List<String> sent, List<String> headers, String body) {
        Set<String> wanted = fields.names().stream().flatMap(name -> CsrfFields.sources(name).stream()).collect(Collectors.toSet());
        Map<String, String> cookies = cookies(sent);
        headers.stream().filter(line -> line.regionMatches(true, 0, "Set-Cookie:", 0, 11))
                .forEach(line -> cookie(cookies, line.substring(11).split(";", 2)[0]));
        cookies.keySet().removeIf(name -> !CsrfFields.pairedCookie(name));
        Page page = new Page(host, path(target), cookies, new HashMap<>(), new LinkedHashSet<>());
        String type = "", encoding = "";
        for (String line : headers) {
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String name = CsrfFields.key(line.substring(0, colon));
            String value = line.substring(colon + 1).strip();
            if (name.equals("content-type")) type = value.toLowerCase(Locale.ROOT);
            if (name.equals("content-encoding")) encoding = value;
            // SAP answers "Required" when the token is missing: not a token.
            if (wanted.contains(name) && !value.equalsIgnoreCase("required")) put(page, name, value);
        }
        fields.names().stream().map(CsrfFields::cookie).filter(java.util.Objects::nonNull).distinct().forEach(cookie -> {
            int line = ExtractionService.setCookieLine(headers, cookie);
            if (line < 0) return;
            String pair = headers.get(line).substring(headers.get(line).indexOf(':') + 1).split(";", 2)[0];
            put(page, new Key(key(host), key(cookie), "", "", true), cookie, pair.substring(pair.indexOf('=') + 1).strip());
        });
        if (body == null || body.isEmpty()) return page.found();
        boolean json = type.contains("json");
        if (!json && !type.isEmpty() && !type.contains("html")) return page.found();
        body = ContentDecoding.text(body, encoding);
        if (body.length() > (json ? MAX_JSON : MAX_HTML)) {
            tooLarge = key(host) + page.path();
            return page.found();
        }
        if (json) {
            try { json(JSON.readTree(JSON_PREFIX.matcher(body).replaceFirst("")), wanted, page); }
            catch (JsonProcessingException | StackOverflowError notJson) { /* no token in it */ }
        } else {
            html(body, wanted, page);
        }
        return page.found();
    }

    /** Guard some servers write before JSON (Angular). */
    private static final Pattern JSON_PREFIX = Pattern.compile("^\\s*\\)]}',?");

    private void json(JsonNode node, Set<String> wanted, Page page) {
        for (String field : List.of("parameterName", "headerName")) { // Spring's CsrfToken: the name is a value
            String name = node.path(field).asText();
            if (wanted.contains(key(name)) && node.path("token").isTextual()) put(page, name, node.path("token").textValue());
        }
        node.properties().forEach(entry -> {
            if (entry.getValue().isTextual() && wanted.contains(key(entry.getKey()))) put(page, entry.getKey(), entry.getValue().textValue());
        });
        node.forEach(child -> { if (child.isContainerNode()) json(child, wanted, page); });
    }

    /** The form being read; its tokens are kept when it ends, because {@code _method} may follow the token. */
    private static final class Form {
        private String host, path, method = "";
        private final List<Map.Entry<String, String>> tokens = new ArrayList<>();
    }

    private void close(Form form, Page page) {
        if (form != null) form.tokens.forEach(token -> put(page, new Key(key(form.host), key(token.getKey()), form.path, form.method, false),
                token.getKey(), token.getValue()));
    }

    private void html(String body, Set<String> wanted, Page page) {
        Form form = null;
        int broken = 0; // tags before it end at the next '>' whatever the quotes say, so no text is searched twice
        for (int at = body.indexOf('<'); at >= 0; at = body.indexOf('<', at + 1)) {
            if (body.startsWith("<!--", at)) {
                int end = body.indexOf("-->", at);
                if (end < 0) break;
                at = end;
                continue;
            }
            if (tag(body, at, "script")) { // markup in a script's text is not on the page
                int end = body.indexOf("</", at);
                while (end >= 0 && !body.regionMatches(true, end, "</script", 0, 8)) end = body.indexOf("</", end + 2);
                if (end < 0) break;
                at = end;
                continue;
            }
            if (body.regionMatches(true, at, "</form", 0, 6)) {
                close(form, page);
                form = null;
                continue;
            }
            boolean opens = tag(body, at, "form"), input = tag(body, at, "input"), meta = tag(body, at, "meta");
            if (!opens && !input && !meta) continue;
            int end = at < broken ? broken : tagEnd(body, at);
            if (end == body.length() || body.charAt(end) != '>') {
                broken = end;
                end = body.indexOf('>', at);
                if (end < 0) break;
            }
            Map<String, String> attributes = attributes(body.substring(at + 1, end));
            at = end;
            if (opens) {
                close(form, page);
                form = form(attributes.getOrDefault("action", "").strip().split("[?#]", 2)[0], page);
                continue;
            }
            String name = attributes.getOrDefault("name", "");
            String value = attributes.getOrDefault(input ? "value" : "content", "");
            if (input && form != null && name.equals("_method")) form.method = key(value);
            if (!wanted.contains(key(name))) continue;
            if (input && form != null) form.tokens.add(Map.entry(name, value));
            else put(page, name, value);
        }
        close(form, page);
    }

    /** A form without an action posts to its own page. */
    private static Form form(String action, Page page) {
        Form form = new Form();
        form.host = page.host();
        form.path = page.path();
        if (!action.isEmpty()) try {
            URI resolved = URI.create("https://" + page.host() + page.path()).resolve(action);
            if (resolved.getHost() != null) form.host = resolved.getHost();
            form.path = path(resolved.getRawPath());
        } catch (IllegalArgumentException odd) { form.path = action; }
        return form;
    }

    private static boolean tag(String body, int at, String name) {
        int end = at + 1 + name.length();
        return end < body.length() && body.regionMatches(true, at + 1, name, 0, name.length())
                && !Character.isLetterOrDigit(body.charAt(end)) && body.charAt(end) != '-';
    }

    private static final Pattern ATTRIBUTE = Pattern.compile("([^\\s=\"'<>/]+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+)))?");

    /** The '>' that ends the tag at {@code at}, else where its quotes stop making sense (a closing quote with text right after it, or the end). */
    private static int tagEnd(String body, int at) {
        char quote = 0;
        for (int end = at; end < body.length(); end++) {
            char c = body.charAt(end);
            if (quote != 0) {
                if (c != quote) continue;
                quote = 0;
                if (end + 1 < body.length() && !Character.isWhitespace(body.charAt(end + 1)) && "/>".indexOf(body.charAt(end + 1)) < 0) return end;
            } else if (c == '"' || c == '\'') quote = c;
            else if (c == '>') return end;
        }
        return body.length();
    }

    private Map<String, String> attributes(String tag) {
        Map<String, String> found = new LinkedHashMap<>();
        Matcher matcher = ATTRIBUTE.matcher(tag);
        while (matcher.find()) {
            String value = matcher.group(2) != null ? matcher.group(2) : matcher.group(3) != null ? matcher.group(3)
                    : matcher.group(4) != null ? matcher.group(4) : "";
            found.putIfAbsent(matcher.group(1).toLowerCase(Locale.ROOT), value.indexOf('&') < 0 ? value : transforms.apply(value, List.of("htmlDecode")).value());
        }
        return found;
    }

    /** A token of the whole page. */
    private void put(Page page, String name, String value) {
        put(page, new Key(key(page.host()), key(name), "", "", false), name, value);
    }

    private void put(Page page, Key key, String name, String value) {
        if (value.isBlank() || value.length() > MAX_VALUE || key.form().length() > MAX_VALUE) return;
        String other = page.values().putIfAbsent(key.host() + " " + key.name(), value);
        if (other != null && !other.equals(value) && perForm.size() < MAX_TOKENS) perForm.add(key.host() + " " + key.name());
        tokens.remove(key); // newest last
        tokens.put(key, new Token(value, page.path(), page.cookies()));
        if (tokens.size() > MAX_TOKENS) tokens.remove(tokens.firstEntry().getKey());
        Issued known = issued.get(value);
        issued.put(value, known == null ? new Issued(key, false, false)
                : new Issued(known.first(), known.shared() || !known.first().equals(key), known.sent()));
        if (issued.size() > MAX_ISSUED) issued.remove(issued.firstEntry().getKey());
        page.found().add(name);
    }

    private static String key(String name) {
        return CsrfFields.key(name);
    }

    /** The cookies in {@code headers} of a request, by name. */
    private static Map<String, String> cookies(List<String> headers) {
        Map<String, String> cookies = new LinkedHashMap<>();
        headers.stream().filter(line -> line.regionMatches(true, 0, "Cookie:", 0, 7))
                .forEach(line -> { for (String pair : line.substring(7).split(";")) cookie(cookies, pair); });
        return cookies;
    }

    private static void cookie(Map<String, String> cookies, String pair) {
        int equals = pair.indexOf('=');
        if (equals > 0 && !pair.substring(equals + 1).isBlank() && pair.length() < MAX_VALUE) // blank = being deleted
            cookies.put(pair.substring(0, equals).strip(), pair.substring(equals + 1).strip());
    }

    /**
     * Puts this session's newest token into every CSRF field {@code request} to {@code host} already has.
     * {@code browser} = the browser wrote it: a token this session received stays. {@code sending} false = only shown to
     * the user, so no token counts as used.
     */
    public synchronized Applied apply(CsrfFields fields, String host, MutableHttpRequest request, boolean browser, boolean sending) {
        String[] start = request.requestLine().split(" ", 3);
        String target = start.length > 1 ? start[1] : "/";
        String body = request.body() == null ? "" : request.body();
        String type = request.headers().stream().filter(line -> line.regionMatches(true, 0, "Content-Type:", 0, 13))
                .map(line -> line.substring(13).strip()).findFirst().orElse("");
        boolean form = type.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded");
        JsonNode json = null;
        if (type.toLowerCase(Locale.ROOT).contains("json") && body.length() <= MAX_JSON) {
            try { json = JSON.readTree(body); } catch (JsonProcessingException | StackOverflowError notJson) { /* left alone */ }
        }
        String multipart = body;
        Matcher boundary = Pattern.compile("(?i);\\s*boundary=\"?([^\";]+)").matcher(type);
        String delimiter = "\\r\\n--" + (boundary.find() ? Pattern.quote(boundary.group(1).strip()) : "");
        int query = target.indexOf('?');
        String method = Stream.concat(form ? pairs(body, "_method").stream() : Stream.empty(),
                query >= 0 ? pairs(target.substring(query + 1), "_method").stream() : Stream.empty()).findFirst().orElse(start[0]);
        Send send = new Send(key(host), path(target), key(method), browser, cookies(request.headers()), new ArrayList<>(),
                new LinkedHashSet<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (String name : fields.names()) {
            for (String header : request.headers()) {
                int colon = header.indexOf(':');
                if (colon <= 0 || !header.substring(0, colon).strip().equalsIgnoreCase(name)) continue;
                String current = header.substring(colon + 1).strip();
                if (!current.equalsIgnoreCase("fetch")) // SAP: this request asks for a token
                    use(send, name, current, InjectRule.Target.REQUEST_HEADER, header.substring(0, colon).strip());
            }
            if (query >= 0) for (String current : pairs(target.substring(query + 1), name))
                use(send, name, current, InjectRule.Target.REQUEST_QUERY_PARAMETER, name);
            if (form) for (String current : pairs(body, name))
                use(send, name, current, InjectRule.Target.REQUEST_FORM_FIELD, name);
            if (json != null) {
                for (JsonNode current : json.findValues(name)) if (current.isTextual())
                    use(send, name, current.textValue(), InjectRule.Target.REQUEST_JSON_PATH,
                            "$..['" + name.replace("\\", "\\\\").replace("'", "\\'") + "']");
            }
            if (type.toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
                // Possessive and at most 20 more part headers: an uploaded file can hold thousands of lines that look like one.
                Matcher part = Pattern.compile("(?i)\\r\\n(?>Content-Disposition:[^\\r\\n]*;\\s*name=\"" + Pattern.quote(name)
                        + "\")[^\\r\\n]*+\\r\\n(?:[^\\r\\n]+\\r\\n){0,20}+\\r\\n([^\\r\\n]*)(?=" + delimiter + ")").matcher(multipart);
                if (part.find()) {
                    if (!multipart.chars().allMatch(c -> c <= 0xFF)) { // no longer one char per byte: the file would change
                        send.missing().add(name + ": not replaced, the multipart body was decoded as text and its file bytes would change");
                    } else {
                        String value = use(send, name, part.group(1), null, name);
                        if (value != null) multipart = multipart.substring(0, part.start(1)) + value + multipart.substring(part.end(1));
                    }
                }
            }
        }
        if (sending) send.used().forEach(value -> issued.computeIfPresent(value,
                (same, known) -> new Issued(known.first(), known.shared(), true)));
        List<String> replaced = distinct(send.replaced()), kept = distinct(send.kept());
        if (send.rules().isEmpty() && multipart.equals(body)) return new Applied(request, replaced, kept, distinct(send.missing()));
        RequestMutationResult result = injections.apply(send.rules(), Map.of(),
                new MutableHttpRequest(request.requestLine(), request.headers(), multipart));
        send.missing().addAll(result.problems());
        return new Applied(new MutableHttpRequest(result.requestLine(), result.headers(), result.body()), replaced, kept, distinct(send.missing()));
    }

    /** Picks the token for one field; adds its rules ({@code where} null = the caller writes the value) and returns it, or null to leave the field. */
    private String use(Send send, String name, String current, InjectRule.Target where, String selector) {
        if (current.contains("{{")) return null; // the user says where this value comes from
        if (current.isBlank()) { // no page sends one: the user is testing it
            send.kept().add(name + " left empty as written");
            return null;
        }
        Issued known = issued.get(current);
        // A token this session received and has not sent yet belongs to the page it came with: a newer page must not replace it.
        if (known != null && (send.browser() || !known.sent())) {
            send.used().add(current);
            return null;
        }
        Token token = newest(send, name);
        String value = token != null ? token.value() : null;
        if (value == null && CsrfFields.cookie(name) != null) {
            token = tokens.get(new Key(send.host(), key(CsrfFields.cookie(name)), "", "", true));
            if (token != null) value = urlDecoded(token.value());
        }
        if (value == null) {
            send.missing().add(name + ": no token seen yet on " + send.host() + "; open the page that has it with this session first"
                    + (tooLarge.startsWith(send.host() + "/") ? " (" + tooLarge + " was too large to read)" : ""));
            return null;
        }
        send.used().add(token.value());
        boolean sentBefore = issued.containsKey(token.value()) && issued.get(token.value()).sent();
        if (value.equals(current)) {
            if (sentBefore) send.kept().add(name + " kept: already sent once and no newer token was seen; reopen the page if it is one-time");
            return null;
        }
        send.replaced().add(name + " from " + token.page() + (sentBefore ? " (already sent once; reopen the page if it is one-time)" : ""));
        if (where != null) send.rules().add(rule(name, where, selector, value));
        pair(send, name, token);
        return value;
    }

    /** The request's cookies that go with {@code token}: a token of one page with the cookie of another is refused. None is added. */
    private void pair(Send send, String name, Token token) {
        token.cookies().forEach((cookie, value) -> {
            String old = send.cookies().replace(cookie, value);
            if (old == null) send.kept().add("no " + cookie + " cookie in the request; the server may check " + name + " against it");
            if (old == null || old.equals(value)) return;
            send.rules().add(rule(cookie, InjectRule.Target.REQUEST_COOKIE, cookie, value));
            send.replaced().add("cookie " + cookie + " from " + token.page() + ", which goes with " + name);
        });
    }

    /** Token of the form that posts here, else of a whole page, else of any other form; within each the newest. */
    private Token newest(Send send, String name) {
        List<String> sources = CsrfFields.sources(name);
        Token exact = null, form = null, page = null, other = null, last = null;
        int pageRank = Integer.MAX_VALUE, otherRank = Integer.MAX_VALUE;
        for (Map.Entry<Key, Token> entry : tokens.entrySet()) {
            Key key = entry.getKey();
            int rank = sources.indexOf(key.name());
            if (key.cookie() || rank < 0 || !key.host().equals(send.host())) continue;
            last = entry.getValue();
            boolean here = rank == 0 && key.form().equals(send.path());
            if (here && key.method().equals(send.method())) exact = last;
            else if (here && key.method().isEmpty()) form = last;
            else if (key.form().isEmpty()) { if (rank <= pageRank) { page = last; pageRank = rank; } }
            else if (rank <= otherRank) { other = last; otherRank = rank; }
        }
        Token best = exact != null ? exact : form != null ? form : page != null ? page : other;
        Issued known = best == null ? null : issued.get(best.value());
        // One token for the whole session: whatever came last replaced it, wherever it was.
        if (known != null && known.shared() && sources.stream().noneMatch(source -> perForm.contains(send.host() + " " + source))) return last;
        return best == other && send.browser() ? null : best; // the browser's own token is a better guess than another form's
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
