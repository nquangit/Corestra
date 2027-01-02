package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.http.cookie.CookieJar;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.RowActions;
import org.junit.jupiter.api.Test;

import javax.swing.JList;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CredentialsViewTest {
    private static final String URI = "otpauth://totp/Corestra?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Test
    void followsProfileOrderAndShowsDisabledActorsAndOnlyUsableGroups() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var provider = new AuthProvider("p", "Provider", "", true, "", "", "", List.of(), List.of(), List.of(), null, null);
            var alice = new AuthProfile("a", "Alice", "owner", "p", Map.of("password", "a"), AuthState.empty(), false);
            var zoe = new AuthProfile("z", "Zoe", "", "p", Map.of("login", "z"), AuthState.empty(), true);
            var archived = profile("archived", "Archived", "password", "c").withArchived(true);
            var view = new CredentialsView(() -> List.of(provider), () -> List.of(zoe,
                    profile("m", "Alice", "otp", URI), archived, AuthProfile.anonymous("anon", "Anonymous", "p"),
                    profile("guest", "Guest", "otp", Totp.EMPTY_URI), alice), ignored -> { }, ignored -> { }, () -> 0L);

            assertEquals(List.of("Alice #1 (owner) (off)", "password of Alice #1", "Zoe", "login of Zoe",
                    "Alice #2", "otp of Alice #2"), names(list(view)));
        });
    }

    @Test
    void sessionsDefaultClosedAndRememberOpeningWithRawValuesAndScopedCookies() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String raw = "ab".repeat(1200);
            var state = new AuthState(Map.of("token", raw, CookieJar.KEY,
                    "SID=jar; Domain=app.test; HostOnly; Path=/admin\nold=deleted; Removed"),
                    Map.of("Authorization", URI), Map.of("SID", "direct", "blank", " "), 0, 0);
            var alice = profile("a", "Alice", "password", "abc").withState(state);
            var prefs = new HashMap<String, String>();
            var copies = new ArrayList<String>();
            var view = new CredentialsView(List::of, () -> List.of(alice), ignored -> { }, copies::add, () -> 0L);
            view.usePreferences(prefs::get, prefs::put);
            JList<?> list = list(view);
            assertEquals(List.of("Alice", "password of Alice", "Tokens and cookies of Alice"), names(list));
            press(list, 2);
            assertEquals("a/session", prefs.get("corestra.credentials.collapsed"));

            var reopened = new CredentialsView(List::of, () -> List.of(alice), ignored -> { }, copies::add, () -> 0L);
            reopened.usePreferences(prefs::get, prefs::put);
            JList<?> rows = list(reopened);
            assertEquals(List.of("Alice", "password of Alice", "Tokens and cookies of Alice", "token of Alice",
                    "header Authorization of Alice", "cookie SID of Alice", "cookie SID · app.test /admin of Alice"), names(rows));
            press(rows, 3);
            press(rows, 4);
            assertEquals(List.of(raw, URI), copies);
        });
    }

    @Test
    void clickAndKeyboardCopyAtTheClockAndShowInlineFeedback() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            long offset = Totp.clockOffsetMillis();
            var clock = new AtomicLong(58_000 - offset);
            var copies = new ArrayList<String>();
            var profiles = List.of(profile("a", "Alice", "password", "  raw\nvalue  "), profile("b", "Bob", "otp", URI));
            var view = new CredentialsView(List::of, () -> profiles, ignored -> { }, copies::add, clock::get);
            JList<?> list = list(view);
            press(list, 1);
            assertEquals(List.of("  raw\nvalue  "), copies);
            assertEquals("Copied", description(list, 1));
            assertEquals(4, list.getModel().getSize());
            list.setSelectedIndex(3);
            key(list, RowActions.menuShortcut(KeyEvent.VK_C, 0));
            assertEquals(Totp.code(URI, clock.get()), copies.getLast());
            assertEquals("Copied · expires in 2 s", description(list, 3));
            clock.addAndGet(2_000);
            view.refresh();
            assertNull(description(list, 1));
            assertNull(description(list, 3));
            key(list, KeyStroke.getKeyStroke("ENTER"));
            assertEquals(Totp.code(URI, clock.get()), copies.getLast());
            assertFalse(copies.contains(URI));
        });
    }

    @Test
    void busyClipboardAndInvalidTotpDoNotMarkARowCopied() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var attempts = new AtomicInteger();
            var profiles = List.of(profile("a", "Alice", "password", "x"),
                    profile("b", "Bob", "otp", "otpauth://totp/x?secret=bad!"));
            var view = new CredentialsView(List::of, () -> profiles, ignored -> { }, text -> {
                attempts.incrementAndGet();
                throw new IllegalStateException("Clipboard is busy");
            }, () -> 0L);
            JList<?> list = list(view);
            press(list, 1);
            assertEquals(1, attempts.get());
            assertNull(description(list, 1));
            press(list, 3);
            assertEquals(1, attempts.get());
            assertTrue(description(list, 3).contains("invalid Base32"));
        });
    }

    @Test
    void filterMatchesOnlyKeysAndTemporarilyOpensMatchingGroups() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var profiles = new ArrayList<>(IntStream.range(0, FilterField.FROM)
                    .mapToObj(n -> profile("p" + n, "Person " + n, "password", "value")).toList());
            var state = new AuthState(Map.of("csrfToken", "c", "other", "o"), Map.of(), Map.of(), 0, 0);
            profiles.add(profile("a", "Alice", "login", "a").withState(state));
            var view = new CredentialsView(List::of, () -> profiles, ignored -> { }, ignored -> { }, () -> 0L);
            var prefs = new HashMap<>(Map.of("corestra.credentials.collapsed", "a"));
            view.usePreferences(prefs::get, prefs::put);
            FilterField filter = find(view, FilterField.class);
            JList<?> list = list(view);
            assertTrue(filter.isVisible());
            assertEquals("Alice", names(list).getFirst());
            assertFalse(names(list).contains("login of Alice"));
            filter.setText("csrf");
            assertEquals(List.of("Alice", "Tokens and cookies of Alice", "csrfToken of Alice"), names(list));
            assertEquals("1 of 16", filter.countText());
            filter.setText("Alice");
            assertEquals(List.of("Alice", "login of Alice", "Tokens and cookies of Alice"), names(list));
            filter.setText("no matching key");
            assertEquals(List.of(), names(list));
            assertEquals("0 of 16", filter.countText());
            filter.setText("");
            assertFalse(names(list).contains("login of Alice"));
            assertEquals("a", prefs.get("corestra.credentials.collapsed"));
        });
    }

    @Test
    void stableRefreshLeavesModelAndSelectionAloneAndResizeRemeasuresRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var profile = profile("a", "Alice", "password", "a".repeat(200));
            var view = new CredentialsView(List::of, () -> List.of(profile), ignored -> { }, ignored -> { }, () -> 0L);
            JList<?> list = list(view);
            var model = list.getModel();
            var row = model.getElementAt(1);
            var changes = new AtomicInteger();
            model.addListDataListener(new ListDataListener() {
                @Override public void intervalAdded(ListDataEvent event) { changes.incrementAndGet(); }
                @Override public void intervalRemoved(ListDataEvent event) { changes.incrementAndGet(); }
                @Override public void contentsChanged(ListDataEvent event) { changes.incrementAndGet(); }
            });
            list.setSelectedIndex(1);
            view.refresh();
            assertSame(row, list.getSelectedValue());
            assertEquals(0, changes.get());
            int wide = list.getCellBounds(1, 1).height;
            list.setFixedCellHeight(20);
            list.setSize(280, 2000);
            assertTrue(list.getCellBounds(1, 1).height > wide);
        });
    }

    @Test
    void theSessionHeadingCarriesThePillOfAuthProfilesAndTheFullTimeOnHover() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            long now = 1_000_000_000L;
            var state = new AuthState(Map.of("token", "t"), Map.of(), Map.of(), now - 3 * 86_400_000L, 1L);
            var provider = new AuthProvider("p", "Provider", "", true, "", "", "", List.of(), List.of(), List.of(), null, null);
            var alice = new AuthProfile("a", "Alice", "", "p", Map.of("password", "a"), state, true);
            var view = new CredentialsView(() -> List.of(provider), () -> List.of(alice), ignored -> { }, ignored -> { }, () -> now);
            JList<?> list = list(view);
            list.doLayout();
            String full = AuthProfilesPanel.authState(alice, provider, now).text();
            assertTrue(list.getModel().getElementAt(2).toString().contains("fact=Expired 3 days ago"));
            assertTrue(description(list, 2).contains(full));
            var cell = list.getCellBounds(2, 2);
            var hints = new java.util.HashSet<String>();
            for (int x = 300; x < 600; x += 10) hints.add(list.getToolTipText(new MouseEvent(list, MouseEvent.MOUSE_MOVED, 0, 0,
                    x, cell.y + cell.height / 2, 0, false)));
            assertTrue(hints.contains(full), hints.toString());
        });
    }

    private static AuthProfile profile(String id, String name, String key, String value) {
        return new AuthProfile(id, name, "", AuthProfile.MANUAL_PROVIDER_ID, Map.of(key, value), AuthState.empty(), true);
    }

    private static JList<?> list(CredentialsView view) {
        view.refresh();
        JList<?> list = find(view, JList.class);
        list.setSize(600, 2000);
        return list;
    }

    private static <T extends Component> T find(Container parent, Class<T> type) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            if (child instanceof Container nested) {
                T found = find(nested, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static List<String> names(JList<?> list) {
        return IntStream.range(0, list.getModel().getSize()).mapToObj(index -> list.getAccessibleContext()
                .getAccessibleChild(index).getAccessibleContext().getAccessibleName()).toList();
    }

    private static String description(JList<?> list, int row) {
        return list.getAccessibleContext().getAccessibleChild(row).getAccessibleContext().getAccessibleDescription();
    }

    private static void press(JList<?> list, int row) {
        var cell = list.getCellBounds(row, row);
        list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_PRESSED, 0, 0,
                cell.x + 8, cell.y + 4, 1, false, MouseEvent.BUTTON1));
    }

    private static void key(JList<?> list, KeyStroke stroke) {
        Object action = list.getInputMap().get(stroke);
        list.getActionMap().get(action).actionPerformed(new ActionEvent(list, ActionEvent.ACTION_PERFORMED, "test"));
    }

    @Test
    void companiesAreHeadingsThatFoldAndAreRememberedAndFound() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var prefs = new HashMap<String, String>();
            List<AuthProfile> people = List.of(profile("1", "maker", "pw", "globex-pw").withGroup("GLOBEX"), profile("2", "me", "pw", "x"),
                    profile("3", "maker", "pw", "acme-pw").withGroup("ACME"));
            var view = new CredentialsView(List::of, () -> people, ignored -> { }, ignored -> { }, () -> 0L);
            view.usePreferences(prefs::get, prefs::put);
            JList<?> list = list(view);
            int all = list.getModel().getSize();
            assertEquals(9, all, names(list).toString());
            press(list, 0);
            assertEquals(all - 2, list(view).getModel().getSize(), names(list).toString());
            var reopened = new CredentialsView(List::of, () -> people, ignored -> { }, ignored -> { }, () -> 0L);
            reopened.usePreferences(prefs::get, prefs::put);
            assertEquals(all - 2, list(reopened).getModel().getSize());
        });
    }
}
