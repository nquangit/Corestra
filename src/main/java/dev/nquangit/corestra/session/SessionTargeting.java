package dev.nquangit.corestra.session;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Plans how to make a request select a given Session Handler profile: which headers to set from the
 * profile's HEADER scope conditions. Only headers with a literal value are ever added or replaced;
 * Host and every non-header condition (host, port, protocol, path, method, body) must already match,
 * otherwise the profile is reported as not selectable with the reason ("host mismatch").
 */
public final class SessionTargeting {
    private static final String TOKEN = "[!#$%&'*+.^_`|~0-9A-Za-z-]+";

    /**
     * One profile and what selecting it needs.
     *
     * @param profile the Session Handler profile
     * @param selectable whether the request can be made to match it by setting headers only
     * @param reason why it is not selectable (empty when selectable)
     * @param headers headers to set (empty when it already matches or is not selectable)
     * @param warning non-blocking note, e.g. another enabled profile still matches first
     */
    public record Candidate(SessionProfile profile, boolean selectable, String reason,
                            List<SessionHeaderChoice> headers, String warning) {
        public Candidate {
            headers = List.copyOf(headers);
        }
    }

    private SessionTargeting() {
    }

    /** One candidate per non-General profile, in list order, including disabled ones. */
    public static List<Candidate> plan(List<SessionProfile> profiles, SessionTrafficContext context) {
        List<SessionProfile> all = profiles == null ? List.of() : profiles;
        List<Candidate> out = new ArrayList<>();
        for (SessionProfile profile : all) {
            if (profile.isGeneral()) continue;
            Plan plan = plan(profile, context);
            if (plan.reason != null) {
                out.add(new Candidate(profile, false, plan.reason, List.of(), ""));
                continue;
            }
            SessionTrafficContext after = withHeaders(context, plan.headers);
            String warning = "";
            if (profile.enabled()) {
                // Mirrors SessionManager.selectProfile: the first enabled matching profile wins.
                warning = all.stream().filter(p -> !p.isGeneral() && p.matches(after)).findFirst()
                        .filter(p -> p != profile).map(p -> p.name() + " matches first").orElse("");
            }
            out.add(new Candidate(profile, true, "", plan.headers, warning));
        }
        return out;
    }

    /** {@code context} with {@code headers} set (same-name headers replaced, any case). */
    public static SessionTrafficContext withHeaders(SessionTrafficContext context, List<SessionHeaderChoice> headers) {
        List<String> lines = new ArrayList<>(context.headers());
        for (SessionHeaderChoice header : headers) {
            String prefix = header.header().toLowerCase(Locale.ROOT) + ":";
            lines.removeIf(line -> line.toLowerCase(Locale.ROOT).startsWith(prefix));
            lines.add(header.header() + ": " + header.value());
        }
        return new SessionTrafficContext(context.toolTypeName(), context.burpInScope(), context.method(),
                context.host(), context.path(), lines, context.body(), context.scheme(), context.port());
    }

    private record Plan(String reason, List<SessionHeaderChoice> headers) {
    }

    private static Plan plan(SessionProfile profile, SessionTrafficContext context) {
        SessionScope scope = profile.scope();
        if (scope.mode() == SessionScopeMode.BURP_TARGET_SCOPE) {
            return context.burpInScope() ? new Plan(null, List.of()) : new Plan("outside Burp target scope", List.of());
        }
        if (scope.rules().isEmpty()) {
            return plan(scope.criteria(), profile.name(), context);
        }
        Plan best = null;
        Plan firstFailure = null;
        for (SessionScopeRule rule : scope.rules()) {
            if (rule.criteria().isEmpty()) continue; // an empty rule never matches
            List<SessionScopeCriterion> criteria = new ArrayList<>(scope.criteria());
            criteria.addAll(rule.criteria());
            Plan plan = plan(criteria, profile.name() + " / " + rule.name(), context);
            if (plan.reason == null) {
                if (best == null || plan.headers.size() < best.headers.size()) best = plan;
            } else if (firstFailure == null) {
                firstFailure = plan;
            }
        }
        if (best != null) return best;
        return firstFailure != null ? firstFailure : new Plan("no usable scope rule", List.of());
    }

    private static Plan plan(List<SessionScopeCriterion> criteria, String label, SessionTrafficContext context) {
        List<SessionHeaderChoice> headers = new ArrayList<>();
        for (SessionScopeCriterion criterion : criteria) {
            if (criterion.matches(context)) continue;
            Optional<String> problem = problem(criterion);
            if (problem.isPresent()) return new Plan(problem.get(), List.of());
            String value = SessionHeaderChoices.literal(criterion.pattern()).orElseThrow();
            headers.add(new SessionHeaderChoice(label, criterion.selector(),
                    value.isEmpty() ? SessionHeaderChoices.PRESENCE_VALUE : value));
        }
        SessionTrafficContext after = withHeaders(context, headers);
        for (SessionScopeCriterion criterion : criteria) { // e.g. two conditions wanting different values
            if (!criterion.matches(after)) {
                return new Plan(criterion.selector() + " conditions conflict", List.of());
            }
        }
        return new Plan(null, headers);
    }

    /** Why an unmet criterion cannot be satisfied by setting a header, or empty when it can. */
    private static Optional<String> problem(SessionScopeCriterion criterion) {
        if (criterion.validationError().isPresent()) return Optional.of("invalid scope condition");
        String needs = criterion.pattern().isBlank() ? "" : ": needs " + criterion.pattern();
        if (criterion.type() != SessionCriterionType.HEADER) {
            return Optional.of(criterion.type().name().toLowerCase(Locale.ROOT) + " mismatch" + needs);
        }
        if (criterion.selector().equalsIgnoreCase("Host")) return Optional.of("host mismatch" + needs);
        if (!criterion.selector().matches(TOKEN) || SessionHeaderChoices.literal(criterion.pattern()).isEmpty()) {
            return Optional.of("header " + criterion.selector() + needs);
        }
        return Optional.empty();
    }
}
