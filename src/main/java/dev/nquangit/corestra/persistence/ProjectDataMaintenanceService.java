package dev.nquangit.corestra.persistence;

import burp.api.montoya.persistence.Persistence;
import burp.api.montoya.persistence.PersistedObject;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Inspects and removes project-scoped data owned by this extension. */
public final class ProjectDataMaintenanceService {
    private final PersistedObject extensionData;
    private volatile Runnable pendingSaves = () -> { };

    /** Creates an in-memory service for standalone UI construction and tests. */
    public ProjectDataMaintenanceService() {
        this(emptyPersistedObject());
    }

    /** Creates a service backed by Burp project extension data. */
    public ProjectDataMaintenanceService(Persistence persistence) {
        this(Objects.requireNonNull(persistence, "persistence").extensionData());
    }

    ProjectDataMaintenanceService(PersistedObject extensionData) {
        this.extensionData = Objects.requireNonNull(extensionData, "extensionData");
    }

    /** {@code flush} writes what background saves still hold; run before the stored documents are measured or deleted. */
    public void setPendingSaves(Runnable flush) {
        pendingSaves = Objects.requireNonNull(flush, "flush");
    }

    /**
     * Returns the exact UTF-8 size of stored strings plus a count of all persisted entries.
     * Corestra currently stores its project documents as strings.
     */
    public StorageUsage storageUsage() {
        pendingSaves.run();
        long stringBytes = 0L;
        int entries = 0;
        int failedReads = 0;
        List<String> stringKeys;
        try {
            Set<String> storedKeys = extensionData.stringKeys();
            stringKeys = storedKeys == null ? List.of() : new ArrayList<>(storedKeys);
        } catch (RuntimeException exception) {
            stringKeys = List.of();
            failedReads++;
        }
        for (String key : stringKeys) {
            entries++;
            try {
                String value = extensionData.getString(key);
                if (value != null) stringBytes += utf8Size(value);
                else failedReads++;
            } catch (RuntimeException ignored) {
                failedReads++;
            }
        }
        int measuredEntries = entries;
        int[] keyFailures = {0};
        entries += count(extensionData::booleanKeys, keyFailures);
        entries += count(extensionData::byteKeys, keyFailures);
        entries += count(extensionData::shortKeys, keyFailures);
        entries += count(extensionData::integerKeys, keyFailures);
        entries += count(extensionData::longKeys, keyFailures);
        entries += count(extensionData::byteArrayKeys, keyFailures);
        entries += count(extensionData::httpRequestKeys, keyFailures);
        entries += count(extensionData::httpRequestListKeys, keyFailures);
        entries += count(extensionData::httpResponseKeys, keyFailures);
        entries += count(extensionData::httpResponseListKeys, keyFailures);
        entries += count(extensionData::httpRequestResponseKeys, keyFailures);
        entries += count(extensionData::httpRequestResponseListKeys, keyFailures);
        entries += count(extensionData::booleanListKeys, keyFailures);
        entries += count(extensionData::shortListKeys, keyFailures);
        entries += count(extensionData::integerListKeys, keyFailures);
        entries += count(extensionData::longListKeys, keyFailures);
        entries += count(extensionData::stringListKeys, keyFailures);
        entries += count(extensionData::byteArrayListKeys, keyFailures);
        entries += count(extensionData::childObjectKeys, keyFailures);
        return new StorageUsage(stringBytes, entries, entries - measuredEntries, failedReads + keyFailures[0]);
    }

    /** Deletes every project-scoped entry owned by this extension, including quarantine data. */
    public void clearAllProjectData() {
        pendingSaves.run(); // a save still waiting would bring its document back
        delete(extensionData::stringKeys, extensionData::deleteString);
        delete(extensionData::booleanKeys, extensionData::deleteBoolean);
        delete(extensionData::byteKeys, extensionData::deleteByte);
        delete(extensionData::shortKeys, extensionData::deleteShort);
        delete(extensionData::integerKeys, extensionData::deleteInteger);
        delete(extensionData::longKeys, extensionData::deleteLong);
        delete(extensionData::byteArrayKeys, extensionData::deleteByteArray);
        delete(extensionData::httpRequestKeys, extensionData::deleteHttpRequest);
        delete(extensionData::httpRequestListKeys, extensionData::deleteHttpRequestList);
        delete(extensionData::httpResponseKeys, extensionData::deleteHttpResponse);
        delete(extensionData::httpResponseListKeys, extensionData::deleteHttpResponseList);
        delete(extensionData::httpRequestResponseKeys, extensionData::deleteHttpRequestResponse);
        delete(extensionData::httpRequestResponseListKeys, extensionData::deleteHttpRequestResponseList);
        delete(extensionData::booleanListKeys, extensionData::deleteBooleanList);
        delete(extensionData::shortListKeys, extensionData::deleteShortList);
        delete(extensionData::integerListKeys, extensionData::deleteIntegerList);
        delete(extensionData::longListKeys, extensionData::deleteLongList);
        delete(extensionData::stringListKeys, extensionData::deleteStringList);
        delete(extensionData::byteArrayListKeys, extensionData::deleteByteArrayList);
        delete(extensionData::childObjectKeys, extensionData::deleteChildObject);
    }

    /** Project key of the snapshot taken before the last import. */
    /** The {@link ProjectSection#EXTRA_KEYS} documents stored now, raw, by key. */
    public java.util.Map<String, String> extras() {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        for (String key : ProjectSection.EXTRA_KEYS) {
            String raw = extensionData.getString(key);
            if (raw != null) out.put(key, raw);
        }
        return out;
    }

    /** Writes the {@link ProjectSection#EXTRA_KEYS} documents; a key absent from {@code documents} is removed. */
    public void writeExtras(java.util.Map<String, String> documents) {
        for (String key : ProjectSection.EXTRA_KEYS) {
            String raw = documents.get(key);
            if (raw == null) extensionData.deleteString(key); else extensionData.setString(key, raw);
        }
    }

    public static final String IMPORT_UNDO_KEY = "corestra.import.undo";
    private static final String QUARANTINE = ".quarantine";

    /** The snapshot taken before the last import, kept in project data so Undo survives a restart. */
    public ProjectImportService.UndoStore importUndo() {
        return new ProjectImportService.UndoStore() {
            @Override public String load() { return extensionData.getString(IMPORT_UNDO_KEY); }
            @Override public void save(String snapshot) { extensionData.setString(IMPORT_UNDO_KEY, snapshot); }
            @Override public void clear() { extensionData.deleteString(IMPORT_UNDO_KEY); }
        };
    }

    /**
     * A document Corestra moved aside because it could not read it.
     *
     * @param atMillis when it was moved aside, or -1 when unknown
     * @param section the project section it can be restored into, or null when it can only be exported or deleted
     */
    public record RecoveredDocument(String key, String what, long atMillis, long bytes, ProjectSection section) { }

    /** Every quarantined document of this project, newest first. */
    public List<RecoveredDocument> recovered() {
        List<RecoveredDocument> found = new ArrayList<>();
        for (String key : keys(extensionData::stringKeys)) {
            String base;
            long at;
            if (key.endsWith(QUARANTINE)) {
                base = key.substring(0, key.length() - QUARANTINE.length());
                at = Quarantine.parseMillis(extensionData.getString(key + Quarantine.AT_SUFFIX), -1);
            } else {
                int marker = key.lastIndexOf(QUARANTINE + ".");
                if (marker < 0) continue;
                at = Quarantine.parseMillis(key.substring(marker + QUARANTINE.length() + 1), -1);
                if (at < 0) continue;
                base = key.substring(0, marker);
            }
            String text = extensionData.getString(key);
            if (text == null) continue;
            ProjectSection section = null;
            for (ProjectSection candidate : ProjectSection.values()) if (base.equals(candidate.storageKey())) section = candidate;
            String what = section != null ? section.label()
                    : base.equals(dev.nquangit.corestra.config.CorestraSettingsKeys.ACCESS_AUTH_PROFILES_CHECKPOINT)
                    ? "Auth Profile state checkpoint" : base.startsWith("corestra.") ? base.substring("corestra.".length()) : base;
            found.add(new RecoveredDocument(key, what, at, utf8Size(text), section));
        }
        found.sort(java.util.Comparator.comparingLong(RecoveredDocument::atMillis).reversed());
        return found;
    }

    /** The stored text of a recovered document, or null when it is gone. */
    public String recoveredText(RecoveredDocument document) {
        return extensionData.getString(document.key());
    }

    /** Deletes a recovered document. */
    public void deleteRecovered(RecoveredDocument document) {
        extensionData.deleteString(document.key());
        if (document.key().endsWith(QUARANTINE)) extensionData.deleteString(document.key() + Quarantine.AT_SUFFIX);
    }

    /** Formats bytes for a compact UI label. */
    public static String formatBytes(long bytes) {
        long safe = Math.max(0L, bytes);
        if (safe < 1024L) return safe + " B";
        if (safe < 1024L * 1024L) return String.format(java.util.Locale.ROOT, "%.1f KiB", safe / 1024.0);
        return String.format(java.util.Locale.ROOT, "%.2f MiB", safe / (1024.0 * 1024.0));
    }

    private static int count(Supplier<Set<String>> supplier, int[] failures) {
        try {
            Set<String> values = supplier.get();
            return values == null ? 0 : values.size();
        } catch (RuntimeException exception) {
            failures[0]++;
            return 0;
        }
    }

    // Same replacement semantics as String.getBytes(UTF_8), without copying a large document.
    static long utf8Size(String value) {
        long bytes = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x80) bytes++;
            else if (c < 0x800) bytes += 2;
            else if (Character.isHighSurrogate(c) && i + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(i + 1))) { bytes += 4; i++; }
            else if (Character.isSurrogate(c)) bytes++;
            else bytes += 3;
        }
        return bytes;
    }

    private static List<String> keys(Supplier<Set<String>> supplier) {
        try {
            Set<String> values = supplier.get();
            return values == null ? List.of() : new ArrayList<>(values);
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private static void delete(Supplier<Set<String>> keys, Consumer<String> deletion) {
        for (String key : keys(keys)) {
            try {
                deletion.accept(key);
            } catch (RuntimeException ignored) {
                // Continue so one malformed entry cannot prevent the remaining cleanup.
            }
        }
    }

    private static PersistedObject emptyPersistedObject() {
        return (PersistedObject) Proxy.newProxyInstance(
                PersistedObject.class.getClassLoader(), new Class<?>[]{PersistedObject.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.endsWith("Keys")) return Set.of();
                    if (name.startsWith("delete") || name.startsWith("set")) return null;
                    return switch (name) {
                        case "toString" -> "EmptyCorestraProjectData";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> null;
                    };
                });
    }

    /** Storage usage visible to the Project UI. */
    public record StorageUsage(long serializedStringBytes, int entryCount,
                               int unmeasuredEntryCount, int readFailureCount) {
        /** Creates a complete measurement of string entries. */
        public StorageUsage(long serializedStringBytes, int entryCount) {
            this(serializedStringBytes, entryCount, 0, 0);
        }

        /** Whether every entry was measured successfully. */
        public boolean complete() {
            return unmeasuredEntryCount == 0 && readFailureCount == 0;
        }

        public StorageUsage {
            if (serializedStringBytes < 0L || entryCount < 0 || unmeasuredEntryCount < 0 || readFailureCount < 0) {
                throw new IllegalArgumentException("storage usage values must not be negative");
            }
        }
    }
}
