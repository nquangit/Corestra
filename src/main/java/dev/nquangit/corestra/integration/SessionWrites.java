package dev.nquangit.corestra.integration;

import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.http.inject.IdentityScrubber;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What Session Handler wrote into one live request, so a later rule that would put another sign-in there is noticed.
 *
 * @param session  name of the Session profile
 * @param fields   fields its rules write, e.g. {@code header authorization}, {@code cookie sid}
 * @param stripped set when the session removes every sign-in (Anonymous): any identity field counts then, else null
 */
record SessionWrites(String session, Set<String> fields, IdentityScrubber stripped) {

    /** Tokens a flow is expected to refresh; they do not say who the user is. */
    private static final java.util.regex.Pattern PER_REQUEST = java.util.regex.Pattern.compile(
            "(?i)csrf|xsrf|nonce|authenticity[_-]?token|request[_-]?verification");

    static SessionWrites of(String session, List<InjectRule> rules) {
        return new SessionWrites(session, rules.stream().filter(InjectRule::enabled).map(SessionWrites::field)
                .filter(field -> !field.isEmpty()).collect(Collectors.toUnmodifiableSet()),
                rules.stream().filter(rule -> rule.enabled() && rule.target() == InjectRule.Target.REQUEST_STRIP_IDENTITY)
                        .findFirst().map(rule -> IdentityScrubber.fromConfig(rule.staticValue())).orElse(null));
    }

    /** Labels of the enabled {@code rules} that write a field the session decided, e.g. "Header Authorization". */
    List<String> replacedBy(List<InjectRule> rules) {
        return rules.stream().filter(rule -> rule.enabled() && replaces(rule)).map(SessionWrites::label).distinct().toList();
    }

    private boolean replaces(InjectRule rule) {
        String field = field(rule);
        if (field.isEmpty() || PER_REQUEST.matcher(field).find()) return false;
        boolean written = fields.contains(field)
                || field.startsWith("cookie ") && fields.contains("header cookie")
                || field.equals("header cookie") && fields.stream().anyMatch(own -> own.startsWith("cookie "));
        if (written) return rule.writeStrategy() != InjectRule.WriteStrategy.SKIP_IF_PRESENT;
        if (stripped == null || rule.target() == InjectRule.Target.REQUEST_REMOVE_HEADER) return false;
        return switch (rule.target()) {
            case REQUEST_HEADER, REQUEST_AWS_SIGV4 -> stripped.isIdentityHeader(field.substring("header ".length()));
            case REQUEST_COOKIE -> stripped.isIdentityCookie(rule.targetSelector());
            case REQUEST_QUERY_PARAMETER -> stripped.isIdentityQueryParameter(rule.targetSelector());
            default -> false;
        };
    }

    // shortcut: whole-message regex and raw body rules are not recognised, add them when someone signs in through one
    private static String field(InjectRule rule) {
        return switch (rule.target()) {
            case REQUEST_HEADER, REQUEST_REMOVE_HEADER -> "header " + rule.targetSelector().strip().toLowerCase(Locale.ROOT);
            case REQUEST_AWS_SIGV4 -> "header authorization";
            case REQUEST_COOKIE -> "cookie " + rule.targetSelector();
            case REQUEST_QUERY_PARAMETER -> "query " + rule.targetSelector();
            case REQUEST_FORM_FIELD, REQUEST_JSON_PATH -> "body " + rule.targetSelector();
            default -> "";
        };
    }

    private static String label(InjectRule rule) {
        return switch (rule.target()) {
            case REQUEST_HEADER, REQUEST_REMOVE_HEADER -> "Header " + rule.targetSelector();
            case REQUEST_AWS_SIGV4 -> "AWS SigV4 signature";
            case REQUEST_COOKIE -> "Cookie " + rule.targetSelector();
            case REQUEST_QUERY_PARAMETER -> "Query " + rule.targetSelector();
            default -> "Body " + rule.targetSelector();
        };
    }
}
