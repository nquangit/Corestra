package dev.nquangit.corestra.actions;

import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.ui.contextmenu.MessageEditorHttpRequestResponse;
import burp.api.montoya.ui.hotkey.HotKeyEvent;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.http.transform.ProfileValues;
import dev.nquangit.corestra.integration.CorestraSessionHttpHandler.Person;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.session.SessionTargeting;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.ChooserPopup.Option;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;
import dev.nquangit.corestra.ui.scenario.CallDialog;
import dev.nquangit.corestra.util.Groups;

import javax.swing.text.JTextComponent;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The quick list: one key, one list with everything useful for the request in front of the user. Its person's values come
 * first, then what can be done with the request, then everybody else. Opening it sends nothing and logs nobody in.
 */
public final class QuickListAction {
    static final String THIS_REQUEST = "This request", OTHERS = "Other people", PEOPLE = "People", GENERATED = "New for every request";
    private static final Person NOBODY = new Person("", "", "", "");

    private final FlowSender sender;
    private final Supplier<List<SessionProfile>> sessionProfiles;
    private final Supplier<List<AuthProfile>> authProfiles;
    private final Function<SessionProfile, Map<String, String>> templateValues;
    private final Function<SessionProfile, String> authProfileOf;
    private final BiFunction<HttpRequest, String, Person> personOf;
    private final BiFunction<HttpRequest, String, Function<String, String>> whyNotFilled;
    private final CallDialog calls;
    private final Consumer<String> clipboard;
    private final LongSupplier clock;

    /**
     * @param authProfileOf the Auth Profile a Session profile sends as, after a bind; blank = none
     * @param personOf      whom live traffic would send a request of a tool as
     * @param whyNotFilled  per variable key, why live traffic would leave it as text in that request; null = filled
     */
    public QuickListAction(FlowSender sender, Supplier<List<SessionProfile>> sessionProfiles, Supplier<List<AuthProfile>> authProfiles,
                           Function<SessionProfile, Map<String, String>> templateValues, Function<SessionProfile, String> authProfileOf,
                           BiFunction<HttpRequest, String, Person> personOf,
                           BiFunction<HttpRequest, String, Function<String, String>> whyNotFilled, CallDialog calls,
                           Consumer<String> clipboard, LongSupplier clock) {
        this.sender = Objects.requireNonNull(sender);
        this.sessionProfiles = Objects.requireNonNull(sessionProfiles);
        this.authProfiles = Objects.requireNonNull(authProfiles);
        this.templateValues = Objects.requireNonNull(templateValues);
        this.authProfileOf = Objects.requireNonNull(authProfileOf);
        this.personOf = Objects.requireNonNull(personOf);
        this.whyNotFilled = Objects.requireNonNull(whyNotFilled);
        this.calls = Objects.requireNonNull(calls);
        this.clipboard = Objects.requireNonNull(clipboard);
        this.clock = Objects.requireNonNull(clock);
    }

    /**
     * What the key was pressed on.
     *
     * @param editor   the message editor, or null
     * @param requests the request of the editor or the selected ones
     * @param tool     Burp's tool type name
     * @param target   where a pick is written; null = it is copied
     * @param own      in a Corestra screen, where a lane or a run decides about the session
     */
    record Place(Component anchor, MessageEditorHttpRequestResponse editor, List<HttpRequestResponse> requests, String tool,
                 InsertVariableAction.Target target, boolean own) {
        static Place of(Component anchor, HotKeyEvent event) {
            boolean own = false;
            for (Component part = anchor; part != null && !own; part = part.getParent()) own = part.getClass().getName().startsWith("dev.nquangit.corestra.");
            if (event == null) return new Place(anchor, null, List.of(), "", null, own);
            MessageEditorHttpRequestResponse editor = event.messageEditorRequestResponse().orElse(null);
            // Repeater does not say that its editor can be edited; everywhere else the text box itself or Burp must.
            boolean editable = editor != null && !SessionHeaderAction.readOnly(event)
                    && editor.selectionContext() != MessageEditorHttpRequestResponse.SelectionContext.RESPONSE
                    && (anchor instanceof JTextComponent text && text.isEditable() || SessionHeaderAction.editable(event)
                    || event.isFromTool(ToolType.REPEATER));
            return new Place(anchor, editor, FlowSender.collect(event.messageEditorRequestResponse(), event.selectedRequestResponses()),
                    event.toolType() == null ? "" : event.toolType().name(), editable ? InsertVariableAction.target(editor, anchor) : null, own);
        }

        HttpRequest request() {
            return requests.size() == 1 ? requests.getFirst().request() : null;
        }
    }

    /**
     * What a variable would do in the request, by key.
     *
     * @param noValue why a profile variable has no value
     * @param text    why the placeholder would be sent as it is
     */
    private record Check(Function<String, String> noValue, Function<String, String> text) { }

    /** The list for one key press. */
    record Listing(String title, String subtitle, List<Option> rows) { }

    /** Opens the list at the caret of {@code anchor}; {@code event} = null where Burp has no message to report. */
    public void open(Component anchor, HotKeyEvent event) {
        Listing listing;
        try {
            listing = listing(Place.of(anchor, event));
        } catch (RuntimeException unreadable) {
            dev.nquangit.corestra.diagnostics.CorestraLog.error(dev.nquangit.corestra.diagnostics.CorestraLog.Area.HOTKEYS, "Quick list",
                    "Could not be opened", dev.nquangit.corestra.diagnostics.CorestraLog.describe(unreadable));
            Toast.error(anchor, "Corestra: the quick list could not be opened (" + unreadable.getMessage() + "), see Log");
            return;
        }
        boolean codes = !at(listing.rows(), 0).equals(listing.rows());
        if (!ChooserPopup.show(anchor, listing.title(), listing.subtitle(), () -> at(listing.rows(), clock.getAsLong()), codes ? 1000 : 0,
                List.of(), true)) {
            Toast.warn(anchor, "Corestra: the quick list needs a Burp window on screen. Click into one and press the key again");
        }
    }

    Listing listing(Place place) {
        long now = clock.getAsLong();
        HttpRequest request = place.request();
        Person person = request == null || place.own() ? NOBODY : personOf.apply(request, place.tool());
        Check left = new Check(ProfileValues.over(Map.of())::problem, request == null || place.own() ? key -> null : whyNotFilled.apply(request, place.tool()));
        List<Option> rows = new ArrayList<>();

        String ownId = "";
        if (!person.profileId().isEmpty()) {
            String sessionId = person.profileId();
            SessionProfile session = sessionProfiles.get().stream().filter(profile -> profile.id().equals(sessionId)).findFirst().orElse(null);
            if (session != null) {
                ownId = authProfileOf.apply(session);
                for (AuthProfile profile : authProfiles.get()) {
                    if (!profile.id().equals(ownId)) continue;
                    person = new Person(person.profileId(), AuthProfile.label(person.name(), profile.group()), person.why(), person.problem());
                    for (Option row : values(place, profile.name(), profile, now)) rows.add(row.inGroup(person.name()));
                }
                for (InsertVariableAction.Variable variable : InsertVariableAction.variables(templateValues.apply(session), now)) {
                    rows.add(variable(place, variable, person.name(), left).inGroup(person.name()));
                }
            }
        }
        actions(place, request).forEach(row -> rows.add(row.inGroup(THIS_REQUEST)));
        String group = rows.isEmpty() || person.profileId().isEmpty() ? PEOPLE : OTHERS;
        people(place, ownId, left, now).forEach(row -> rows.add(row.inGroup(row.group() == null ? group : group + " · " + row.group())));
        rows.add(Option.folder(InsertVariableAction.RUNTIME_GROUP, "uuid, timestamp, random…", InsertVariableAction.RUNTIME.stream()
                .map(variable -> variable(place, variable, "", left)).toList()).inGroup(GENERATED));

        String title = title(place, person);
        String about = !person.problem().isEmpty() ? person.problem()
                : (request == null ? "" : FlowSender.describe(place.requests().getFirst()) + " · ") + (place.own() && request != null
                ? "{{profile.…}} is filled in Flowise and Manual Testing, not in Access Testing" : "Type to search everything, for example pas, or bob pas");
        return new Listing(title, about, List.copyOf(rows));
    }

    /** Whose request this is and why. */
    private static String title(Place place, Person person) {
        if (place.requests().size() > 1) return place.requests().size() + " requests selected: everyone";
        if (place.requests().isEmpty()) return "No request here: everyone";
        if (place.own()) return "The lane or run decides who sends this: everyone";
        if (!person.problem().isEmpty()) return (person.why().isEmpty() ? "Would be stopped as it is" : person.why()) + ": everyone";
        if (person.profileId().isEmpty()) {
            return person.why().equals("no session profile matches") ? "No session matches: everyone" : "As captured, " + person.why() + ": everyone";
        }
        return person.name() + " (" + (person.why().startsWith(SessionManager.ACTOR_HEADER) ? "from " + SessionManager.ACTOR_HEADER : person.why()) + ")";
    }

    private List<Option> values(Place place, String name, AuthProfile profile, long now) {
        return CredentialCopyAction.entries(name, profile).stream().map(entry -> {
            String detail = CredentialCopyAction.detail(entry, now);
            boolean unusable = entry.totp() && detail.startsWith("invalid:"); // as in the credential list
            return new Option(entry.key() + (entry.totp() ? " · code now" : ""), detail, false, false, unusable ? null : new Value(place, entry));
        }).toList();
    }

    private Option variable(Place place, InsertVariableAction.Variable variable, String person, Check left) {
        String key = variable.placeholder().replaceFirst("^\\{\\{(totp:)?", "").replaceFirst("}}$", "");
        String problem = ProfileValues.isProfileKey(key) ? left.noValue().apply(key) : null;
        String text = left.text().apply(key);
        String label = variable.placeholder().replaceFirst("(profile\\.[^.]{18})[^.]{4,}", "$1…"); // the key at the end stays in view
        return new Option(label, problem != null ? problem : text != null ? "stays text: " + text
                : variable.placeholder().startsWith("{{totp:") ? "the code when it is sent" : variable.detail(), false, false,
                problem != null ? null : new Variable(place, variable.placeholder(), person, text));
    }

    /** Functions, flows and other sessions for the request in front of the user. */
    private List<Option> actions(Place place, HttpRequest request) {
        List<Option> rows = new ArrayList<>();
        if (place.requests().isEmpty()) return rows;
        boolean live = request != null && !place.own();
        if (live && place.target() != null && place.tool().equals(ToolType.REPEATER.name())) {
            rows.add(new Option(CallDialog.BEFORE, "", false, false, new Step("Enter opens the form", () -> calls.open(place.anchor(), place.editor(), true))));
            rows.add(new Option(CallDialog.AFTER, "", false, false, new Step("Enter opens the form", () -> calls.open(place.anchor(), place.editor(), false))));
        }
        send(rows, place, sender.flowise(), "Flowise");
        if (sender.manual() != null) send(rows, place, sender.manual(), "Manual Testing");
        if (live && place.editor() != null) {
            List<SessionTargeting.Candidate> candidates = place.target() == null ? List.of()
                    : SessionSelectAction.candidates(sessionProfiles.get(), request, place.tool());
            List<String> anonymous = authProfiles.get().stream().filter(AuthProfile::anonymous).map(AuthProfile::id).toList();
            rows.add(place.target() == null ? new Option("Become someone else", "this request cannot be edited, send it to Repeater first", false, false, null)
                    : candidates.isEmpty() ? new Option("Become someone else", "no Session Handler profile yet", false, false, null)
                    : Option.folder("Become someone else", "sets the headers of the session", does("Enter changes the headers of this request",
                    SessionSelectAction.options(candidates, profile -> anonymous.contains(profile.linkedAuthProfileId()), SessionSelectAction.groups(authProfiles.get()), place.editor(), place.anchor()))));
        }
        return rows;
    }

    /** The open flow as a row of its own, the others one level down. */
    private void send(List<Option> rows, Place place, FlowWorkspaceController target, String name) {
        String says = place.requests().size() == 1 ? "Enter adds this request" : "Enter adds the " + place.requests().size() + " requests";
        List<Option> flows = does(says, sender.destinations(target, place.requests(), place.anchor()));
        FlowDefinition open = target.activeFlow();
        if (open != null && flows.getFirst().current()) {
            Option first = flows.getFirst();
            rows.add(new Option("Send to " + name + ": " + first.label(), first.detail(), false, false, first.onPick()));
            flows = flows.subList(1, flows.size());
        }
        rows.add(Option.folder("Send to " + name + " flow", open == null ? "" : "another one, or a new one", flows));
    }

    /** {@code rows} saying what Enter does; none of them stays through every filter. */
    private static List<Option> does(String says, List<Option> rows) {
        return rows.stream().map(row -> new Option(row.label(), row.detail(), row.current(), false,
                row.onPick() == null || row.folder() ? row.onPick() : new Step(says, row.onPick()), row.group(), does(says, row.children()), row.path())).toList();
    }

    /** One level per person or data profile: its values, then the variables that read it whatever the session. */
    private List<Option> people(Place place, String ownId, Check left, long now) {
        Map<String, List<InsertVariableAction.Variable>> variables = InsertVariableAction.profileVariables(now);
        List<Option> rows = new ArrayList<>();
        List<AuthProfile> profiles = authProfiles.get();
        for (People person : People.of(profiles)) {
            if (person.profile().id().equals(ownId)) continue;
            List<Option> values = new ArrayList<>(values(place, person.label(), person.profile(), now));
            variables.getOrDefault(person.profile().name(), List.of()).forEach(variable -> values.add(variable(place, variable, person.label(), left)));
            if (!values.isEmpty()) rows.add(level(person.row(person.shown()), values).known(person.row(person.label())).inGroup(
                    person.profile().group().isEmpty() ? null : person.heading()));
        }
        profiles.forEach(profile -> variables.remove(profile.name()));
        variables.forEach((name, readable) -> rows.add(level(name, readable.stream().map(variable -> variable(place, variable, name, left)).toList())));
        return rows;
    }

    private static Option level(String name, List<Option> values) {
        return Option.folder(name, values.size() + (values.size() == 1 ? " value" : " values"), values);
    }

    /** {@code rows} with the TOTP codes of {@code now}. */
    static List<Option> at(List<Option> rows, long now) {
        return rows.stream().map(row -> row.folder() ? new Option(row.label(), row.detail(), row.current(), row.action(), row.onPick(), row.group(), at(row.children(), now), row.path())
                : row.onPick() instanceof Value value && value.entry().totp()
                ? new Option(row.label(), CredentialCopyAction.detail(value.entry(), now), false, false, value, row.group(), List.of()) : row).toList();
    }

    private static String says(Place place) {
        InsertVariableAction.Target target = place.target();
        return target == null ? "Enter copies" : (target.start() == target.end() ? "Enter inserts at the caret" : "Enter replaces the selection") + " · Ctrl+C copies";
    }

    private static void told(Place place, String done, String said) {
        if (said.startsWith("Corestra: " + done)) Toast.success(place.anchor(), said);
        else Toast.warn(place.anchor(), said);
    }

    /** What a pick does, for the footer. */
    private record Step(String says, Runnable step) implements ChooserPopup.Action {
        @Override public void run() { step.run(); }
    }

    /** A stored value as it is, or the TOTP code of the moment it is picked. */
    private final class Value implements ChooserPopup.Action {
        private final Place place;
        private final CredentialCopyAction.Entry entry;

        Value(Place place, CredentialCopyAction.Entry entry) { this.place = place; this.entry = entry; }

        CredentialCopyAction.Entry entry() { return entry; }

        @Override public String says() { return QuickListAction.says(place); }

        @Override public Runnable copy() { return () -> told(place, "copied", CredentialCopyAction.copy(entry, clock.getAsLong(), clipboard)); }

        @Override public void run() {
            if (place.target() == null) {
                copy().run();
                return;
            }
            String[] problem = {null};
            String said = CredentialCopyAction.give(entry, clock.getAsLong(), text -> problem[0] = InsertVariableAction.write(place.target(), text), "inserted");
            if (problem[0] == null) told(place, "inserted", said);
            else Toast.warn(place.anchor(), "Corestra: not inserted, " + problem[0] + ". " + CredentialCopyAction.copy(entry, clock.getAsLong(), clipboard).replaceFirst("^Corestra: ", "Instead: "));
        }
    }

    /** A {@code {{placeholder}}}. */
    private final class Variable implements ChooserPopup.Action {
        private final Place place;
        private final String placeholder, person, text;

        /** @param text why the placeholder would be sent as it is, or null */
        Variable(Place place, String placeholder, String person, String text) { this.place = place; this.placeholder = placeholder; this.person = person; this.text = text; }

        @Override public String says() { return (text == null ? "" : "Sent as this text, not filled · ") + QuickListAction.says(place); }

        @Override public Runnable copy() { return () -> told(place, "copied", copied()); }

        private String copied() {
            try {
                clipboard.accept(placeholder);
                return "Corestra: copied " + placeholder + of();
            } catch (IllegalStateException busy) {
                return "Corestra: NOT copied, the clipboard is busy. Try again";
            }
        }

        private String of() { return person.isEmpty() ? "" : " (" + person + ")"; }

        @Override public void run() {
            if (place.target() == null) {
                copy().run();
                return;
            }
            String problem = InsertVariableAction.write(place.target(), placeholder);
            if (problem != null) Toast.warn(place.anchor(), "Corestra: not inserted, " + problem + ". " + copied().replaceFirst("^Corestra: ", "Instead: "));
            else if (text != null) Toast.warn(place.anchor(), "Corestra: inserted " + placeholder + ", but it is sent as this text: " + text);
            else Toast.success(place.anchor(), "Corestra: inserted " + placeholder + of());
        }
    }
}
