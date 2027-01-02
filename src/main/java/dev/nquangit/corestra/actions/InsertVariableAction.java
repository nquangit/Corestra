package dev.nquangit.corestra.actions;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.core.Range;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse;
import dev.nquangit.corestra.http.transform.ProfileValues;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.integration.SessionTrafficContexts;
import dev.nquangit.corestra.session.RequestTemplateRenderer;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionTargeting;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.util.Groups;

import javax.swing.text.JTextComponent;
import java.awt.Component;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * "Insert session variable": lists the variables a Repeater request template can use and writes the
 * chosen {@code {{placeholder}}} at the caret (or over the selection). The Session Handler resolves the
 * placeholders when the request is sent through a session (scope match or session selection).
 */
public final class InsertVariableAction {
    static final String TITLE = "Insert session variable";
    static final String NONE = "Corestra: no session variables yet. Create a Session Handler profile "
            + "(or link an Auth Profile) and run Auth Now.";
    private InsertVariableAction() {
    }

    /**
     * One insertable placeholder.
     *
     * @param placeholder text written into the request, e.g. {@code {{auth.token}}} or {@code {{totp:credentials.otp}}}
     * @param detail raw preview or the profiles offering it
     */
    public record Variable(String placeholder, String detail) {
    }

    /** What the picker offers: the variables and which session they come from. */
    public record Offer(SessionProfile matched, List<Variable> variables) {
        /** Subtitle telling the user which session will resolve the placeholders. */
        public String subtitle() {
            return matched != null ? "Session: " + matched.displayName() + " (resolved when sent)"
                    : "No session matches this request yet: select one (session header) before sending, or read any profile";
        }
    }

    /**
     * Variables for {@code request}: the matching session's (scope already met) with value previews, otherwise
     * every profile's keys with the profiles that offer them.
     */
    public static Offer offer(List<SessionProfile> profiles, HttpRequest request,
                              Function<SessionProfile, Map<String, String>> values, long epochMillis) {
        SessionProfile matched = !FlowSender.readable(request) ? null : SessionTargeting.plan(profiles, SessionTrafficContexts.fromRequest(request, "REPEATER"))
                .stream().filter(c -> c.selectable() && c.headers().isEmpty() && c.profile().enabled())
                .map(SessionTargeting.Candidate::profile).findFirst().orElse(null);
        List<Variable> variables = new ArrayList<>(matched != null ? variables(values.apply(matched), epochMillis)
                : union(profiles.stream().map(p -> Map.entry(p.name(), values.apply(p))).toList()));
        if (!variables.isEmpty()) variables.addAll(RUNTIME); // runtime values also render only through a session
        return new Offer(matched, List.copyOf(variables));
    }

    /** Label of the drill-down row holding {@link #RUNTIME}. */
    static final String RUNTIME_GROUP = "Runtime values";

    /** Label of the drill-down row holding {@link #profileVariables}. */
    static final String PROFILES_GROUP = "Any profile";

    /** {@code {{profile.*}}} placeholders by profile name; they need no session. */
    static Map<String, List<Variable>> profileVariables(long epochMillis) {
        Map<String, List<Variable>> groups = new LinkedHashMap<>();
        for (ProfileValues.Profile profile : ProfileValues.all()) {
            Map<String, String> values = new LinkedHashMap<>();
            profile.values().forEach((key, value) -> values.put(profile.keyOf(key), value));
            if (!values.isEmpty()) {
                groups.computeIfAbsent(profile.name(), name -> new ArrayList<>()).addAll(variables(values, epochMillis));
            }
        }
        return groups;
    }

    /** Profile name → its group; a name that Auth Profiles of several groups have is in {@link #SHARED_NAME}, as no placeholder can tell them apart. */
    private static Map<String, String> profileGroups() {
        Map<String, String> groups = new java.util.HashMap<>();
        for (ProfileValues.Profile profile : ProfileValues.all()) {
            if (profile.namespaces().contains("credentials")) groups.merge(profile.name(), profile.group(), (a, b) -> a.equalsIgnoreCase(b) ? a : SHARED_NAME);
        }
        return groups;
    }

    static final String SHARED_NAME = "Same name in several groups";

    /** {@code auth.token} of {@code {{profile.alice.auth.token}}}: a long profile name would push the key out of view. */
    static String shortName(Variable profileVariable) {
        return profileVariable.placeholder().replaceFirst("^\\{\\{(totp:)?profile\\.[^.]+\\.", "$1").replace("}}", "");
    }

    /** Generated per send; the same placeholder twice in one request gets one value. */
    static final List<Variable> RUNTIME = List.of(
            new Variable("{{runtime.uuid}}", "Random UUID v4, new per send"),
            new Variable("{{runtime.timestamp}}", "Epoch milliseconds at send"),
            new Variable("{{runtime.epoch}}", "Epoch seconds at send"),
            new Variable("{{runtime.isoTime}}", "UTC time, ISO-8601"),
            new Variable("{{runtime.randomAlnum.8}}", "8 random letters/digits"),
            new Variable("{{runtime.randomHex.16}}", "16 random hex characters"),
            new Variable("{{runtime.randomDigits.6}}", "6 random digits"),
            new Variable("{{runtime.randomInt.1.100}}", "Random integer 1..100"));

    /** Placeholders with previews for one profile's values; TOTP secrets become {@code {{totp:key}}} with the live code. */
    static List<Variable> variables(Map<String, String> values, long epochMillis) {
        List<Variable> variables = new ArrayList<>();
        values.forEach((key, value) -> {
            if (!nameable(key)) return;
            if (Totp.isUri(value)) {
                variables.add(new Variable(RequestTemplateRenderer.totpPlaceholder(key), totpPreview(value, epochMillis)));
            } else {
                variables.add(new Variable(RequestTemplateRenderer.placeholder(key), preview(key, value)));
            }
        });
        return List.copyOf(variables);
    }

    /** A key with a pipe or brace cannot be written in any placeholder, so it is not offered. */
    private static boolean nameable(String key) {
        return key.chars().noneMatch(c -> c == '|' || c == '{' || c == '}');
    }

    /** Every key of {@code valuesByName} (profile name → values) once, with the names offering it. */
    static List<Variable> union(List<Map.Entry<String, Map<String, String>>> valuesByName) {
        Map<String, List<String>> owners = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, String>> profile : valuesByName) {
            profile.getValue().forEach((key, value) -> {
                if (!nameable(key)) return;
                owners.computeIfAbsent(
                        Totp.isUri(value) ? RequestTemplateRenderer.totpPlaceholder(key) : RequestTemplateRenderer.placeholder(key),
                        ignored -> new ArrayList<>()).add(profile.getKey());
            });
        }
        List<Variable> variables = new ArrayList<>();
        owners.forEach((placeholder, names) -> variables.add(new Variable(placeholder, String.join(", ", names))));
        return List.copyOf(variables);
    }

    static String preview(String key, String value) {
        // Tokens can be kilobytes long: show only the start so the chooser stays readable.
        return value.isEmpty() ? "(empty)" : ChooserPopup.clip(value, 8);
    }

    private static String totpPreview(String secret, long epochMillis) {
        if (Totp.isEmpty(secret)) return "TOTP (no secret yet)";
        try {
            return "TOTP " + Totp.code(secret, epochMillis) + " · " + Totp.secondsRemaining(secret, epochMillis) + "s";
        } catch (IllegalArgumentException exception) {
            return "TOTP (invalid secret)";
        }
    }

    /** {@code raw} with bytes {@code [start, end)} replaced by {@code text} (UTF-8); offsets are clamped. */
    static byte[] splice(byte[] raw, int start, int end, String text) {
        int from = Math.max(0, Math.min(start, raw.length));
        int to = Math.max(from, Math.min(end, raw.length));
        byte[] insert = text.getBytes(StandardCharsets.UTF_8);
        byte[] result = new byte[raw.length - (to - from) + insert.length];
        System.arraycopy(raw, 0, result, 0, from);
        System.arraycopy(insert, 0, result, from, insert.length);
        System.arraycopy(raw, to, result, from + insert.length, raw.length - to);
        return result;
    }

    /**
     * Where a pick is written, captured when the picker opens (the picker then takes focus).
     *
     * @param editor the Burp editor event, or null for a text box of Corestra's own
     * @param text Burp's editor text component when the event came from one, else null
     * @param start selection start (caret when nothing is selected), in {@code text}'s characters or else raw bytes
     * @param end selection end (exclusive)
     */
    public record Target(MessageEditorHttpRequestResponse editor, JTextComponent text, int start, int end) {
    }

    /**
     * Captures the selection now. Burp's offsets index the raw request bytes, but the user selects in the text
     * the editor shows (Pretty view reformats bodies, multi-byte UTF-8 is one character), so the visible text
     * component is used whenever the event came from one.
     */
    public static Target target(MessageEditorHttpRequestResponse editor, Component anchor) {
        if (anchor instanceof JTextComponent text && text.isEditable()) {
            return new Target(editor, text, text.getSelectionStart(), text.getSelectionEnd());
        }
        int caret = editor.caretPosition();
        Range range = editor.selectionOffsets().orElse(null);
        return new Target(editor, null, range == null ? caret : range.startIndexInclusive(),
                range == null ? caret : range.endIndexExclusive());
    }

    /** Writes {@code placeholder} over the captured selection, or at the captured caret, and says so. */
    public static void insert(Target target, String placeholder, Component anchor) {
        String problem = write(target, placeholder);
        Toast.show(anchor, "Corestra: " + (problem != null ? problem : "inserted " + placeholder));
    }

    /** Writes {@code written} over the captured selection, or at the captured caret; returns why it could not, or null. */
    static String write(Target target, String written) {
        if (target.editor() != null && target.editor().selectionContext() == MessageEditorHttpRequestResponse.SelectionContext.RESPONSE) {
            return "put the caret in the request, not the response";
        }
        if (target.text() != null) {
            JTextComponent text = target.text();
            int length = text.getDocument().getLength();
            int start = Math.max(0, Math.min(target.start(), length));
            text.select(start, Math.max(start, Math.min(target.end(), length)));
            text.replaceSelection(written); // same path as typing, so Burp keeps its message in sync
            text.requestFocusInWindow();
            return null;
        }
        HttpRequest request = target.editor().requestResponse().request();
        byte[] updated = splice(request.toByteArray().getBytes(), target.start(), target.end(), written);
        try {
            target.editor().setRequest(HttpRequest.httpRequest(request.httpService(), ByteArray.byteArray(updated)));
        } catch (RuntimeException readOnly) {
            return "this editor is read-only";
        }
        return null;
    }

    /** Shows the picker at {@code anchor}. */
    public static void choose(Component anchor, List<SessionProfile> profiles,
                              Function<SessionProfile, Map<String, String>> values,
                              MessageEditorHttpRequestResponse editor) {
        Target target = target(editor, anchor);
        Offer offer = offer(profiles, editor.requestResponse().request(), values, System.currentTimeMillis());
        List<ChooserPopup.Option> options = options(offer, v -> insert(target, v.placeholder(), anchor));
        if (options.isEmpty()) {
            Toast.show(anchor, NONE);
            return;
        }
        ChooserPopup.show(anchor, TITLE, offer.subtitle(), options);
    }

    /**
     * Shows the picker for a text box whose placeholders each actor fills with its own values.
     *
     * @param valuesByName actor name → its values
     */
    public static void choose(JTextComponent box, String subtitle, List<Map.Entry<String, Map<String, String>>> valuesByName) {
        Target target = new Target(null, box, box.getSelectionStart(), box.getSelectionEnd());
        List<Variable> variables = new ArrayList<>(union(valuesByName));
        variables.addAll(RUNTIME);
        ChooserPopup.show(box, "Insert variable", subtitle, options(new Offer(null, variables), v -> insert(target, v.placeholder(), box)));
    }

    /** Session variables first; the generated {@code {{runtime.*}}} templates folded into one drill-down row. */
    static List<ChooserPopup.Option> options(Offer offer, java.util.function.Consumer<Variable> onPick) {
        List<ChooserPopup.Option> options = new ArrayList<>();
        List<ChooserPopup.Option> runtime = new ArrayList<>();
        for (Variable v : offer.variables()) {
            ChooserPopup.Option option = new ChooserPopup.Option(v.placeholder(), v.detail(), false, false, () -> onPick.accept(v));
            (RUNTIME.contains(v) ? runtime : options).add(option);
        }
        if (!runtime.isEmpty()) {
            options.add(ChooserPopup.Option.folder(RUNTIME_GROUP + " (" + runtime.size() + ")", "uuid, timestamp, random…", runtime));
        }
        List<ChooserPopup.Option> named = new ArrayList<>();
        profileVariables(System.currentTimeMillis()).forEach((name, variables) -> named.add(ChooserPopup.Option.folder(
                name, variables.size() + " values", variables.stream().map(v -> new ChooserPopup.Option(shortName(v),
                        v.detail(), false, false, () -> onPick.accept(v))).toList())));
        Map<String, String> groups = profileGroups();
        List<ChooserPopup.Option> profiles = named;
        if (Groups.used(named, row -> groups.getOrDefault(row.label(), ""))) {
            profiles = Groups.ordered(named, row -> groups.getOrDefault(row.label(), "")).stream()
                    .map(row -> row.inGroup(Groups.heading(groups.getOrDefault(row.label(), "")))).toList();
        }
        if (!profiles.isEmpty()) {
            options.add(ChooserPopup.Option.folder(PROFILES_GROUP, "a named profile, whatever the session", profiles));
        }
        return options;
    }
}
