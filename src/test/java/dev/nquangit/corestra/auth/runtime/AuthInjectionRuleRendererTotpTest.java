package dev.nquangit.corestra.auth.runtime;

import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthInjectionLocation;
import dev.nquangit.corestra.auth.AuthInjectionMode;
import dev.nquangit.corestra.auth.AuthInjectionRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AuthInjectionRuleRendererTotpTest {
    @Test
    void listsTheSecretsOfEnabledProviderTotpPlaceholders() {
        AuthProvider provider = new AuthProvider("p", "Web", "", true, "", "", "", List.of(
                new AuthInjectionRule("otp", "OTP", true, AuthInjectionLocation.HEADER, "X-OTP",
                        "{{ totp:auth.otp | upper }}", AuthInjectionMode.OVERRIDE),
                new AuthInjectionRule("off", "Off", false, AuthInjectionLocation.HEADER, "X-Off",
                        "{{totp:auth.other}}", AuthInjectionMode.OVERRIDE)),
                List.of(), List.of(), AuthFallbackPolicy.LOGIN_ONLY, AuthRetryPolicy.NO_RETRY, 300L);
        AuthProfile alice = new AuthProfile("alice", "Alice", "USER", "p", Map.of(),
                new AuthState(Map.of("otp", "SECRET1", "other", "SECRET2"), Map.of(), Map.of(), 0, 0), true);

        assertEquals(List.of("SECRET1"), AuthInjectionRuleRenderer.totpSecrets(alice, provider));
        assertEquals(List.of(), AuthInjectionRuleRenderer.totpSecrets(alice, null));
    }
}
