package dev.nquangit.corestra.session;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Derives the header name/value pairs an operator can add to a request to pick a session:
 * the "Send with session" selection header and the literal HEADER scope conditions of enabled
 * custom Session Handler profiles (for example {@code X-Corestra-User: ^Alice$}).
 */
public final class SessionHeaderChoices {
    /** Value used when a HEADER condition only requires presence (blank regex). */
    static final String PRESENCE_VALUE = "1";
    private static final String METACHARACTERS = ".[]{}()*+?^$|";

    private SessionHeaderChoices() {
    }

    /** Returns de-duplicated choices (same header + value kept once, first label wins). */
    public static List<SessionHeaderChoice> from(SessionSelectionConfig selection, List<SessionProfile> profiles) {
        List<SessionHeaderChoice> choices = new ArrayList<>();
        if (selection != null && selection.enabled()) {
            addScope(choices, "Ask for session when sent", selection.scope());
        }
        for (SessionProfile profile : profiles == null ? List.<SessionProfile>of() : profiles) {
            if (profile.enabled() && !profile.isGeneral()) {
                addScope(choices, profile.displayName(), profile.scope());
            }
        }
        Set<String> seen = new HashSet<>();
        return choices.stream()
                .filter(choice -> seen.add(choice.header().toLowerCase(Locale.ROOT) + "\n" + choice.value()))
                .toList();
    }

    private static void addScope(List<SessionHeaderChoice> out, String label, SessionScope scope) {
        if (scope == null || scope.mode() != SessionScopeMode.CUSTOM) {
            return;
        }
        addCriteria(out, label, scope.criteria());
        for (SessionScopeRule rule : scope.rules()) {
            addCriteria(out, label + " / " + rule.name(), rule.criteria());
        }
    }

    private static void addCriteria(List<SessionHeaderChoice> out, String label, List<SessionScopeCriterion> criteria) {
        for (SessionScopeCriterion criterion : criteria) {
            if (criterion.type() != SessionCriterionType.HEADER || criterion.validationError().isPresent()
                    || !criterion.selector().matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")) {
                continue;
            }
            literal(criterion.pattern()).ifPresent(value -> out.add(new SessionHeaderChoice(
                    label, criterion.selector(), value.isEmpty() ? PRESENCE_VALUE : value)));
        }
    }

    /**
     * Returns the literal text a plain regex matches, unwrapping {@code ^…$} anchors,
     * {@code \Q…\E} quoting and backslash-escaped punctuation; empty when the regex is a real
     * pattern (classes, quantifiers, alternation) or yields control characters. A blank regex
     * returns an empty string (presence only).
     */
    public static Optional<String> literal(String regex) {
        if (regex == null || regex.isBlank()) {
            return Optional.of("");
        }
        String body = regex.startsWith("^") ? regex.substring(1) : regex;
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < body.length()) {
            char c = body.charAt(i);
            if (c == '\\') {
                if (i + 1 >= body.length()) return Optional.empty();
                char next = body.charAt(i + 1);
                if (next == 'Q') {
                    int end = body.indexOf("\\E", i + 2);
                    if (end < 0) return Optional.empty();
                    out.append(body, i + 2, end);
                    i = end + 2;
                    continue;
                }
                if (Character.isLetterOrDigit(next)) return Optional.empty();
                out.append(next);
                i += 2;
                continue;
            }
            if (c == '$' && i == body.length() - 1) {
                break;
            }
            if (METACHARACTERS.indexOf(c) >= 0) return Optional.empty();
            out.append(c);
            i++;
        }
        String value = out.toString();
        if (value.isEmpty() || value.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7f)) {
            return Optional.empty();
        }
        try {
            return Pattern.compile(regex).matcher(value).find() ? Optional.of(value) : Optional.empty();
        } catch (PatternSyntaxException exception) {
            return Optional.empty();
        }
    }
}
