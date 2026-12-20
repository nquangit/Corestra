package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthKeepAliveConfig;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProviderCardRendererTest {
    @Test
    void kindUsesTheMostSpecificConfiguredInjection() {
        assertEquals(ProviderCardRenderer.Kind.SIGV4,
                ProviderCardRenderer.kind(provider(rule(AuthInjectionLocation.AWS_SIGV4, ""))));
        assertEquals(ProviderCardRenderer.Kind.TOKEN,
                ProviderCardRenderer.kind(provider(rule(AuthInjectionLocation.HEADER, "authorization"))));
        assertEquals(ProviderCardRenderer.Kind.COOKIE,
                ProviderCardRenderer.kind(provider(rule(AuthInjectionLocation.COOKIE, "SID"))));
        assertEquals(ProviderCardRenderer.Kind.FLOW, ProviderCardRenderer.kind(provider()));
    }

    private static AuthProvider provider(AuthInjectionRule... rules) {
        return new AuthProvider("provider", "Provider", "", true, "", "", "", List.of(rules),
                List.of(), List.of(), AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY, 0L,
                AuthKeepAliveConfig.disabled());
    }

    private static AuthInjectionRule rule(AuthInjectionLocation location, String target) {
        return new AuthInjectionRule("rule-" + location, "Rule", true, location, target, "value",
                AuthInjectionMode.OVERRIDE);
    }
}
