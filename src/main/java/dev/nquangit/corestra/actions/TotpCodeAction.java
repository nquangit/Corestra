package dev.nquangit.corestra.actions;

import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.http.transform.TotpReplayGuard;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UniqueLabels;

import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * "TOTP codes": lists every Auth Profile TOTP credential (stored as an otpauth URI) with its current
 * code and seconds left; picking one copies a code computed at that moment to the clipboard.
 */
public final class TotpCodeAction {
    static final String TITLE = "Copy TOTP code";
    static final String NONE = "Corestra: no TOTP secrets yet. Add one in Access Testing > Auth Profiles > TOTP.";

    private TotpCodeAction() {
    }

    /**
     * One TOTP credential.
     *
     * @param profile Auth Profile label (duplicate names get a position suffix)
     * @param role Auth Profile role, may be empty
     * @param key credential key
     * @param secret otpauth URI
     * @param enabled whether the Auth Profile is enabled
     */
    public record Entry(String profile, String role, String key, String secret, boolean enabled) {
        /** Row label: profile (role) · key, marked when the profile is off. */
        public String label() {
            return profile + (role.isBlank() ? "" : " (" + role + ")") + "  ·  " + key + (enabled ? "" : "  (off)");
        }
    }

    /** TOTP credentials of every Auth Profile, in profile order. */
    public static List<Entry> entries(List<AuthProfile> profiles) {
        List<String> names = UniqueLabels.of(profiles.stream().map(AuthProfile::name).toList());
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < profiles.size(); i++) {
            AuthProfile profile = profiles.get(i);
            for (Map.Entry<String, String> credential : profile.credentials().entrySet()) {
                if (Totp.isUri(credential.getValue())) {
                    entries.add(new Entry(names.get(i), profile.role(), credential.getKey(), credential.getValue(),
                            profile.enabled()));
                }
            }
        }
        return List.copyOf(entries);
    }

    /** Row detail: {@code 123 456 · 17s}, or why the secret is unusable. */
    public static String detail(Entry entry, long epochMillis) {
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
        try {
            String code = Totp.code(entry.secret(), epochMillis);
            int remaining = Totp.secondsRemaining(entry.secret(), epochMillis);
            clipboard.accept(code);
            TotpReplayGuard.markUsed(entry.secret(), epochMillis);
            return "Corestra: copied " + code + " (" + entry.profile() + " · " + entry.key() + ")"
                    + (remaining <= 3 ? ", but it expires in " + remaining + "s" : ", " + remaining + "s left");
        } catch (IllegalArgumentException exception) {
            return "Corestra: cannot copy " + entry.key() + ": " + exception.getMessage();
        }
    }

    /** Popup rows for {@code entries} at {@code epochMillis}. */
    public static List<ChooserPopup.Option> options(List<Entry> entries, long epochMillis, Consumer<Entry> onPick) {
        return entries.stream().map(entry -> {
            String detail = detail(entry, epochMillis);
            boolean valid = !detail.startsWith("invalid:");
            return new ChooserPopup.Option(entry.label(), detail, false, false,
                    valid ? () -> onPick.accept(entry) : null);
        }).toList();
    }

    /** Shows the live-updating picker at {@code anchor}; a toast when there is nothing to show. */
    public static void choose(Component anchor, Supplier<List<AuthProfile>> profiles, Consumer<String> clipboard,
                              LongSupplier clock) {
        List<Entry> entries = entries(profiles.get());
        if (entries.isEmpty()) {
            Toast.show(anchor, NONE);
            return;
        }
        Consumer<Entry> pick = entry -> Toast.show(anchor, copy(entry, clock.getAsLong(), clipboard));
        ChooserPopup.show(anchor, TITLE, "Enter copies the current code to the clipboard",
                () -> options(entries, clock.getAsLong(), pick), 1000);
    }

    /** Puts {@code text} on the system clipboard. */
    public static void toClipboard(String text) {
        java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new java.awt.datatransfer.StringSelection(text), null);
    }

    private static String spaced(String code) {
        int half = code.length() / 2;
        return code.length() < 6 ? code : code.substring(0, half) + " " + code.substring(half);
    }
}
