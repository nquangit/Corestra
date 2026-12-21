package dev.nquangit.corestra.actions;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.http.transform.TotpReplayGuard;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UniqueLabels;

import java.awt.Component;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * "Copy credential": lists every non-blank Auth Profile credential. Plain values are shown and copied raw;
 * TOTP secrets (otpauth URIs) show their current code and seconds left, and picking one copies a code
 * computed at that moment.
 */
public final class CredentialCopyAction {
    static final String TITLE = "Copy credential";
    static final String NONE = "Corestra: no credentials yet. Add them in Authentication > Auth Profiles.";

    /** Reopening within this time starts inside the user last copied from (login = several copies). */
    static final long RECALL_MILLIS = 5 * 60_000L;
    /** Burp preference: seconds before a copied value is cleared from the clipboard (0 = never). */
    public static final String CLEAR_PREFERENCE = "corestra.credentials.clipboardClearSeconds";
    /** Default of {@link #CLEAR_PREFERENCE}: long enough to paste into a login form, short enough not to linger. */
    public static final int DEFAULT_CLEAR_SECONDS = 30;
    /** Upper bound of {@link #CLEAR_PREFERENCE}. */
    public static final int MAX_CLEAR_SECONDS = 3600;
    private static volatile int clearAfterSeconds; // 0 until bootstrap installs the preference
    private static volatile String lastUser;
    private static volatile long lastAt;

    private CredentialCopyAction() {
    }

    /**
     * One credential.
     *
     * @param profile Auth Profile label (duplicate names get a position suffix)
     * @param role Auth Profile role, may be empty
     * @param key credential key
     * @param secret stored value (an otpauth URI for TOTP)
     * @param enabled whether the Auth Profile is enabled
     */
    public record Entry(String profile, String role, String key, String secret, boolean enabled) {
        /** Whether the value is a TOTP secret (its code is copied, not the value). */
        public boolean totp() {
            return Totp.isUri(secret);
        }

        /** User row label: profile (role), marked when the profile is off. */
        public String user() {
            return profile + (role.isBlank() ? "" : " (" + role + ")") + (enabled ? "" : "  (off)");
        }

        /** Row label: profile (role) · key, marked when the profile is off. */
        public String label() {
            return profile + (role.isBlank() ? "" : " (" + role + ")") + "  ·  " + key + (enabled ? "" : "  (off)");
        }
    }

    /** Non-blank credentials of every Auth Profile, in profile order. */
    public static List<Entry> entries(List<AuthProfile> profiles) {
        List<String> names = UniqueLabels.of(profiles.stream().map(AuthProfile::name).toList());
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < profiles.size(); i++) {
            AuthProfile profile = profiles.get(i);
            for (Map.Entry<String, String> credential : profile.credentials().entrySet()) {
                if (credential.getValue() != null && !credential.getValue().isBlank()) {
                    entries.add(new Entry(names.get(i), profile.role(), credential.getKey(), credential.getValue(),
                            profile.enabled()));
                }
            }
        }
        return List.copyOf(entries);
    }

    /** Row detail: the raw value, or for TOTP {@code 123 456 · 17s} / why the secret is unusable. */
    public static String detail(Entry entry, long epochMillis) {
        if (!entry.totp()) {
            return entry.secret();
        }
        try {
            return spaced(Totp.code(entry.secret(), epochMillis)) + "  ·  "
                    + Totp.secondsRemaining(entry.secret(), epochMillis) + "s";
        } catch (IllegalArgumentException exception) {
            return "invalid: " + exception.getMessage();
        }
    }

    /**
     * Copies the entry's current code and returns the feedback text. A code about to roll over (3 s or
     * less) is still copied, with a warning.
     */
    public static String copy(Entry entry, long epochMillis, Consumer<String> clipboard) {
        if (!entry.totp()) {
            clipboard.accept(entry.secret());
            return "Corestra: copied " + entry.key() + " (" + entry.profile() + ")" + clearNote();
        }
        try {
            String code = Totp.code(entry.secret(), epochMillis);
            int remaining = Totp.secondsRemaining(entry.secret(), epochMillis);
            clipboard.accept(code);
            TotpReplayGuard.markUsed(entry.secret(), epochMillis);
            return "Corestra: copied " + code + " (" + entry.profile() + " · " + entry.key() + ")"
                    + (remaining <= 3 ? ", but it expires in " + remaining + "s" : ", " + remaining + "s left") + clearNote();
        } catch (IllegalArgumentException exception) {
            return "Corestra: cannot copy " + entry.key() + ": " + exception.getMessage();
        }
    }

    /** Popup rows for {@code entries} at {@code epochMillis}: one drill-down row per user, its values inside. */
    public static List<ChooserPopup.Option> options(List<Entry> entries, long epochMillis, Consumer<Entry> onPick) {
        Map<String, List<ChooserPopup.Option>> users = new LinkedHashMap<>();
        for (Entry entry : entries) {
            String detail = detail(entry, epochMillis);
            boolean valid = !entry.totp() || !detail.startsWith("invalid:");
            users.computeIfAbsent(entry.user(), user -> new ArrayList<>()).add(new ChooserPopup.Option(
                    entry.key(), detail, false, false, valid ? () -> onPick.accept(entry) : null));
        }
        return users.entrySet().stream().map(user -> ChooserPopup.Option.folder(user.getKey(),
                user.getValue().size() + (user.getValue().size() == 1 ? " value" : " values"), user.getValue())).toList();
    }

    /**
     * The user level to open: the one last copied from within {@link #RECALL_MILLIS}, or the only user;
     * otherwise the user list.
     */
    static List<String> openPath(List<Entry> entries, String lastUser, long lastAt, long now) {
        List<String> users = entries.stream().map(Entry::user).distinct().toList();
        if (lastUser != null && now - lastAt <= RECALL_MILLIS && users.contains(lastUser)) return List.of(lastUser);
        return users.size() == 1 ? users : List.of();
    }

    /** Shows the live-updating picker at {@code anchor}; a toast when there is nothing to show. */
    public static void choose(Component anchor, Supplier<List<AuthProfile>> profiles, Consumer<String> clipboard,
                              LongSupplier clock) {
        List<Entry> entries = entries(profiles.get());
        if (entries.isEmpty()) {
            Toast.show(anchor, NONE);
            return;
        }
        Consumer<Entry> pick = entry -> {
            lastUser = entry.user();
            lastAt = clock.getAsLong();
            Toast.show(anchor, copy(entry, clock.getAsLong(), clipboard));
        };
        ChooserPopup.show(anchor, TITLE, "Pick a user, then a value · type to search every user (e.g. alice pass)",
                () -> options(entries, clock.getAsLong(), pick), 1000,
                openPath(entries, lastUser, lastAt, clock.getAsLong()));
    }

    /** Seconds before a copied value is cleared from the clipboard; 0 = never. */
    public static void setClearAfterSeconds(int seconds) { clearAfterSeconds = Math.clamp(seconds, 0, MAX_CLEAR_SECONDS); }

    private static String clearNote() {
        int seconds = clearAfterSeconds;
        return seconds > 0 ? " · clipboard clears in " + seconds + " s" : "";
    }

    /** Puts {@code text} on the system clipboard and clears it after the configured delay if it still holds {@code text}. */
    public static void toClipboard(String text) {
        java.awt.datatransfer.Clipboard clipboard = java.awt.Toolkit.getDefaultToolkit().getSystemClipboard();
        clipboard.setContents(new java.awt.datatransfer.StringSelection(text), null);
        int seconds = clearAfterSeconds;
        if (seconds <= 0) return;
        javax.swing.Timer timer = new javax.swing.Timer(seconds * 1000, e -> clearIfStill(clipboard, text));
        timer.setRepeats(false);
        timer.start();
    }

    /** Empties {@code clipboard} when it still holds {@code text} (never what the user copied since); true when cleared. */
    static boolean clearIfStill(java.awt.datatransfer.Clipboard clipboard, String text) {
        try {
            if (!text.equals(clipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor))) return false;
            clipboard.setContents(new java.awt.datatransfer.StringSelection(""), null);
            return true;
        } catch (java.awt.datatransfer.UnsupportedFlavorException | java.io.IOException | IllegalStateException unavailable) {
            return false; // clipboard busy or holding something else: leave it
        }
    }

    private static String spaced(String code) {
        int half = code.length() / 2;
        return code.length() < 6 ? code : code.substring(0, half) + " " + code.substring(half);
    }
}
