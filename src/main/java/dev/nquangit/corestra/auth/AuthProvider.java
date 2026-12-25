package dev.nquangit.corestra.auth;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.http.csrf.CsrfFields;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Describes a configured authentication provider for future login, refresh, and validation flows.
 */
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
public final class AuthProvider {
    /** Default time for reusing auth state when a flow does not extract an expiry. */
    public static final long DEFAULT_STATE_TTL_SECONDS = 300L;
    /** Maximum configurable fallback state lifetime. */
    public static final long MAX_STATE_TTL_SECONDS = 86_400L;
    private final String id;
    private final String name;
    private final String description;
    private final boolean enabled;
    private final String loginFlowId;
    private final String refreshFlowId;
    private final String validateFlowId;
    private final List<AuthInjectionRule> injectionRules;
    private final List<AuthSuccessRule> successRules;
    private final List<AuthFailureRule> failureRules;
    private final AuthFallbackPolicy fallbackPolicy;
    private final AuthRetryPolicy targetRetryPolicy;
    private final long stateTtlSeconds;
    private final AuthKeepAliveConfig keepAlive;
    private final List<ExtractRule> liveExtractRules;
    private final LiveResendPolicy liveResend;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private final AuthWhoami whoami;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
    private final boolean archived;
    private final CsrfFields csrf;

    /**
     * Creates an auth provider configuration.
     *
     * @param id stable provider identifier
     * @param name display name
     * @param description optional description
     * @param enabled whether this provider is enabled
     * @param loginFlowId referenced login flow id
     * @param refreshFlowId referenced refresh flow id
     * @param validateFlowId referenced validate flow id
     * @param injectionRules configured injection rules
     * @param successRules configured success rules
     * @param failureRules configured failure rules
     * @param fallbackPolicy future fallback policy
     * @param targetRetryPolicy future target retry policy
     */
    public AuthProvider(
            @JsonProperty("id") String id,
            @JsonProperty("name") String name,
            @JsonProperty("description") String description,
            @JsonProperty("enabled") boolean enabled,
            @JsonProperty("loginFlowId") String loginFlowId,
            @JsonProperty("refreshFlowId") String refreshFlowId,
            @JsonProperty("validateFlowId") String validateFlowId,
            @JsonProperty("injectionRules") List<AuthInjectionRule> injectionRules,
            @JsonProperty("successRules") List<AuthSuccessRule> successRules,
            @JsonProperty("failureRules") List<AuthFailureRule> failureRules,
            @JsonProperty("fallbackPolicy") AuthFallbackPolicy fallbackPolicy,
            @JsonProperty("targetRetryPolicy") AuthRetryPolicy targetRetryPolicy) {
        this(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId,
                injectionRules, successRules, failureRules, fallbackPolicy, targetRetryPolicy,
                DEFAULT_STATE_TTL_SECONDS);
    }

    /** Creates an auth provider configuration with a fallback state lifetime. */
    public AuthProvider(
            @JsonProperty("id") String id,
            @JsonProperty("name") String name,
            @JsonProperty("description") String description,
            @JsonProperty("enabled") boolean enabled,
            @JsonProperty("loginFlowId") String loginFlowId,
            @JsonProperty("refreshFlowId") String refreshFlowId,
            @JsonProperty("validateFlowId") String validateFlowId,
            @JsonProperty("injectionRules") List<AuthInjectionRule> injectionRules,
            @JsonProperty("successRules") List<AuthSuccessRule> successRules,
            @JsonProperty("failureRules") List<AuthFailureRule> failureRules,
            @JsonProperty("fallbackPolicy") AuthFallbackPolicy fallbackPolicy,
            @JsonProperty("targetRetryPolicy") AuthRetryPolicy targetRetryPolicy,
            @JsonProperty("stateTtlSeconds") Long stateTtlSeconds) {
        this(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId,
                injectionRules, successRules, failureRules, fallbackPolicy, targetRetryPolicy,
                stateTtlSeconds, AuthKeepAliveConfig.disabled());
    }

    /** Creates a provider with optional independent keep-alive configuration. */
    public AuthProvider(
            String id, String name, String description, boolean enabled,
            String loginFlowId, String refreshFlowId, String validateFlowId,
            List<AuthInjectionRule> injectionRules, List<AuthSuccessRule> successRules,
            List<AuthFailureRule> failureRules, AuthFallbackPolicy fallbackPolicy,
            AuthRetryPolicy targetRetryPolicy, Long stateTtlSeconds, AuthKeepAliveConfig keepAlive) {
        this(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId, injectionRules,
                successRules, failureRules, fallbackPolicy, targetRetryPolicy, stateTtlSeconds, keepAlive, List.of());
    }

    /**
     * Creates a provider with live extraction rules: run on Session Handler responses of linked users,
     * each match is stored as {@code auth.<targetVariableName>} of that user.
     */
    public AuthProvider(
            @JsonProperty("id") String id, @JsonProperty("name") String name,
            @JsonProperty("description") String description, @JsonProperty("enabled") boolean enabled,
            @JsonProperty("loginFlowId") String loginFlowId, @JsonProperty("refreshFlowId") String refreshFlowId,
            @JsonProperty("validateFlowId") String validateFlowId,
            @JsonProperty("injectionRules") List<AuthInjectionRule> injectionRules,
            @JsonProperty("successRules") List<AuthSuccessRule> successRules,
            @JsonProperty("failureRules") List<AuthFailureRule> failureRules,
            @JsonProperty("fallbackPolicy") AuthFallbackPolicy fallbackPolicy,
            @JsonProperty("targetRetryPolicy") AuthRetryPolicy targetRetryPolicy,
            @JsonProperty("stateTtlSeconds") Long stateTtlSeconds,
            @JsonProperty("keepAlive") AuthKeepAliveConfig keepAlive,
            @JsonProperty("liveExtractRules") List<ExtractRule> liveExtractRules) {
        this(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId, injectionRules,
                successRules, failureRules, fallbackPolicy, targetRetryPolicy, stateTtlSeconds, keepAlive,
                liveExtractRules, LiveResendPolicy.defaults());
    }

    /**
     * Creates a provider with a live resend policy: which live requests the Session Handler may resend after
     * re-login, and which never trigger re-login (absent = {@link LiveResendPolicy#defaults()}).
     */
    public AuthProvider(
            String id, String name, String description, boolean enabled,
            String loginFlowId, String refreshFlowId, String validateFlowId,
            List<AuthInjectionRule> injectionRules, List<AuthSuccessRule> successRules,
            List<AuthFailureRule> failureRules, AuthFallbackPolicy fallbackPolicy,
            AuthRetryPolicy targetRetryPolicy, Long stateTtlSeconds, AuthKeepAliveConfig keepAlive,
            List<ExtractRule> liveExtractRules, LiveResendPolicy liveResend) {
        this(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId, injectionRules,
                successRules, failureRules, fallbackPolicy, targetRetryPolicy, stateTtlSeconds, keepAlive,
                liveExtractRules, liveResend, null);
    }

    /** Creates a provider with an optional whoami check (null = none: the Access actor check uses the validate flow). */
    public AuthProvider(
            String id, String name, String description, boolean enabled,
            String loginFlowId, String refreshFlowId, String validateFlowId,
            List<AuthInjectionRule> injectionRules, List<AuthSuccessRule> successRules,
            List<AuthFailureRule> failureRules, AuthFallbackPolicy fallbackPolicy,
            AuthRetryPolicy targetRetryPolicy, Long stateTtlSeconds, AuthKeepAliveConfig keepAlive,
            List<ExtractRule> liveExtractRules, LiveResendPolicy liveResend, AuthWhoami whoami) {
        this(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId, injectionRules,
                successRules, failureRules, fallbackPolicy, targetRetryPolicy, stateTtlSeconds, keepAlive,
                liveExtractRules, liveResend, whoami, false, null);
    }

    /**
     * Creates a provider that may be archived (it and its Auth Profiles are set aside, everything kept; absent = in use) and
     * may replace CSRF tokens in requests (absent = off).
     */
    @JsonCreator
    public AuthProvider(
            @JsonProperty("id") String id, @JsonProperty("name") String name,
            @JsonProperty("description") String description, @JsonProperty("enabled") boolean enabled,
            @JsonProperty("loginFlowId") String loginFlowId, @JsonProperty("refreshFlowId") String refreshFlowId,
            @JsonProperty("validateFlowId") String validateFlowId,
            @JsonProperty("injectionRules") List<AuthInjectionRule> injectionRules,
            @JsonProperty("successRules") List<AuthSuccessRule> successRules,
            @JsonProperty("failureRules") List<AuthFailureRule> failureRules,
            @JsonProperty("fallbackPolicy") AuthFallbackPolicy fallbackPolicy,
            @JsonProperty("targetRetryPolicy") AuthRetryPolicy targetRetryPolicy,
            @JsonProperty("stateTtlSeconds") Long stateTtlSeconds,
            @JsonProperty("keepAlive") AuthKeepAliveConfig keepAlive,
            @JsonProperty("liveExtractRules") List<ExtractRule> liveExtractRules,
            @JsonProperty("liveResend") LiveResendPolicy liveResend,
            @JsonProperty("whoami") AuthWhoami whoami,
            @JsonProperty("archived") boolean archived,
            @JsonProperty("csrf") CsrfFields csrf) {
        this.csrf = Objects.requireNonNullElseGet(csrf, CsrfFields::disabled);
        this.archived = archived;
        this.whoami = whoami;
        this.id = normalizeRequiredText(id, "id");
        this.name = normalizeRequiredText(name, "name");
        this.description = normalizeOptionalText(description);
        this.enabled = enabled;
        this.loginFlowId = normalizeOptionalText(loginFlowId);
        this.refreshFlowId = normalizeOptionalText(refreshFlowId);
        this.validateFlowId = normalizeOptionalText(validateFlowId);
        this.injectionRules = copyList(injectionRules, "injectionRules");
        this.successRules = copyList(successRules, "successRules");
        this.failureRules = copyList(failureRules, "failureRules");
        this.fallbackPolicy = Objects.requireNonNullElse(fallbackPolicy, AuthFallbackPolicy.MANUAL_ONLY);
        this.targetRetryPolicy = Objects.requireNonNullElse(targetRetryPolicy, AuthRetryPolicy.NO_RETRY);
        long ttl = stateTtlSeconds == null ? DEFAULT_STATE_TTL_SECONDS : stateTtlSeconds;
        if (ttl < 0L || ttl > MAX_STATE_TTL_SECONDS) {
            throw new IllegalArgumentException("stateTtlSeconds must be between 0 and " + MAX_STATE_TTL_SECONDS);
        }
        this.stateTtlSeconds = ttl;
        this.keepAlive = Objects.requireNonNullElseGet(keepAlive, AuthKeepAliveConfig::disabled);
        this.liveExtractRules = copyList(liveExtractRules, "liveExtractRules");
        this.liveResend = Objects.requireNonNullElseGet(liveResend, LiveResendPolicy::defaults);
    }

    /**
     * Returns the stable provider identifier.
     *
     * @return stable provider identifier
     */
    public String id() {
        return id;
    }

    /**
     * Returns the display name.
     *
     * @return display name
     */
    public String name() {
        return name;
    }

    /**
     * Returns the optional description.
     *
     * @return description, or an empty string
     */
    public String description() {
        return description;
    }

    /**
     * Returns whether this provider is enabled.
     *
     * @return whether this provider is enabled
     */
    public boolean enabled() {
        return enabled;
    }

    /**
     * Returns the referenced login flow id.
     *
     * @return login flow id, or an empty string
     */
    public String loginFlowId() {
        return loginFlowId;
    }

    /**
     * Returns the referenced refresh flow id.
     *
     * @return refresh flow id, or an empty string
     */
    public String refreshFlowId() {
        return refreshFlowId;
    }

    /**
     * Returns the referenced validate flow id.
     *
     * @return validate flow id, or an empty string
     */
    public String validateFlowId() {
        return validateFlowId;
    }

    /**
     * Returns configured injection rules.
     *
     * @return immutable injection rules
     */
    public List<AuthInjectionRule> injectionRules() {
        return injectionRules;
    }

    /**
     * Returns configured success rules.
     *
     * @return immutable success rules
     */
    public List<AuthSuccessRule> successRules() {
        return successRules;
    }

    /**
     * Returns configured failure rules.
     *
     * @return immutable failure rules
     */
    public List<AuthFailureRule> failureRules() {
        return failureRules;
    }

    /**
     * Returns the future fallback policy.
     *
     * @return fallback policy
     */
    public AuthFallbackPolicy fallbackPolicy() {
        return fallbackPolicy;
    }

    /**
     * Returns the future target retry policy.
     *
     * @return target retry policy
     */
    public AuthRetryPolicy targetRetryPolicy() {
        return targetRetryPolicy;
    }

    /** Returns the fallback auth-state lifetime in seconds. */
    public long stateTtlSeconds() {
        return stateTtlSeconds;
    }

    /** Returns the optional keep-alive flow and its independent outcome rules. */
    public AuthKeepAliveConfig keepAlive() {
        return keepAlive;
    }

    /** Returns extraction rules applied to linked users' live Session Handler responses. */
    public List<ExtractRule> liveExtractRules() {
        return liveExtractRules;
    }

    /** State keys (without {@code auth.}) the enabled live extraction rules write. */
    public java.util.Set<String> liveExtractKeys() {
        return AuthState.normalizeVariables(liveExtractRules.stream().filter(ExtractRule::enabled)
                .collect(java.util.stream.Collectors.toMap(ExtractRule::targetVariableName, rule -> "", (a, b) -> a))).keySet();
    }

    /** Returns a copy with other live extraction rules. */
    public AuthProvider withLiveExtractRules(List<ExtractRule> rules) {
        return new AuthProvider(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId,
                injectionRules, successRules, failureRules, fallbackPolicy, targetRetryPolicy, stateTtlSeconds,
                keepAlive, rules, liveResend, whoami, archived, csrf);
    }

    /** Returns the whoami check, or null when the provider has none. */
    public AuthWhoami whoami() {
        return whoami;
    }

    /** Returns a copy with another whoami check (null = none). */
    public AuthProvider withWhoami(AuthWhoami check) {
        return new AuthProvider(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId,
                injectionRules, successRules, failureRules, fallbackPolicy, targetRetryPolicy, stateTtlSeconds,
                keepAlive, liveExtractRules, liveResend, check, archived, csrf);
    }

    /** Returns a copy with other failure ("session lost") rules. */
    public AuthProvider withFailureRules(List<AuthFailureRule> rules) {
        return new AuthProvider(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId,
                injectionRules, successRules, rules, fallbackPolicy, targetRetryPolicy, stateTtlSeconds,
                keepAlive, liveExtractRules, liveResend, whoami, archived, csrf);
    }

    /** Returns what the Session Handler may resend after a live re-login. */
    public LiveResendPolicy liveResend() {
        return liveResend;
    }

    /** Returns a copy with another live resend policy. */
    public AuthProvider withLiveResend(LiveResendPolicy policy) {
        return new AuthProvider(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId,
                injectionRules, successRules, failureRules, fallbackPolicy, targetRetryPolicy, stateTtlSeconds,
                keepAlive, liveExtractRules, policy, whoami, archived, csrf);
    }

    /** Whether the user archived this provider: it and its Auth Profiles are out of use and hidden. */
    public boolean archived() {
        return archived;
    }

    /** Returns a copy with the archived flag set or cleared; everything else is kept. */
    public AuthProvider withArchived(boolean value) {
        return value == archived ? this : new AuthProvider(id, name, description, enabled, loginFlowId, refreshFlowId,
                validateFlowId, injectionRules, successRules, failureRules, fallbackPolicy, targetRetryPolicy,
                stateTtlSeconds, keepAlive, liveExtractRules, liveResend, whoami, value, csrf);
    }

    /** Which request fields carry a CSRF token, and whether Session Handler and Manual Testing keep them fresh. */
    public CsrfFields csrf() {
        return csrf;
    }

    /** Returns a copy with other CSRF fields. */
    public AuthProvider withCsrf(CsrfFields fields) {
        return new AuthProvider(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId,
                injectionRules, successRules, failureRules, fallbackPolicy, targetRetryPolicy, stateTtlSeconds,
                keepAlive, liveExtractRules, liveResend, whoami, archived, fields);
    }

    /**
     * Compares this provider to another object.
     *
     * @param other the candidate object
     * @return true when the objects are equal
     */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AuthProvider that)) {
            return false;
        }
        return enabled == that.enabled
                && archived == that.archived
                && stateTtlSeconds == that.stateTtlSeconds
                && Objects.equals(id, that.id)
                && Objects.equals(name, that.name)
                && Objects.equals(description, that.description)
                && Objects.equals(loginFlowId, that.loginFlowId)
                && Objects.equals(refreshFlowId, that.refreshFlowId)
                && Objects.equals(validateFlowId, that.validateFlowId)
                && Objects.equals(injectionRules, that.injectionRules)
                && Objects.equals(successRules, that.successRules)
                && Objects.equals(failureRules, that.failureRules)
                && Objects.equals(keepAlive, that.keepAlive)
                && Objects.equals(liveExtractRules, that.liveExtractRules)
                && Objects.equals(liveResend, that.liveResend)
                && Objects.equals(whoami, that.whoami)
                && Objects.equals(csrf, that.csrf)
                && fallbackPolicy == that.fallbackPolicy
                && targetRetryPolicy == that.targetRetryPolicy;
    }

    /**
     * Returns the hash code for this provider.
     *
     * @return the hash code
     */
    @Override
    public int hashCode() {
        return Objects.hash(id, name, description, enabled, loginFlowId, refreshFlowId, validateFlowId,
                injectionRules, successRules, failureRules, fallbackPolicy, targetRetryPolicy, stateTtlSeconds, keepAlive, liveExtractRules, liveResend, whoami, archived, csrf);
    }

    /**
     * Returns a diagnostic string representation.
     *
     * @return a diagnostic string representation
     */
    @Override
    public String toString() {
        return "AuthProvider{" +
                "id='" + id + '\'' +
                ", name='" + name + '\'' +
                ", enabled=" + enabled +
                ", loginFlowId='" + loginFlowId + '\'' +
                ", refreshFlowId='" + refreshFlowId + '\'' +
                ", validateFlowId='" + validateFlowId + '\'' +
                ", injectionRules=" + injectionRules.size() +
                ", successRules=" + successRules.size() +
                ", failureRules=" + failureRules.size() +
                ", fallbackPolicy=" + fallbackPolicy +
                ", targetRetryPolicy=" + targetRetryPolicy +
                ", stateTtlSeconds=" + stateTtlSeconds +
                ", liveExtractRules=" + liveExtractRules.size() +
                ", liveResend=" + liveResend +
                '}';
    }

    private static <T> List<T> copyList(List<T> values, String fieldName) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<T> copied = new ArrayList<>();
        values.forEach(value -> copied.add(Objects.requireNonNull(value, fieldName + " value")));
        return List.copyOf(copied);
    }

    private static String normalizeRequiredText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.strip();
    }

    private static String normalizeOptionalText(String value) {
        return value == null ? "" : value.strip();
    }
}
