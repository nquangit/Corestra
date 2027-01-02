package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.TotpReuse;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

final class AuthProfileFormModel {
    private final String name;
    private final String role;
    private final String providerId;
    private final boolean enabled;
    private final Map<String, String> credentials;
    private final Map<String, String> variables;
    private final Map<String, String> headers;
    private final Map<String, String> cookies;
    private final long expiresAtEpochMillis;
    private final long lastUpdatedAtEpochMillis;
    private final TotpReuse totpReuse;
    private final String group;

    AuthProfileFormModel(
            String name,
            String role,
            boolean enabled,
            Map<String, String> variables,
            Map<String, String> headers,
            Map<String, String> cookies) {
        this(name, role, AuthProfile.MANUAL_PROVIDER_ID, enabled, Map.of(), variables, headers, cookies, 0L, 0L);
    }

    AuthProfileFormModel(
            String name,
            String role,
            String providerId,
            boolean enabled,
            Map<String, String> variables,
            Map<String, String> headers,
            Map<String, String> cookies) {
        this(name, role, providerId, enabled, Map.of(), variables, headers, cookies, 0L, 0L);
    }

    AuthProfileFormModel(
            String name,
            String role,
            String providerId,
            boolean enabled,
            Map<String, String> credentials,
            Map<String, String> variables,
            Map<String, String> headers,
            Map<String, String> cookies,
            long expiresAtEpochMillis,
            long lastUpdatedAtEpochMillis) {
        this(name, role, providerId, enabled, credentials, variables, headers, cookies,
                expiresAtEpochMillis, lastUpdatedAtEpochMillis, TotpReuse.PROJECT_DEFAULT, "");
    }

    AuthProfileFormModel(
            String name,
            String role,
            String providerId,
            boolean enabled,
            Map<String, String> credentials,
            Map<String, String> variables,
            Map<String, String> headers,
            Map<String, String> cookies,
            long expiresAtEpochMillis,
            long lastUpdatedAtEpochMillis,
            TotpReuse totpReuse,
            String group) {
        this.name = normalizeRequiredText(name, "name");
        this.role = normalizeOptionalText(role);
        this.providerId = normalizeProviderId(providerId);
        this.enabled = enabled;
        this.credentials = copyMap(credentials, "credentials");
        this.variables = copyMap(variables, "variables");
        this.headers = copyMap(headers, "headers");
        this.cookies = copyMap(cookies, "cookies");
        this.expiresAtEpochMillis = Math.max(0L, expiresAtEpochMillis);
        this.lastUpdatedAtEpochMillis = Math.max(0L, lastUpdatedAtEpochMillis);
        this.totpReuse = totpReuse == null ? TotpReuse.PROJECT_DEFAULT : totpReuse;
        this.group = AuthProfile.groupName(group);
    }

    static AuthProfileFormModel from(AuthProfile profile) {
        Objects.requireNonNull(profile, "profile");
        return new AuthProfileFormModel(
                profile.name(),
                profile.role(),
                profile.providerId(),
                profile.enabled(),
                profile.credentials(),
                profile.state().variables(),
                profile.state().headers(),
                profile.state().cookies(),
                profile.state().expiresAtEpochMillis(),
                profile.state().lastUpdatedAtEpochMillis(),
                profile.totpReuse(),
                profile.group());
    }

    AuthProfileFormModel withEnabled(boolean value) {
        return new AuthProfileFormModel(name, role, providerId, value, credentials, variables, headers, cookies,
                expiresAtEpochMillis, lastUpdatedAtEpochMillis, totpReuse, group);
    }

    AuthProfile toAuthProfile(String id) {
        return new AuthProfile(
                id,
                name,
                role,
                providerId,
                credentials,
                // Saving never acquires a session: only hand-entered state values count as a state change.
                new AuthState(variables, headers, cookies, expiresAtEpochMillis,
                        lastUpdatedAtEpochMillis == 0L && !(variables.isEmpty() && headers.isEmpty() && cookies.isEmpty())
                                ? System.currentTimeMillis() : lastUpdatedAtEpochMillis),
                enabled,
                totpReuse,
                false,
                group);
    }

    String name() {
        return name;
    }

    String role() {
        return role;
    }

    String providerId() {
        return providerId;
    }

    boolean enabled() {
        return enabled;
    }

    Map<String, String> credentials() {
        return credentials;
    }

    Map<String, String> variables() {
        return variables;
    }

    Map<String, String> headers() {
        return headers;
    }

    Map<String, String> cookies() {
        return cookies;
    }

    long expiresAtEpochMillis() {
        return expiresAtEpochMillis;
    }

    long lastUpdatedAtEpochMillis() {
        return lastUpdatedAtEpochMillis;
    }

    TotpReuse totpReuse() {
        return totpReuse;
    }

    String group() {
        return group;
    }

    private static Map<String, String> copyMap(Map<String, String> values, String fieldName) {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        LinkedHashMap<String, String> copied = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            String normalizedKey = normalizeRequiredText(key, fieldName + " key");
            copied.put(normalizedKey, Objects.requireNonNullElse(value, ""));
        });
        return java.util.Collections.unmodifiableMap(copied); // keeps the order of the keys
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

    private static String normalizeProviderId(String value) {
        return value == null || value.isBlank() ? AuthProfile.MANUAL_PROVIDER_ID : value.strip();
    }
}
