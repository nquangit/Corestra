package dev.nquangit.corestra.persistence;

import burp.api.montoya.persistence.PersistedObject;
import dev.nquangit.corestra.diagnostics.CorestraLog;

import java.util.ArrayList;
import java.util.List;

/** Moves an unreadable stored document aside so Corestra can start, without losing it or the reason. */
public final class Quarantine {
    /** How many older quarantined copies are kept per key, besides the newest one. */
    public static final int KEPT_OLDER = 5;
    /** Suffix of the key holding when the newest copy under a quarantine key was moved aside (epoch millis). */
    public static final String AT_SUFFIX = ".at";

    private Quarantine() { }

    /**
     * Copies {@code raw} to {@code quarantineKey}, then deletes {@code primaryKey}. The primary is deleted only after
     * the copy succeeded: otherwise the next save would overwrite the only copy. A copy already held at
     * {@code quarantineKey} moves to {@code quarantineKey.<epoch millis>} first (the newest {@link #KEPT_OLDER} are kept),
     * so a second quarantine never destroys the first. The log names the key and the cause.
     *
     * @return true when the document was moved aside
     */
    public static boolean move(PersistedObject data, String what, String primaryKey, String quarantineKey, String raw,
            Exception cause) {
        long now = System.currentTimeMillis();
        String target = quarantineKey;
        boolean rotated = false;
        try {
            String previous = data.getString(quarantineKey);
            if (previous != null) {
                long at = parseMillis(data.getString(quarantineKey + AT_SUFFIX), now - 1);
                List<String> older = olderCopies(data, quarantineKey);
                long after = older.isEmpty() ? at : millisOf(older.getLast(), quarantineKey) + 1;
                data.setString(quarantineKey + "." + Math.max(at, after), previous);
                rotated = true;
            }
        } catch (RuntimeException rotationFailed) {
            // The older copy stays where it is; the new one goes beside it.
            target = quarantineKey + "." + now;
        }
        if (rotated) {
            try {
                prune(data, quarantineKey);
            } catch (RuntimeException pruneFailed) {
                CorestraLog.debug(CorestraLog.Area.STORAGE, what, "Older quarantined copies were not pruned",
                        () -> CorestraLog.describe(pruneFailed));
            }
        }
        try {
            data.setString(target, raw);
        } catch (RuntimeException failed) {
            CorestraLog.error(CorestraLog.Area.STORAGE, what, "Saved data could not be read and could not be copied to '"
                    + target + "'; it was left in place", CorestraLog.details("Cause", CorestraLog.describe(cause),
                    "Copy failed", CorestraLog.describe(failed)));
            return false;
        }
        if (target.equals(quarantineKey)) {
            try {
                data.setString(quarantineKey + AT_SUFFIX, Long.toString(now));
            } catch (RuntimeException ignored) {
                // Only the time shown for this copy is lost.
            }
        }
        CorestraLog.reportQuarantine(what, target, cause);
        if (primaryKey != null) data.deleteString(primaryKey);
        return true;
    }

    /** Keys of the older copies kept for {@code quarantineKey}, oldest first. */
    public static List<String> olderCopies(PersistedObject data, String quarantineKey) {
        List<String> keys = new ArrayList<>();
        for (String key : data.stringKeys()) {
            if (key.startsWith(quarantineKey + ".") && millisOf(key, quarantineKey) >= 0) {
                keys.add(key);
            }
        }
        keys.sort(java.util.Comparator.comparingLong(key -> millisOf(key, quarantineKey)));
        return keys;
    }

    private static void prune(PersistedObject data, String quarantineKey) {
        List<String> older = olderCopies(data, quarantineKey);
        for (int i = 0; i < older.size() - KEPT_OLDER; i++) data.deleteString(older.get(i));
    }

    private static long millisOf(String key, String quarantineKey) {
        return parseMillis(key.substring(quarantineKey.length() + 1), -1);
    }

    static long parseMillis(String text, long fallback) {
        if (text == null || text.isEmpty() || !text.chars().allMatch(Character::isDigit) || text.length() > 18) return fallback;
        return Long.parseLong(text);
    }
}
