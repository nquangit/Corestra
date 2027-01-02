package dev.nquangit.corestra.actions;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.http.transform.TotpReplayGuard;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Toast;

import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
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
    private static volatile String lastUser;
    private static volatile long lastAt;

    private CredentialCopyAction() {
    }

    /**
     * One credential.
     *
     * @param profile Auth Profile label (with its group; duplicate names get a position suffix)
     * @param role Auth Profile role, may be empty
     * @param key credential key
     * @param secret stored value (an otpauth URI for TOTP)
     * @param enabled whether the Auth Profile is enabled
     * @param totp whether to copy a live code
     */
    public record Entry(String profile, String role, String key, String secret, boolean enabled, boolean totp) {
        /** Creates a credential entry, with TOTP handling for provisioning URIs. */
        public Entry(String profile, String role, String key, String secret, boolean enabled) {
            this(profile, role, key, secret, enabled, Totp.isUri(secret));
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

    /** Non-blank credentials of every Auth Profile, group by group. */
    public static List<Entry> entries(List<AuthProfile> profiles) {
        return People.of(profiles).stream().flatMap(person -> entries(person.label(), person.profile()).stream()).toList();
    }

    /** Non-blank credentials of {@code profile}, shown as {@code name}. */
    public static List<Entry> entries(String name, AuthProfile profile) {
        return profile.credentials().entrySet().stream()
                .filter(credential -> credential.getValue() != null && !credential.getValue().isBlank())
                .filter(credential -> !Totp.isEmpty(credential.getValue()))
                .map(credential -> new Entry(name, profile.role(), credential.getKey(), credential.getValue(), profile.enabled())).toList();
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
        try {
            return give(entry, epochMillis, clipboard, "copied");
        } catch (IllegalStateException busy) { // another program holds the clipboard: the old content would be pasted
            return "Corestra: NOT copied, the clipboard is busy. Try again";
        }
    }

    /** Hands the value, or the code of now, to {@code target} and returns what was done; {@code done} = "copied" or "inserted". */
    static String give(Entry entry, long epochMillis, Consumer<String> target, String done) {
        if (!entry.totp()) {
            target.accept(entry.secret());
            return "Corestra: " + done + " " + entry.key() + " (" + entry.profile() + ")";
        }
        try {
            String code = Totp.code(entry.secret(), epochMillis);
            int remaining = Totp.secondsRemaining(entry.secret(), epochMillis);
            target.accept(code);
            TotpReplayGuard.markUsed(entry.secret(), epochMillis);
            return "Corestra: " + done + " " + code + " (" + entry.profile() + " · " + entry.key() + ")"
                    + (remaining <= 3 ? ", but it expires in " + remaining + "s" : ", " + remaining + "s left");
        } catch (IllegalArgumentException exception) {
            return "Corestra: not " + done + ", " + entry.key() + " (" + entry.profile() + ") has no code: " + exception.getMessage();
        }
    }

    /** Popup rows at {@code epochMillis}: one drill-down row per user under its group's heading, its values inside. */
    public static List<ChooserPopup.Option> options(List<AuthProfile> profiles, long epochMillis, Consumer<Entry> onPick) {
        List<ChooserPopup.Option> users = new ArrayList<>();
        for (People person : People.of(profiles)) {
            List<ChooserPopup.Option> values = new ArrayList<>();
            for (Entry entry : entries(person.label(), person.profile())) {
                String detail = detail(entry, epochMillis);
                boolean valid = !entry.totp() || !detail.startsWith("invalid:");
                values.add(new ChooserPopup.Option(entry.key(), detail, false, false, valid ? () -> onPick.accept(entry) : null));
            }
            if (!values.isEmpty()) users.add(ChooserPopup.Option.folder(person.row(person.shown()),
                    values.size() + (values.size() == 1 ? " value" : " values"), values).known(person.row(person.label())).inGroup(person.heading()));
        }
        return users;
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
        List<AuthProfile> people = profiles.get();
        List<Entry> entries = entries(people);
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
                () -> options(people, clock.getAsLong(), pick), 1000,
                openPath(entries, lastUser, lastAt, clock.getAsLong()), true);
    }

    /** Puts {@code text} on the system clipboard. */
    public static void toClipboard(String text) {
        java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new java.awt.datatransfer.StringSelection(text), null);
    }

    /** Formats a live code for display. The clipboard receives the unspaced code. */
    public static String spaced(String code) {
        int half = code.length() / 2;
        return code.length() < 6 ? code : code.substring(0, half) + " " + code.substring(half);
    }
}
