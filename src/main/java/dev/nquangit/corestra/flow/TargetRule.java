package dev.nquangit.corestra.flow;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.nquangit.corestra.flow.rule.InjectValueTemplate;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Where a step connects, which Host header it sends and which TLS SNI it uses. Flow-level rules
 * ({@link FlowRuleSet#targetRules()}) apply to steps whose template origin they {@linkplain #matches match};
 * a step's own rule replaces them ({@link FlowStepEffective}). Text fields are templates rendered at send
 * time: {@code {{var}}}, {@code {{var | transform}}} and, for a {@code re:} match, {@code $1}..{@code $9}.
 *
 * @param id          stable rule id (flow-level exclusions are keyed by it)
 * @param name        display name
 * @param enabled     whether the rule applies
 * @param match       flow level only: blank or {@code *} = any; {@code re:REGEX} on the host (or host:port);
 *                    otherwise a case-insensitive glob on the host (or host:port)
 * @param connectTo   blank = keep the template origin; otherwise {@code scheme://host[:port]} or a full URL
 * @param pathFromUrl take path and query from {@code connectTo} (a full URL) instead of the template
 * @param hostMode    Host header choice
 * @param host        custom Host value ({@link HostMode#CUSTOM})
 * @param sniMode     SNI choice
 * @param sni         custom SNI ({@link SniMode#CUSTOM})
 */
public record TargetRule(
        @JsonProperty("id") String id,
        @JsonProperty("name") String name,
        @JsonProperty("enabled") boolean enabled,
        @JsonProperty("match") String match,
        @JsonProperty("connectTo") String connectTo,
        @JsonProperty("pathFromUrl") boolean pathFromUrl,
        @JsonProperty("hostMode") HostMode hostMode,
        @JsonProperty("host") String host,
        @JsonProperty("sniMode") SniMode sniMode,
        @JsonProperty("sni") String sni) {

    /** Host header choices. */
    public enum HostMode {
        /** Host header = the (new) connect authority. */
        FOLLOW_CONNECT,
        /** Keep the template's Host header. */
        KEEP,
        /** Use {@link #host()}. */
        CUSTOM
    }

    /** SNI choices. */
    public enum SniMode {
        /** Burp's default: the connect host. */
        DEFAULT,
        /** The Host header without its port. */
        FOLLOW_HOST,
        /** Use {@link #sni()}. */
        CUSTOM
    }

    /** Result of {@link #resolve}: the retargeted template (Host header included when it differs) and the SNI or null. */
    public record Resolved(StoredRequestTemplate template, String sni) { }

    private static final Pattern GROUP = Pattern.compile("\\$(\\d)");

    /** Normalizes text fields and modes. */
    public TargetRule {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("target rule id is required");
        name = name == null ? "" : name.strip();
        match = match == null ? "" : match.strip();
        connectTo = connectTo == null ? "" : connectTo.strip();
        hostMode = hostMode == null ? HostMode.FOLLOW_CONNECT : hostMode;
        host = host == null ? "" : host.strip();
        sniMode = sniMode == null ? SniMode.DEFAULT : sniMode;
        sni = sni == null ? "" : sni.strip();
    }

    /** Copy with another enabled flag. */
    public TargetRule withEnabled(boolean value) {
        return new TargetRule(id, name, value, match, connectTo, pathFromUrl, hostMode, host, sniMode, sni);
    }

    /** Copy with another id (paste, duplicate). */
    public TargetRule withId(String value) {
        return new TargetRule(value, name, enabled, match, connectTo, pathFromUrl, hostMode, host, sniMode, sni);
    }

    /** Variable keys the templates reference, in order. */
    @JsonIgnore
    public List<String> variableKeys() {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        for (String text : new String[]{connectTo, hostMode == HostMode.CUSTOM ? host : "", sniMode == SniMode.CUSTOM ? sni : ""}) {
            try { keys.addAll(InjectValueTemplate.variableKeys(text)); } catch (IllegalArgumentException ignored) { }
        }
        return List.copyOf(keys);
    }

    /** Whether the match applies to {@code template}'s origin. */
    public boolean matches(StoredRequestTemplate template) {
        return groups(template) != null;
    }

    /** Checks the match pattern; returns an error message or null. */
    public String validate() {
        if (match.startsWith("re:")) {
            try { Pattern.compile(match.substring(3)); } catch (PatternSyntaxException e) { return "invalid match regex: " + e.getDescription(); }
        }
        return null;
    }

    /** Match groups ($0..$n) for the template, or null when the rule does not match. */
    private List<String> groups(StoredRequestTemplate template) {
        String hostOnly = template.host();
        String hostPort = template.host() + ":" + template.port();
        if (match.isEmpty() || match.equals("*")) return List.of(hostOnly);
        if (match.startsWith("re:")) {
            Pattern pattern;
            try { pattern = Pattern.compile(match.substring(3), Pattern.CASE_INSENSITIVE); }
            catch (PatternSyntaxException e) { return null; }
            for (String candidate : List.of(hostOnly, hostPort)) {
                Matcher m = pattern.matcher(candidate);
                if (m.find()) {
                    List<String> out = new ArrayList<>();
                    for (int i = 0; i <= m.groupCount(); i++) out.add(Objects.requireNonNullElse(m.group(i), ""));
                    return out;
                }
            }
            return null;
        }
        Pattern glob = Pattern.compile(("\\Q" + match.replace("*", "\\E.*\\Q") + "\\E").replace("\\Q\\E", ""),
                Pattern.CASE_INSENSITIVE);
        String candidate = match.contains(":") ? hostPort : hostOnly;
        return glob.matcher(candidate).matches() ? List.of(candidate) : null;
    }

    /**
     * Renders the rule against {@code template} and run variables.
     *
     * @throws IllegalArgumentException when a variable is missing, a transform fails or a value is invalid;
     *                                  the message never echoes rendered values
     */
    public Resolved resolve(StoredRequestTemplate template, Map<String, String> variables) {
        List<String> groups = groups(template);
        if (groups == null) groups = List.of(template.host());
        String scheme = template.scheme().toLowerCase(Locale.ROOT);
        String connectHost = template.host();
        int port = template.port();
        String path = template.pathAndQuery();
        if (!connectTo.isEmpty()) {
            String rendered = render(connectTo, groups, variables, "Connect to");
            URI uri = parse(rendered.contains("://") ? rendered : scheme + "://" + rendered);
            scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            connectHost = uri.getHost();
            port = uri.getPort() > 0 ? uri.getPort() : scheme.equals("https") ? 443 : 80;
            if (pathFromUrl) {
                String rawPath = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
                path = uri.getRawQuery() == null ? rawPath : rawPath + "?" + uri.getRawQuery();
            }
        }
        List<String> headers = new ArrayList<>();
        String originalHost = null;
        for (String line : template.headerLines()) {
            if (line.regionMatches(true, 0, "Host:", 0, 5)) {
                if (originalHost == null) originalHost = line.substring(5).strip();
            } else headers.add(line);
        }
        if (originalHost == null) originalHost = template.authority();
        StoredRequestTemplate retargeted = template.with(template.method(), scheme, connectHost, port, path,
                headers, template.body());
        String hostHeader = switch (hostMode) {
            case FOLLOW_CONNECT -> retargeted.authority();
            case KEEP -> originalHost;
            case CUSTOM -> requireSafe(render(host, groups, variables, "Host header"), "Host header");
        };
        if (hostHeader.isEmpty()) throw new IllegalArgumentException("target rule: Host header is empty");
        if (!hostHeader.equals(retargeted.authority())) {
            List<String> withHost = new ArrayList<>();
            withHost.add("Host: " + hostHeader);
            withHost.addAll(headers);
            retargeted = template.with(template.method(), scheme, connectHost, port, path, withHost, template.body());
        }
        String serverName = switch (sniMode) {
            case DEFAULT -> null;
            case FOLLOW_HOST -> stripPort(hostHeader);
            case CUSTOM -> requireSafe(render(sni, groups, variables, "SNI"), "SNI");
        };
        if (serverName != null && (serverName.isEmpty() || serverName.chars().anyMatch(c -> c <= ' ' || c == '/' || c == ':')))
            throw new IllegalArgumentException("target rule: SNI must be a host name without port");
        if (serverName != null && !"https".equals(scheme))
            throw new IllegalArgumentException("target rule: SNI needs an https target");
        return new Resolved(retargeted, serverName);
    }

    private static String render(String text, List<String> groups, Map<String, String> variables, String field) {
        Matcher m = GROUP.matcher(text);
        StringBuilder withGroups = new StringBuilder();
        while (m.find()) {
            int index = Integer.parseInt(m.group(1));
            m.appendReplacement(withGroups, Matcher.quoteReplacement(index < groups.size() ? groups.get(index) : m.group()));
        }
        m.appendTail(withGroups);
        try {
            return InjectValueTemplate.render(withGroups.toString(), variables).strip();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("target rule " + field + ": " + e.getMessage(), e);
        }
    }

    private static URI parse(String value) {
        requireSafe(value, "Connect to");
        URI uri;
        try { uri = new URI(value); } catch (URISyntaxException e) {
            throw new IllegalArgumentException("target rule: Connect to is not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https"))
            throw new IllegalArgumentException("target rule: Connect to must be http or https");
        if (uri.getHost() == null || uri.getHost().isBlank())
            throw new IllegalArgumentException("target rule: Connect to has no host");
        if (uri.getPort() == 0 || uri.getPort() > 65535)
            throw new IllegalArgumentException("target rule: Connect to port must be 1-65535");
        return uri;
    }

    /** Values may come from responses: no CR/LF or other control characters (header injection). */
    private static String requireSafe(String value, String field) {
        if (value.chars().anyMatch(c -> c < 0x20 || c == 0x7f))
            throw new IllegalArgumentException("target rule: " + field + " contains control characters");
        return value;
    }

    private static String stripPort(String authority) {
        int colon = authority.lastIndexOf(':');
        return colon < 0 ? authority : authority.substring(0, colon);
    }
}
