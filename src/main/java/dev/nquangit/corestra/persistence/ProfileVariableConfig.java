package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.shadow.ShadowDecider;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which live Burp traffic gets {@code {{profile.*}}} filled in, and the master switch for every variable in Proxy traffic.
 * Proxy is off by default and always limited to hosts: any page or app using the proxy can write a placeholder into a
 * request to a host of its own.
 *
 * @param repeater fill Repeater requests
 * @param intruder fill Intruder requests
 * @param proxy render variables in Proxy traffic to {@code proxyScope}, those of {@code proxyVariables} only
 * @param proxyScope which hosts count for Proxy
 * @param hosts host names for {@link Scope#HOSTS} ({@code *.example.com} also matches subdomains)
 * @param proxyVariables the kinds the Proxy switch covers; null = all
 */
public record ProfileVariableConfig(boolean repeater, boolean intruder, boolean proxy, Scope proxyScope, List<String> hosts,
                                    Set<Variable> proxyVariables) {
    /** Hosts Proxy traffic may be filled for. */
    public enum Scope { BURP_TARGET_SCOPE, HOSTS }

    /** A kind of variable, by the first part of its key. */
    public enum Variable {
        PROFILE, CREDENTIALS, AUTH, SESSION, RUNTIME;

        /** "Profile". */
        public String label() {
            return name().charAt(0) + name().substring(1).toLowerCase(Locale.ROOT);
        }
    }

    public ProfileVariableConfig {
        proxyVariables = Collections.unmodifiableSet((proxyVariables == null ? EnumSet.allOf(Variable.class) : proxyVariables).stream()
                .filter(Objects::nonNull).collect(Collectors.toCollection(() -> EnumSet.noneOf(Variable.class))));
        proxyScope = Objects.requireNonNullElse(proxyScope, Scope.BURP_TARGET_SCOPE);
        hosts = Objects.requireNonNullElse(hosts, List.<String>of()).stream().filter(Objects::nonNull)
                .map(host -> host.strip().toLowerCase(Locale.ROOT)).filter(host -> !host.isEmpty()).distinct().toList();
    }

    /** Every kind of variable in Proxy. */
    public ProfileVariableConfig(boolean repeater, boolean intruder, boolean proxy, Scope proxyScope, List<String> hosts) {
        this(repeater, intruder, proxy, proxyScope, hosts, null);
    }

    @JsonCreator
    static ProfileVariableConfig fromJson(@JsonProperty("repeater") Boolean repeater, @JsonProperty("intruder") Boolean intruder,
                                          @JsonProperty("proxy") boolean proxy, @JsonProperty("proxyScope") Scope proxyScope,
                                          @JsonProperty("hosts") List<String> hosts,
                                          @JsonProperty("proxyVariables") Set<String> proxyVariables) {
        return new ProfileVariableConfig(repeater == null || repeater, intruder == null || intruder, proxy, proxyScope, hosts,
                proxyVariables == null ? null : proxyVariables.stream().map(ProfileVariableConfig::kindOf)
                        .filter(Objects::nonNull).collect(Collectors.toSet()));
    }

    /** A kind saved by a newer Corestra is left out: it must not cost the project its other settings. */
    private static Variable kindOf(String name) {
        try {
            return Variable.valueOf(String.valueOf(name));
        } catch (IllegalArgumentException unknown) {
            CorestraLog.warn(CorestraLog.Area.STORAGE, "Project settings", "Left out unknown kind of variable in Proxy '" + name
                    + "' (saved by a newer Corestra?)", "");
            return null;
        }
    }

    /** Repeater and Intruder on, Proxy off. */
    public static ProfileVariableConfig defaults() {
        return new ProfileVariableConfig(true, true, false, Scope.BURP_TARGET_SCOPE, List.of());
    }

    public ProfileVariableConfig withProxy(boolean on) {
        return new ProfileVariableConfig(repeater, intruder, on, proxyScope, hosts, proxyVariables);
    }

    /** Whether a live request of {@code tool} (Burp's tool type name) to {@code host} gets its placeholders filled. */
    public boolean allows(String tool, boolean inBurpScope, String host) {
        return switch (Objects.requireNonNullElse(tool, "").toUpperCase(Locale.ROOT)) {
            case "REPEATER" -> repeater;
            case "INTRUDER" -> intruder;
            case "PROXY" -> proxy && (proxyScope == Scope.HOSTS ? ShadowDecider.hostMatches(hosts, host) : inBurpScope);
            default -> false;
        };
    }

    /**
     * The kind that keeps {@code key} out of Proxy requests, or null. {@code profile.alice.credentials.password} is a
     * profile and a credentials variable: it needs both.
     */
    public Variable leftOut(String key) {
        String[] parts = key.split("\\.", 4); // a profile's name has no dot
        for (String part : parts[0].equals("profile") && parts.length > 2 ? List.of(parts[0], parts[2]) : List.of(parts[0])) {
            for (Variable kind : Variable.values()) {
                if (kind.name().equalsIgnoreCase(part) && !proxyVariables.contains(kind)) return kind;
            }
        }
        return null;
    }

    /** {@link #scopeText}, with the kinds when it is not every one: "Burp target scope: Profile, Auth". */
    public String proxyText() {
        return scopeText() + (proxyVariables.size() == Variable.values().length ? "" : ": " + (proxyVariables.isEmpty()
                ? "no variable picked" : proxyVariables.stream().map(Variable::label).collect(Collectors.joining(", "))));
    }

    /** "Burp target scope", or the host list. */
    public String scopeText() {
        if (proxyScope == Scope.BURP_TARGET_SCOPE) return "Burp target scope";
        return hosts.isEmpty() ? "no host yet" : String.join(", ", hosts);
    }
}
