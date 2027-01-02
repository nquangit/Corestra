package dev.nquangit.corestra.ui.session;

import burp.api.montoya.http.message.requests.HttpRequest;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.analysis.AuthProviderFlowAnalyzer;
import dev.nquangit.corestra.auth.runtime.AuthManager;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.integration.SessionTake;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionProfile;
import dev.nquangit.corestra.ui.access.AccessTables;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.util.UniqueLabels;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * "Take session for" a user, from Burp's context menu: reads the session one request carries, shows what will be stored
 * and what it replaces, and stores it after one OK. Nothing is stored when a value the user's session needs is missing.
 */
public final class TakeSessionDialog {
    /** Menu label. */
    public static final String TITLE = "Take session for";

    private final SessionManager sessions;
    private final AuthManager auth;
    private final Supplier<List<AuthProfile>> active;
    private final Function<String, Optional<AuthProvider>> providers;
    private final Supplier<List<FlowDefinition>> flows;
    private final Runnable changed;

    /**
     * @param active  Auth Profiles that are not archived
     * @param changed run on the EDT after a session was stored
     */
    public TakeSessionDialog(SessionManager sessions, AuthManager auth, Supplier<List<AuthProfile>> active,
                             Function<String, Optional<AuthProvider>> providers, Supplier<List<FlowDefinition>> flows, Runnable changed) {
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.auth = Objects.requireNonNull(auth, "auth");
        this.active = Objects.requireNonNull(active, "active");
        this.providers = Objects.requireNonNull(providers, "providers");
        this.flows = Objects.requireNonNull(flows, "flows");
        this.changed = Objects.requireNonNull(changed, "changed");
    }

    /** Auth Profiles a session can be taken for (id, menu text): not Anonymous, not with a missing or disabled Auth Provider. */
    public List<Choice> choices() {
        List<AuthProfile> offered = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (AuthProfile profile : active.get()) {
            AuthProvider provider = providers.apply(profile.providerId()).orElse(null);
            if (profile.anonymous() || (!profile.manualAuth() && (provider == null || !provider.enabled()))) continue;
            offered.add(profile);
            names.add(profile.label() + (profile.enabled() ? "" : " (off)") + "  —  " + (provider == null ? "Manual" : provider.name()));
        }
        List<String> labels = UniqueLabels.of(names);
        return java.util.stream.IntStream.range(0, labels.size()).mapToObj(i -> new Choice(offered.get(i).id(), labels.get(i))).toList();
    }

    /** One user in the menu. */
    public record Choice(String authProfileId, String label) { }

    /** Reads {@code request} for the Auth Profile, asks, and stores. */
    public void open(String authProfileId, HttpRequest request, Component anchor) {
        String source = request.method() + " " + (request.httpService() == null ? "" : request.httpService().host()) + request.path();
        List<String> headers = request.headers().stream().map(h -> h.name() + ": " + h.value()).toList();
        String path = request.path();
        Callable<Preview> read = () -> read(authProfileId, path, headers);
        background(anchor, read, preview -> confirm(preview, read, source, anchor));
    }

    /** What the request gives the user now; throws when the menu would no longer offer that user. */
    Preview read(String authProfileId, String path, List<String> headers) {
        AuthProfile profile = active.get().stream().filter(p -> p.id().equals(authProfileId)).findFirst().orElse(null);
        if (profile == null || choices().stream().noneMatch(choice -> choice.authProfileId().equals(authProfileId))) {
            throw new IllegalStateException("the Auth Profile was deleted or archived, or its Auth Provider was turned off.");
        }
        AuthProvider provider = providers.apply(profile.providerId()).orElse(null);
        SessionTake take = SessionTake.read(profile, provider, active.get(),
                provider == null ? java.util.Set.of() : AuthProviderFlowAnalyzer.loginOutputs(provider, flows.get()), auth,
                path, headers, System.currentTimeMillis());
        String other = sessions.otherUserNamed(authProfileId, headers).orElse("");
        if (!other.isEmpty()) {
            take = take.withWarning("This request asks for " + other + ", not '" + profile.name() + "'. Corestra puts that user's session"
                    + " in when it is sent, so the values here are of whoever was logged in when it was captured.");
        }
        return new Preview(profile, take, useNotes(profile, sessions.linkedProfileOf(profile.id()).orElse(null)));
    }

    /** What the user is asked to confirm. */
    record Preview(AuthProfile profile, SessionTake take, List<String> use) {
        /** Whether storing now does what {@code shown} said (the expiry and warnings move with the clock). */
        boolean still(Preview shown) {
            return take.values().equals(shown.take.values()) && take.problems().equals(shown.take.problems())
                    && take.notes().equals(shown.take.notes());
        }
    }

    private void confirm(Preview preview, Callable<Preview> read, String source, Component anchor) {
        AuthProfile profile = preview.profile();
        String title = TITLE + " " + profile.name();
        if (!preview.take().problems().isEmpty()) {
            MessageDialogs.showMessageDialog(anchor, "Nothing was stored for '" + profile.name() + "'.\n" + source + "\n\n"
                    + String.join("\n\n", preview.take().problems()), title, JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (!FormDialogs.showForm(anchor, form(preview.take(), profile.name(), source, preview.use()), title, "session.take")) return;
        background(anchor, () -> storeIfStill(preview, read, source), result -> {
            if (result instanceof Preview now) {
                Toast.warn(anchor, "Nothing was stored yet: the session or its rules changed while the window was open. Check the values again.");
                confirm(now, read, source, anchor);
                return;
            }
            AuthProfile saved = (AuthProfile) result;
            changed.run();
            List<String> names = preview.take().values().stream().map(SessionTake.Value::name).toList();
            Toast.success(anchor, "Session of " + saved.name() + " taken (" + (names.size() > 6 ? names.size() + " values" : String.join(", ", names)) + ")");
        });
    }

    /** The profile stored as {@code shown} said, or what there is to confirm now: a login, live extract or an edit may have changed it meanwhile. */
    Object storeIfStill(Preview shown, Callable<Preview> read, String source) throws Exception {
        Preview now = read.call();
        return now.still(shown) ? sessions.takeSession(shown.profile().id(), now.take().taken(), source) : now;
    }

    /** Where the stored session is not used yet. */
    static List<String> useNotes(AuthProfile profile, SessionProfile linked) {
        List<String> notes = new ArrayList<>();
        if (!profile.enabled()) notes.add("The Auth Profile is off: turn it on to use this session.");
        if (linked == null || !linked.enabled()) {
            notes.add("Live Burp traffic does not use it: " + (linked == null ? "no Session profile is linked" : "its Session profile is off")
                    + ". Turn it on with \"Use for live traffic…\" on the Auth Profile.");
        }
        return notes;
    }

    /** The confirm form: request, values, expiry, then warnings and notes. */
    static JPanel form(SessionTake take, String profileName, String source, List<String> use) {
        JPanel top = column();
        add(top, source, UiPalette.text());
        add(top, "OK stores these values as " + profileName + "'s current session, wherever Corestra sends as " + profileName + ".", UiPalette.muted());

        DefaultTableModel model = new DefaultTableModel(new Object[]{"Value", "New", "Current", "Read from"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        for (SessionTake.Value value : take.values()) {
            model.addRow(new Object[]{value.name(), value.value(), value.current().isEmpty() ? "—"
                    : value.current().equals(value.value()) ? "same" : value.current(), value.from()});
        }
        JTable table = new JTable(model) {
            @Override public String getToolTipText(MouseEvent event) { // the full text of a clipped cell
                int row = rowAtPoint(event.getPoint()), column = columnAtPoint(event.getPoint());
                if (row < 0 || column < 0) return null;
                Component cell = prepareRenderer(getCellRenderer(row, column), row, column);
                return cell.getPreferredSize().width <= getCellRect(row, column, false).width ? null
                        : Tooltips.text(String.valueOf(getValueAt(row, column)));
            }
        };
        AccessTables.fit(table, 0, 3); // a cookie is named with its host
        JScrollPane scroll = new JScrollPane(table);
        int rows = Math.max(2, Math.min(8, model.getRowCount()));
        int line = Math.max(28, table.getFontMetrics(table.getFont()).getHeight() + 6); // Burp's own row height, or more with a large font
        scroll.setPreferredSize(new Dimension(Math.max(760, Math.min(1100, table.getPreferredSize().width)),
                table.getTableHeader().getPreferredSize().height + line * rows + 6));

        JPanel bottom = column();
        take.warnings().forEach(warning -> add(bottom, "⚠ " + warning, UiPalette.Tone.WARN.foreground()));
        add(bottom, take.expiry(), UiPalette.text());
        use.forEach(note -> add(bottom, note, UiPalette.text()));
        take.notes().forEach(note -> add(bottom, note, UiPalette.muted()));

        JPanel form = new JPanel(new BorderLayout(0, 8));
        form.add(top, BorderLayout.NORTH);
        form.add(scroll, BorderLayout.CENTER);
        form.add(bottom, BorderLayout.SOUTH);
        return form;
    }

    private static JPanel column() {
        JPanel column = new JPanel();
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
        return column;
    }

    private static void add(JPanel column, String text, Color color) {
        WrappedText line = new WrappedText(text, 760);
        line.setForeground(color);
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        line.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
        column.add(line);
    }

    /** Runs {@code work} off the EDT (a running login holds the user's lock), then {@code then}; a failure is shown and logged. */
    private static <T> void background(Component anchor, Callable<T> work, Consumer<T> then) {
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return work.call(); }

            @Override protected void done() {
                T result;
                try {
                    result = get();
                } catch (Exception failure) {
                    Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                    CorestraLog.error(CorestraLog.Area.SESSION, TITLE, "The session was not taken", CorestraLog.describe(cause));
                    MessageDialogs.showMessageDialog(anchor, "The session was not taken: " + cause.getMessage(), TITLE,
                            JOptionPane.ERROR_MESSAGE);
                    return;
                }
                then.accept(result);
            }
        }.execute();
    }
}
