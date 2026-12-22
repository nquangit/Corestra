package dev.nquangit.corestra.persistence;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.nquangit.corestra.shadow.ShadowDecider;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Which live Burp traffic gets {@code {{profile.*}}} filled in. Proxy is off by default and always limited to hosts: any
 * page or app using the proxy can write a placeholder into a request to a host of its own.
 *
 * @param repeater fill Repeater requests
 * @param intruder fill Intruder requests
 * @param proxy fill Proxy traffic to {@code proxyScope}
 * @param proxyScope which hosts count for Proxy
 * @param hosts host names for {@link Scope#HOSTS} ({@code *.example.com} also matches subdomains)
 */
public record ProfileVariableConfig(boolean repeater, boolean intruder, boolean proxy, Scope proxyScope, List<String> hosts) {
    /** Hosts Proxy traffic may be filled for. */
    public enum Scope { BURP_TARGET_SCOPE, HOSTS }

    public ProfileVariableConfig {
        proxyScope = Objects.requireNonNullElse(proxyScope, Scope.BURP_TARGET_SCOPE);
        hosts = Objects.requireNonNullElse(hosts, List.<String>of()).stream().filter(Objects::nonNull)
                .map(host -> host.strip().toLowerCase(Locale.ROOT)).filter(host -> !host.isEmpty()).distinct().toList();
    }

    @JsonCreator
    static ProfileVariableConfig fromJson(@JsonProperty("repeater") Boolean repeater, @JsonProperty("intruder") Boolean intruder,
                                          @JsonProperty("proxy") boolean proxy, @JsonProperty("proxyScope") Scope proxyScope,
                                          @JsonProperty("hosts") List<String> hosts) {
        return new ProfileVariableConfig(repeater == null || repeater, intruder == null || intruder, proxy, proxyScope, hosts);
    }

    /** Repeater and Intruder on, Proxy off. */
    public static ProfileVariableConfig defaults() {
        return new ProfileVariableConfig(true, true, false, Scope.BURP_TARGET_SCOPE, List.of());
    }

    public ProfileVariableConfig withProxy(boolean on) {
        return new ProfileVariableConfig(repeater, intruder, on, proxyScope, hosts);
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

    /** "Burp target scope", or the host list. */
    public String scopeText() {
        if (proxyScope == Scope.BURP_TARGET_SCOPE) return "Burp target scope";
        return hosts.isEmpty() ? "no host yet" : String.join(", ", hosts);
    }
}
