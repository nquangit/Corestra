package dev.nquangit.corestra.actions;

import burp.api.montoya.persistence.Preferences;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Corestra's Burp hotkeys, in Burp's settings format ({@code Ctrl+Alt+F}); blank disables one.
 * Stored in Burp user preferences, so they apply to every project.
 *
 * <p>Defaults use Ctrl+Alt, which Burp's default hotkeys leave free (Burp uses Ctrl+key and
 * Ctrl+Shift+key).</p>
 */
public record CorestraHotkeys(String addToFlow, String sendToManual, String sessionHeader) {
    static final String ADD_TO_FLOW_KEY = "corestra.hotkey.addToFlow";
    static final String SEND_TO_MANUAL_KEY = "corestra.hotkey.sendToManual";
    static final String SESSION_HEADER_KEY = "corestra.hotkey.sessionHeader";
    private static final Set<String> MODIFIERS = Set.of("Ctrl", "Alt", "Shift", "Meta", "Cmd");

    /** Normalizes every combo and rejects invalid or duplicate ones. */
    public CorestraHotkeys {
        addToFlow = normalize(addToFlow);
        sendToManual = normalize(sendToManual);
        sessionHeader = normalize(sessionHeader);
        List<String> used = new ArrayList<>(List.of(addToFlow, sendToManual, sessionHeader));
        used.removeIf(String::isEmpty);
        if (new LinkedHashSet<>(used).size() != used.size()) {
            throw new IllegalArgumentException("Each Corestra hotkey must be different");
        }
    }

    /** Ctrl+Alt+F (Flowise), Ctrl+Alt+J (Manual Testing; Ctrl+Alt+M is often taken by other Windows apps), Ctrl+Alt+H (session Header). */
    public static CorestraHotkeys defaults() {
        return new CorestraHotkeys("Ctrl+Alt+F", "Ctrl+Alt+J", "Ctrl+Alt+H");
    }

    /** Loads hotkeys from Burp preferences; missing values use defaults, a corrupt set falls back to defaults. */
    public static CorestraHotkeys load(Preferences preferences) {
        CorestraHotkeys defaults = defaults();
        try {
            return new CorestraHotkeys(
                    stored(preferences, ADD_TO_FLOW_KEY, defaults.addToFlow()),
                    stored(preferences, SEND_TO_MANUAL_KEY, defaults.sendToManual()),
                    stored(preferences, SESSION_HEADER_KEY, defaults.sessionHeader()));
        } catch (IllegalArgumentException exception) {
            return defaults;
        }
    }

    /** Saves these hotkeys to Burp preferences. */
    public void save(Preferences preferences) {
        preferences.setString(ADD_TO_FLOW_KEY, addToFlow);
        preferences.setString(SEND_TO_MANUAL_KEY, sendToManual);
        preferences.setString(SESSION_HEADER_KEY, sessionHeader);
    }

    /** Menu-label suffix showing a hotkey, or empty when it is disabled. */
    public static String suffix(String hotkey) {
        return hotkey == null || hotkey.isBlank() ? "" : "   " + hotkey;
    }

    /**
     * Returns {@code combo} in canonical form ({@code Ctrl+Alt+F}); blank returns empty.
     *
     * @throws IllegalArgumentException unless it is modifiers (at least one of Ctrl/Alt/Meta/Cmd)
     *         followed by one letter, digit or F1-F24
     */
    public static String normalize(String combo) {
        if (combo == null || combo.isBlank()) {
            return "";
        }
        String[] parts = combo.split("\\+", -1);
        List<String> tokens = new ArrayList<>();
        for (String part : parts) {
            String token = part.strip();
            tokens.add(token.isEmpty() ? token
                    : token.substring(0, 1).toUpperCase(Locale.ROOT) + token.substring(1).toLowerCase(Locale.ROOT));
        }
        String key = tokens.removeLast().toUpperCase(Locale.ROOT);
        if (!key.matches("[A-Z0-9]|F([1-9]|1[0-9]|2[0-4])")) {
            throw new IllegalArgumentException("Hotkey '" + combo.strip() + "' must end with a letter, digit or F1-F24");
        }
        if (!MODIFIERS.containsAll(tokens) || new LinkedHashSet<>(tokens).size() != tokens.size()
                || tokens.stream().noneMatch(token -> !token.equals("Shift"))) {
            throw new IllegalArgumentException("Hotkey '" + combo.strip()
                    + "' needs Ctrl, Alt, Meta or Cmd (optionally Shift), e.g. Ctrl+Alt+F");
        }
        return String.join("+", tokens) + "+" + key;
    }

    private static String stored(Preferences preferences, String key, String fallback) {
        String value = preferences.getString(key);
        return value == null ? fallback : value;
    }
}
