package dev.nquangit.corestra.auth;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Describes an actor identity used by access-testing scenarios.
 */
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
public final class AuthProfile {
    /**
     * Provider identifier used for manual AuthProfile state.
     */
    public static final String MANUAL_PROVIDER_ID = "manual";
    /**
     * Provider id prefix of an Auth Provider's Anonymous profile: {@code anonymous:<providerId>}. Kept in the provider id
     * so every copy of the profile stays anonymous; lookups by provider id find no provider, so it never logs in.
     */
    public static final String ANONYMOUS_PROVIDER_PREFIX = "anonymous:";

    private final String id;
    private final String name;
    private final String role;
    private final String providerId;
    private final Map<String, String> credentials;
    private final AuthState state;
    private final boolean enabled;
    private final TotpReuse totpReuse;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
    private final boolean archived;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    private final String group;

    /**
     * Creates an auth profile.
     *
     * @param id stable profile identifier
     * @param name display name
     * @param role optional role label
     * @param providerId provider identifier, defaulting to manual when blank
     * @param credentials provider credentials for the profile
     * @param state current auth state
     * @param enabled whether the profile is enabled
     */
    public AuthProfile(
            @JsonProperty("id") String id,
            @JsonProperty("name") String name,
            @JsonProperty("role") String role,
            @JsonProperty("providerId") String providerId,
            @JsonProperty("credentials") Map<String, String> credentials,
            @JsonProperty("state") AuthState state,
            @JsonProperty("enabled") boolean enabled) {
        this(id, name, role, providerId, credentials, state, enabled, TotpReuse.PROJECT_DEFAULT);
    }

    /**
     * Creates an auth profile with a per-profile TOTP reuse policy.
     *
     * @param id stable profile identifier
     * @param name display name
     * @param role optional role label
     * @param providerId provider identifier, defaulting to manual when blank
     * @param credentials provider credentials for the profile
     * @param state current auth state
     * @param enabled whether the profile is enabled
     * @param totpReuse TOTP code reuse policy, defaulting to the project setting
     */
    public AuthProfile(String id, String name, String role, String providerId, Map<String, String> credentials,
                       AuthState state, boolean enabled, TotpReuse totpReuse) {
        this(id, name, role, providerId, credentials, state, enabled, totpReuse, false, "");
    }

    /**
     * Creates an auth profile with everything it stores.
     *
     * @param archived set aside by the user, everything kept (absent = in use)
     * @param group the company or tenant the lists show this user under (absent = none); display only: it never decides a
     *              session, an order or a verdict
     */
    @JsonCreator
    public AuthProfile(
            @JsonProperty("id") String id,
            @JsonProperty("name") String name,
            @JsonProperty("role") String role,
            @JsonProperty("providerId") String providerId,
            @JsonProperty("credentials") Map<String, String> credentials,
            @JsonProperty("state") AuthState state,
            @JsonProperty("enabled") boolean enabled,
            @JsonProperty("totpReuse") TotpReuse totpReuse,
            @JsonProperty("archived") boolean archived,
            @JsonProperty("group") String group) {
        this.id = normalizeRequiredText(id, "id");
        this.name = normalizeRequiredText(name, "name");
        this.role = normalizeOptionalText(role);
        this.providerId = providerId == null || providerId.isBlank() ? MANUAL_PROVIDER_ID : providerId.strip();
        this.credentials = copyMap(credentials);
        this.state = state == null ? AuthState.empty() : state;
        this.enabled = enabled || anonymous(); // no on/off: it only acts on requests that name it or are bound to it
        this.totpReuse = totpReuse == null ? TotpReuse.PROJECT_DEFAULT : totpReuse;
        this.archived = archived;
        this.group = anonymous() ? "" : groupName(group);
    }

    /**
     * Creates an enabled manual auth profile with no credentials and empty state.
     *
     * @param id stable profile identifier
     * @param name display name
     * @param role optional role label
     * @return an enabled manual auth profile
     */
    public static AuthProfile manual(String id, String name, String role) {
        return new AuthProfile(id, name, role, MANUAL_PROVIDER_ID, Map.of(), AuthState.empty(), true);
    }

    /**
     * Creates the Anonymous profile of an Auth Provider: no credentials or state, role {@code anonymous}; sending as it
     * removes the provider's auth material instead of adding it.
     */
    public static AuthProfile anonymous(String id, String name, String authProviderId) {
        return new AuthProfile(id, name, "anonymous", ANONYMOUS_PROVIDER_PREFIX + normalizeRequiredText(authProviderId, "authProviderId"),
                Map.of(), AuthState.empty(), true);
    }

    /** Whether this is an Auth Provider's Anonymous profile (managed by the provider, read-only, always on, not listed). */
    public boolean anonymous() {
        return providerId.startsWith(ANONYMOUS_PROVIDER_PREFIX) && providerId.length() > ANONYMOUS_PROVIDER_PREFIX.length();
    }

    /** {@code profiles} with the Anonymous ones moved to the end (one per Auth Provider, rarely the one looked for). */
    public static java.util.List<AuthProfile> anonymousLast(java.util.List<AuthProfile> profiles) {
        return profiles.stream().sorted(java.util.Comparator.comparing(AuthProfile::anonymous)).toList();
    }

    /** The Auth Provider an Anonymous profile belongs to, or "" for other profiles. */
    public String anonymousOf() {
        return anonymous() ? providerId.substring(ANONYMOUS_PROVIDER_PREFIX.length()) : "";
    }

    /** Whether no provider ever authenticates this profile: manual profiles and Anonymous ones. */
    public boolean manualAuth() {
        return MANUAL_PROVIDER_ID.equals(providerId) || anonymous();
    }

    /**
     * Returns the stable profile identifier.
     *
     * @return stable profile identifier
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
     * Returns the optional role label.
     *
     * @return role label, or an empty string
     */
    public String role() {
        return role;
    }

    /**
     * Returns the provider identifier.
     *
     * @return provider identifier
     */
    public String providerId() {
        return providerId;
    }

    /**
     * Returns provider credentials.
     *
     * @return immutable credentials
     */
    public Map<String, String> credentials() {
        return credentials;
    }

    /**
     * Returns the current auth state.
     *
     * @return current auth state
     */
    public AuthState state() {
        return state;
    }

    /**
     * Returns whether the profile is enabled.
     *
     * @return whether the profile is enabled
     */
    public boolean enabled() {
        return enabled;
    }

    /**
     * Returns the TOTP code reuse policy.
     *
     * @return TOTP code reuse policy
     */
    public TotpReuse totpReuse() {
        return totpReuse;
    }

    /**
     * Returns a copy with the requested TOTP code reuse policy.
     *
     * @param value TOTP code reuse policy
     * @return updated profile
     */
    public AuthProfile withTotpReuse(TotpReuse value) {
        return new AuthProfile(id, name, role, providerId, credentials, state, enabled, value, archived, group);
    }

    /** Returns a copy with another session state. */
    public AuthProfile withState(AuthState value) {
        return new AuthProfile(id, name, role, providerId, credentials, value, enabled, totpReuse, archived, group);
    }

    /** Whether the user archived this profile itself; it is also out of use while its Auth Provider is ({@link #archivedReason}). */
    public boolean archived() {
        return archived;
    }

    /** Returns a copy with the archived flag set or cleared; Enabled, credentials and state are kept. */
    public AuthProfile withArchived(boolean value) {
        return value == archived ? this
                : new AuthProfile(id, name, role, providerId, credentials, state, enabled, totpReuse, value, group);
    }

    /** The company or tenant the lists show this user under, or "" for none. */
    public String group() {
        return group;
    }

    /** Returns a copy in another group ("" = none). */
    public AuthProfile withGroup(String value) {
        return new AuthProfile(id, name, role, providerId, credentials, state, enabled, totpReuse, archived, value);
    }

    /** Returns a copy with another name. */
    public AuthProfile withName(String value) {
        return new AuthProfile(id, value, role, providerId, credentials, state, enabled, totpReuse, archived, group);
    }

    /** Returns a copy with other credentials. */
    public AuthProfile withCredentials(Map<String, String> value) {
        return new AuthProfile(id, name, role, providerId, value, state, enabled, totpReuse, archived, group);
    }

    /** Returns a copy switched on or off. */
    public AuthProfile withEnabled(boolean value) {
        return new AuthProfile(id, name, role, providerId, credentials, state, value, totpReuse, archived, group);
    }

    /** What to call this user where no group heading stands above it: "maker · GLOBEX Ltd", or just the name without a group. */
    public String label() {
        return label(name, group);
    }

    /** {@code name} with its group, unless the name already says it. */
    public static String label(String name, String group) {
        return group == null || group.isBlank() || java.util.regex.Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])" + java.util.regex.Pattern.quote(group)
                + "(?![\\p{L}\\p{N}])").matcher(name).find() ? name : name + " · " + group;
    }

    /** A typed group name as it is stored: one line, single spaces. */
    public static String groupName(String typed) {
        return typed == null ? "" : typed.strip().replaceAll("\\s+", " ");
    }

    /**
     * Why this profile is out of use: it, or the Auth Provider it belongs to, is archived. Blank = in use.
     *
     * @param providers Auth Provider by id, null when there is none
     */
    public String archivedReason(java.util.function.Function<String, AuthProvider> providers) {
        if (archived) return "Auth Profile '" + name + "' is archived";
        AuthProvider provider = providers.apply(anonymous() ? anonymousOf() : providerId);
        return provider != null && provider.archived() ? "Auth Provider '" + provider.name() + "' is archived" : "";
    }

    /**
     * Compares this profile to another object.
     *
     * @param other the candidate object
     * @return true when the objects are equal
     */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AuthProfile that)) {
            return false;
        }
        return enabled == that.enabled
                && archived == that.archived
                && Objects.equals(group, that.group)
                && Objects.equals(id, that.id)
                && Objects.equals(name, that.name)
                && Objects.equals(role, that.role)
                && Objects.equals(providerId, that.providerId)
                && Objects.equals(credentials, that.credentials)
                && Objects.equals(state, that.state)
                && totpReuse == that.totpReuse;
    }

    /**
     * Returns the hash code for this profile.
     *
     * @return the hash code
     */
    @Override
    public int hashCode() {
        return Objects.hash(id, name, role, providerId, credentials, state, enabled, totpReuse, archived, group);
    }

    /**
     * Returns a diagnostic string representation.
     *
     * @return a diagnostic string representation
     */
    @Override
    public String toString() {
        return "AuthProfile{" +
                "id='" + id + '\'' +
                ", name='" + name + '\'' +
                ", role='" + role + '\'' +
                ", providerId='" + providerId + '\'' +
                ", credentialKeys=" + credentials.keySet() +
                ", state=" + state +
                ", enabled=" + enabled +
                ", totpReuse=" + totpReuse +
                ", group='" + group + '\'' +
                '}';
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

    private static Map<String, String> copyMap(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        LinkedHashMap<String, String> copied = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("credential keys must not be blank");
            }
            copied.put(key.strip(), Objects.requireNonNullElse(value, ""));
        });
        return java.util.Collections.unmodifiableMap(copied); // keeps the order the user entered (pickers, tables)
    }
}
