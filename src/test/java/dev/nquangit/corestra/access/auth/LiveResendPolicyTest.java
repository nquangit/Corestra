package dev.nquangit.corestra.access.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class LiveResendPolicyTest {
    @Test
    void defaultsResendSafeMethodsAndIgnoreLogoutLikePaths() {
        LiveResendPolicy policy = LiveResendPolicy.defaults();
        assertTrue(policy.allowsResend("get"));
        assertTrue(policy.allowsResend("OPTIONS"));
        assertFalse(policy.allowsResend("POST"));
        for (String path : List.of("/api/logout", "/auth/Log-Out?x=1", "/signout", "/user/sign_off", "/oauth/revoke", "/logoff"))
            assertTrue(policy.ignores(path), path);
        assertFalse(policy.ignores("/api/login"));
        assertFalse(policy.ignores("/catalog"));
    }

    @Test
    void userValuesAreNormalisedAndWildcardAllowsEverything() {
        LiveResendPolicy policy = new LiveResendPolicy(List.of(" post ", "GET", "post", ""), "  ");
        assertEquals(List.of("POST", "GET"), policy.methods());
        assertFalse(policy.ignores("/logout"));
        assertTrue(new LiveResendPolicy(List.of("*"), null).allowsResend("DELETE"));
        assertFalse(new LiveResendPolicy(List.of(), null).allowsResend("GET"));
        assertThrows(IllegalArgumentException.class, () -> new LiveResendPolicy(null, "(unclosed"));
        assertThrows(IllegalArgumentException.class, () -> new LiveResendPolicy(List.of("GET /x"), null));
    }

    @Test
    void absentProviderFieldLoadsDefaultsAndRoundTrips() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        AuthProvider provider = new AuthProvider("p", "P", "", true, "", "", "", List.of(), List.of(), List.of(),
                null, AuthRetryPolicy.LOGIN_AND_RETRY_ONCE, 0L, null, List.of())
                .withLiveResend(new LiveResendPolicy(List.of("GET", "POST"), "(?i)bye"));
        AuthProvider copy = mapper.readValue(mapper.writeValueAsString(provider), AuthProvider.class);
        assertEquals(provider, copy);
        assertEquals(List.of("GET", "POST"), copy.withLiveExtractRules(List.of()).liveResend().methods());
        String legacy = mapper.writeValueAsString(provider).replaceAll(",?\"liveResend\":\\{[^}]*}", "");
        assertEquals(LiveResendPolicy.defaults(), mapper.readValue(legacy, AuthProvider.class).liveResend());
    }
}
