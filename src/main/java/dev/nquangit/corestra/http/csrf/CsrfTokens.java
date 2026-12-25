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
import java.util.function.BiPredicate;
import java.util.regex.MatchResult;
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
     * {@code form} = path and query the token's form posts to, blank for a token of the whole page (meta, header, JSON); {@code method} =
     * the form's hidden {@code _method}, since "edit" and "delete" often post to one path with a token each.
     */
    private record Key(String host, String name, String form, String method, boolean cookie) { }

    /** {@code page} = path and query it came from; {@code cookies} = the CSRF cookies the session held with that page; the server checks them as a pair. */
    private record Token(String value, String page, Map<String, String> cookies) { }

    /**
     * A value this session received: where first, on which page, under which names; {@code shared} = it was in two places, so it is
     * one token for the whole session; {@code again} = a page still showed it after it was sent, so it is no one-time token.
     */
    private record Issued(Key first, String page, Set<String> names, boolean shared, boolean sent, boolean again) { }

    private record Page(String host, String target, Map<String, String> cookies, Map<String, String> values, Set<String> found) { }

    /** One request being prepared. {@code browser} = the browser wrote it, so a token this session received is right. */
    private record Send(String host, String path, String method, boolean browser, Map<String, String> cookies,
                        BiPredicate<InjectRule.Target, String> ruled, List<InjectRule> rules, Set<String> used, List<String> replaced,
                        List<String> kept, List<String> missing) { }

    /** The request to send, what was replaced, left although it was sent before, and not possible (for people; all empty = no CSRF field in it). */
    public record Applied(MutableHttpRequest request, List<String> replaced, List<String> kept, List<String> missing) { }

    private final InjectionService injections;
    private final ValueTransformService transforms = new ValueTransformService();
    /** Oldest first. */
    private final LinkedHashMap<Key, Token> tokens = new LinkedHashMap<>();
    private final LinkedHashMap<String, Issued> issued = new LinkedHashMap<>();
    /** Host + field name that had different tokens at the same time: a token per form or action, never one for the session. */
    private final Set<String> perForm = new LinkedHashSet<>();
    /** Those of them whose old value came again after another one: such a token is no one-time token, so it outlives being sent. */
    private final Set<String> reusable = new LinkedHashSet<>();
    /** Newest value per host + field name. */
    private final Map<String, String> latest = new HashMap<>();
    /** Host + path of the last page that could not be read, and why. */
    private String unread = "";

    public CsrfTokens(InjectionService injections) {
        this.injections = injections;
    }

    /** The {@code host} of the other methods: another port is another app. */
    public static String host(String name, int port) {
        return port <= 0 || port == 80 || port == 443 ? name : name + ":" + port;
    }

    /** Whether the body of a response with these header lines is read at all. */
    public static boolean readsBody(List<String> headers) {
        String type = headers.stream().filter(line -> line.regionMatches(true, 0, "Content-Type:", 0, 13)).findFirst().orElse("").toLowerCase(Locale.ROOT);
        return type.isEmpty() || type.contains("html") || type.contains("json");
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
        cookies.entrySet().removeIf(cookie -> !CsrfFields.pairedCookie(cookie.getKey()) || !usable(cookie.getValue()));
        if (cookies.size() > 20) cookies.clear(); // no app has that many
        Page page = new Page(key(host), target == null || target.isEmpty() ? "/" : target, cookies, new HashMap<>(), new LinkedHashSet<>());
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
            put(page, new Key(page.host(), key(cookie), "", "", true), cookie, percentDecoded(pair.substring(pair.indexOf('=') + 1).strip()));
        });
        if (body == null || body.isEmpty()) return page.found();
        if (!readsBody(headers)) return page.found();
        boolean json = type.contains("json");
        body = ContentDecoding.text(body, encoding);
        if (body.length() > (json ? MAX_JSON : MAX_HTML)) {
            unread = page.host() + path(target) + " was too large to read";
            return page.found();
        }
        if (PACKED.matcher(encoding).find() && !TEXT.matcher(body).find()) {
            unread = page.host() + path(target) + " was " + encoding + "-compressed and could not be read";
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

    /** Compressions {@link ContentDecoding} cannot undo; Burp usually has, then the body is plain text. */
    private static final Pattern PACKED = Pattern.compile("(?i)\\b(?:br|zstd|compress)\\b");
    private static final Pattern TEXT = Pattern.compile("^[\\s\uFEFF]*[<{\\[)]");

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
        if (form != null) form.tokens.forEach(token -> put(page, new Key(form.host, key(token.getKey()), form.path, form.method, false),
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
                form = form(attributes.getOrDefault("action", "").strip().split("#", 2)[0], page);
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
        int query = action.indexOf('?');
        String target = query < 0 ? action : action.substring(0, query);
        if (target.length() > MAX_VALUE) form.path = action; // never kept; resolving it could take minutes
        else if (action.isEmpty()) form.path = page.target();
        else if (target.isEmpty()) form.path = path(page.target()) + action;
        else try {
            URI resolved = URI.create("https://" + page.host() + path(page.target())).resolve(target);
            if (resolved.getHost() != null) form.host = key(host(resolved.getHost(), resolved.getPort()));
            form.path = path(resolved.getRawPath()) + action.substring(target.length());
        } catch (IllegalArgumentException odd) { form.path = action; }
        form.path = percentDecoded(form.path);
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
        put(page, new Key(page.host(), key(name), "", "", false), name, value);
    }

    /** Printable ASCII, as tokens are: no line break, nothing that turns a binary body into text, no {@code {{…}}} for Corestra to fill in. */
    private static boolean usable(String value) {
        return !value.isBlank() && value.length() <= MAX_VALUE && !value.contains("{{") && value.chars().allMatch(c -> c >= 0x20 && c <= 0x7E);
    }

    private void put(Page page, Key key, String name, String value) {
        if (!usable(value) || key.host().length() + key.form().length() + key.method().length() > MAX_VALUE) return;
        String field = field(key);
        Issued known = issued.get(value);
        if (key.host().equals(page.host())) {
            String other = page.values().putIfAbsent(field, value), before = latest.size() > MAX_ISSUED ? null : latest.put(field, value);
            boolean again = known != null && known.names().contains(field) && before != null && !before.equals(value);
            if ((again || other != null && !other.equals(value)) && perForm.size() < MAX_TOKENS) perForm.add(field);
            if (again && reusable.size() < MAX_TOKENS) reusable.add(field);
            tokens.remove(key); // newest last
            tokens.put(key, new Token(value, page.target(), page.cookies()));
            if (tokens.size() > MAX_TOKENS) tokens.remove(tokens.firstEntry().getKey());
        } else { // right when the browser sends it, but no page decides what another host is sent
            unread = key.host() + path(key.form()) + " has a form on " + page.host() + ", but a token is only taken from its own host";
        }
        issued.put(value, known == null ? new Issued(key, page.target(), Set.of(field), false, false, false)
                : new Issued(known.first(), known.page(), Stream.concat(known.names().stream(), Stream.of(field)).limit(20).collect(Collectors.toSet()),
                        known.shared() || !known.first().equals(key), known.sent(),
                        known.again() || known.sent() && known.names().contains(field)));
        if (issued.size() > MAX_ISSUED) issued.remove(issued.firstEntry().getKey());
        page.found().add(name);
    }

    private static String field(Key key) {
        return key.host() + (key.cookie() ? " cookie " : " ") + key.name();
    }

    private static boolean any(Set<String> fields, Send send, String name) {
        return CsrfFields.sources(name).stream().anyMatch(source -> fields.contains(send.host() + " " + source));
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
     * the user, so no token counts as used. {@code ruled} = whether an injection rule that runs next writes this place.
     */
    public synchronized Applied apply(CsrfFields fields, String host, MutableHttpRequest request, BiPredicate<InjectRule.Target, String> ruled,
                                      boolean browser, boolean sending) {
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
        String delimiter = !type.toLowerCase(Locale.ROOT).startsWith("multipart/form-data") ? null
                : "\\r\\n--" + (boundary.find() ? Pattern.quote(boundary.group(1).strip()) : "");
        int query = target.indexOf('?');
        String method = Stream.of(form ? pairs(body, "_method") : List.<String>of(), query >= 0 ? pairs(target.substring(query + 1), "_method")
                        : List.<String>of(), parts(body, "_method", delimiter).stream().map(MatchResult::group).toList())
                .flatMap(List::stream).findFirst().orElse(start[0]);
        Send send = new Send(key(host), percentDecoded(target.split("#", 2)[0]), key(method), browser, cookies(request.headers()), ruled,
                new ArrayList<>(), new LinkedHashSet<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (String name : fields.names()) {
            List<String> lines = request.headers().stream().filter(line -> line.regionMatches(true, 0, name + ":", 0, name.length() + 1)).toList();
            List<String> values = lines.stream().map(line -> line.substring(name.length() + 1).strip()).toList();
            if (values.stream().noneMatch("fetch"::equalsIgnoreCase)) // SAP: this request asks for a token
                use(send, name, values, InjectRule.Target.REQUEST_HEADER, lines.isEmpty() ? name : lines.getFirst().substring(0, name.length()));
            if (query >= 0) use(send, name, pairs(target.substring(query + 1), name), InjectRule.Target.REQUEST_QUERY_PARAMETER, name);
            if (form) use(send, name, pairs(body, name), InjectRule.Target.REQUEST_FORM_FIELD, name);
            if (json != null) {
                List<JsonNode> found = json.findValues(name);
                if (found.stream().anyMatch(JsonNode::isTextual)) use(send, name, found.stream().map(node -> node.isTextual() ? node.textValue()
                        : node.toString()).toList(), InjectRule.Target.REQUEST_JSON_PATH, "$..['" + name.replace("\\", "\\\\").replace("'", "\\'") + "']");
            }
            List<MatchResult> parts = parts(multipart, name, delimiter);
            if (!parts.isEmpty() && !multipart.chars().allMatch(c -> c <= 0xFF)) { // no longer one char per byte: the file would change
                send.missing().add(name + ": not replaced, the multipart body was decoded as text and its file bytes would change");
            } else {
                String value = use(send, name, parts.stream().map(MatchResult::group).toList(), null, name);
                if (value != null) for (MatchResult part : parts.reversed())
                    multipart = multipart.substring(0, part.start()) + value + multipart.substring(part.end());
            }
        }
        if (sending) send.used().forEach(value -> issued.computeIfPresent(value,
                (same, known) -> new Issued(known.first(), known.page(), known.names(), known.shared(), true, known.again())));
        List<String> replaced = distinct(send.replaced()), kept = distinct(send.kept());
        if (send.rules().isEmpty() && multipart.equals(body)) return new Applied(request, replaced, kept, distinct(send.missing()));
        RequestMutationResult result = injections.apply(send.rules(), Map.of(),
                new MutableHttpRequest(request.requestLine(), request.headers(), multipart));
        send.missing().addAll(result.problems());
        return new Applied(new MutableHttpRequest(result.requestLine(), result.headers(), result.body()), replaced, kept, distinct(send.missing()));
    }

    /** Values of the multipart fields called {@code name}; {@code delimiter} = the pattern before the next part, null = no multipart body. */
    private static List<MatchResult> parts(String body, String name, String delimiter) {
        if (delimiter == null) return List.of();
        // Possessive and at most 20 more part headers: an uploaded file can hold thousands of lines that look like one.
        return Pattern.compile("(?i)\\r\\n(?>Content-Disposition:[^\\r\\n]*;\\s*name=\"" + Pattern.quote(name)
                + "\")[^\\r\\n]*+\\r\\n(?:[^\\r\\n]+\\r\\n){0,20}+\\r\\n([^\\r\\n]*)(?=" + delimiter + ")").matcher(body).results().map(Part::new)
                .map(MatchResult.class::cast).toList();
    }

    /** Group 1 of a match, as a match of its own. */
    private record Part(MatchResult of) implements MatchResult {
        @Override public int start() { return of.start(1); }
        @Override public int start(int group) { return of.start(1); }
        @Override public int end() { return of.end(1); }
        @Override public int end(int group) { return of.end(1); }
        @Override public String group() { return of.group(1); }
        @Override public String group(int group) { return of.group(1); }
        @Override public int groupCount() { return 0; }
    }

    /**
     * Picks the token for one field, {@code values} = every value the request has for it. Adds its rules ({@code where} null = the caller
     * writes the value) and returns it, or null to leave the field.
     */
    private String use(Send send, String name, List<String> values, InjectRule.Target where, String selector) {
        if (values.isEmpty() || where != null && send.ruled().test(where, selector)) return null;
        if (values.stream().distinct().count() > 1) { // a rule writes all of them, and which one the server reads is what is being tested
            send.kept().add(name + " is there " + values.size() + " times with different values, left as written");
            return null;
        }
        String current = values.getFirst();
        if (current.contains("{{")) return null; // the user says where this value comes from
        if (current.isBlank()) { // no page sends one: the user is testing it
            send.kept().add(name + " left empty as written");
            return null;
        }
        Issued known = issued.get(current);
        // A token this session received and has not sent yet belongs to the page it came with: a newer page must not replace it.
        if (known != null && (send.browser() || !known.sent())) {
            send.used().add(current);
            Token newer = known.first().host().equals(send.host()) ? tokens.get(known.first()) : null;
            if (!send.browser() && newer != null && !newer.value().equals(current))
                send.kept().add(name + " kept: not sent yet, but " + path(newer.page()) + " brought a newer one; if this one is refused, send again");
            return null;
        }
        if (send.browser() && where == InjectRule.Target.REQUEST_QUERY_PARAMETER) { // links carry tokens of their own, which are not read
            send.kept().add(name + " in the query left as the browser wrote it");
            return null;
        }
        Token token;
        boolean many = any(reusable, send, name);
        if (known != null && (many || known.again() && !known.shared())) { // good for its action until its own page has a new one
            token = known.first().host().equals(send.host()) ? tokens.get(known.first()) : null;
            // Another page's token is another form's when they share a path; a script's (whole page, or a form of another path) is not.
            if (token == null || !token.page().equals(known.page()) && (many || path(known.first().form()).equals(path(send.path()))))
                token = new Token(current, known.page(), Map.of());
        } else token = newest(send, name);
        String cookie = CsrfFields.cookie(name);
        if (token == null && cookie != null) token = tokens.get(new Key(send.host(), key(cookie), "", "", true));
        if (token == null) {
            String own = cookie == null ? null : send.cookies().get(cookie);
            if (own != null && (own.equals(current) || percentDecoded(own).equals(current))) { // double submit: the server may need no more
                send.kept().add(name + " left as written: it equals the request's own " + cookie + " cookie and no token was seen yet");
                return null;
            }
            boolean others = tokens.keySet().stream().anyMatch(key -> !key.cookie() && key.host().equals(send.host())
                    && CsrfFields.sources(name).contains(key.name()));
            send.missing().add(name + (others ? ": the tokens seen on " + send.host() + " belong to other forms; open the page whose form posts to "
                    + path(send.path()) + " with this session first" : ": no token seen yet on " + send.host()
                    + "; open the page that has it with this session first")
                    + (unread.startsWith(send.host() + "/") ? " (" + unread + ")" : ""));
            return null;
        }
        String value = token.value();
        send.used().add(value);
        boolean sentBefore = issued.containsKey(value) && issued.get(value).sent();
        if (value.equals(current)) {
            if (sentBefore) send.kept().add(name + " kept: already sent once, and its page brought no newer one; reopen that page if it is one-time");
            return null;
        }
        send.replaced().add(name + " from " + path(token.page()) + (sentBefore ? " (already sent once; reopen the page if it is one-time)" : ""));
        if (where != null) send.rules().add(rule(name, where, selector, value));
        pair(send, name, token);
        return value;
    }

    /** The request's cookies that go with {@code token}: a token of one page with the cookie of another is refused. None is added. */
    private void pair(Send send, String name, Token token) {
        token.cookies().forEach((cookie, value) -> {
            if (send.ruled().test(InjectRule.Target.REQUEST_COOKIE, cookie)) return;
            String old = send.cookies().replace(cookie, value);
            if (old == null) send.kept().add("no " + cookie + " cookie in the request; the server may check " + name + " against it");
            if (old == null || old.equals(value)) return;
            send.rules().add(rule(cookie, InjectRule.Target.REQUEST_COOKIE, cookie, value));
            send.replaced().add("cookie " + cookie + " from " + path(token.page()) + ", which goes with " + name);
        });
    }

    /** Token of the form that posts here, else of a whole page, else a guess: of any other form; within each the newest. */
    private Token newest(Send send, String name) {
        List<String> sources = CsrfFields.sources(name);
        boolean perForm = any(this.perForm, send, name);
        Token form = null, page = null, other = null, last = null;
        int formRank = 0, otherRank = Integer.MAX_VALUE;
        for (Map.Entry<Key, Token> entry : tokens.entrySet()) {
            Key key = entry.getKey();
            int rank = sources.indexOf(key.name());
            if (key.cookie() || rank < 0 || !key.host().equals(send.host())) continue;
            last = entry.getValue();
            // Same path, and better with the same query (index.php?r=…) and method.
            int here = rank > 0 || key.form().isEmpty() || !path(key.form()).equals(path(send.path()))
                    || !key.method().isEmpty() && !key.method().equals(send.method()) ? -1
                    : (key.form().equals(send.path()) ? 2 : 0) + (key.method().isEmpty() ? 0 : 1);
            if (here >= 0) { if (here >= formRank) { form = last; formRank = here; } }
            else if (key.form().isEmpty()) page = last;
            else if (rank <= otherRank) { other = last; otherRank = rank; }
        }
        Token best = form != null ? form : page != null ? page : other;
        Issued known = best == null ? null : issued.get(best.value());
        // One token for the whole session: whatever came last replaced it, wherever it was.
        if (known != null && known.shared() && !perForm) return last;
        return best == other && (perForm || send.browser()) ? null : best; // the token in the request is a better guess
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

    /** As {@link #urlDecoded}, where '+' is a plus: paths, and cookies as JavaScript reads them. */
    private static String percentDecoded(String text) {
        return urlDecoded(text.replace("+", "%2B"));
    }

    private static String path(String target) {
        String path = target == null ? "" : target.split("[?#]", 2)[0];
        return path.isEmpty() ? "/" : path;
    }

    private static List<String> distinct(List<String> lines) {
        return lines.stream().distinct().toList();
    }
}
