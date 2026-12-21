package dev.nquangit.corestra.manual;

import burp.api.montoya.persistence.PersistedObject;
import dev.nquangit.corestra.http.diff.DiffIgnoreRules;

import java.util.List;

/**
 * Manual Compare's ignore rules: the shared {@link DiffIgnoreRules} with user rules stored per project under
 * {@link #STORAGE_KEY}.
 */
public final class ManualIgnoreRules extends DiffIgnoreRules {
    /** Project extension-data key; a malformed document is moved to {@code STORAGE_KEY + ".quarantine"}. */
    public static final String STORAGE_KEY = "corestra.manual.compare.ignore";

    /** Built-ins followed by the given user rules; user rules that do not validate are skipped. */
    public ManualIgnoreRules(List<Rule> userRules) { super(userRules); }

    /** Built-ins only. */
    public static ManualIgnoreRules builtIn() { return new ManualIgnoreRules(List.of()); }

    /** Loads user rules; a malformed document is quarantined and no user rules are returned. */
    public static List<Rule> load(PersistedObject data) {
        return DiffIgnoreRules.load(data, STORAGE_KEY, "Manual Testing compare ignore rules");
    }

    /** Validates and saves user rules (built-ins are dropped); an empty list removes the key. */
    public static void save(PersistedObject data, List<Rule> userRules) { DiffIgnoreRules.save(data, STORAGE_KEY, userRules); }
}
