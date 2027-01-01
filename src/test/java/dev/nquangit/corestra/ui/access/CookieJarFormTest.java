package dev.nquangit.corestra.ui.access;

import javax.swing.text.JTextComponent;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import dev.nquangit.corestra.ui.component.OverlayHost;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.auth.*;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** "All cookies" in the Auth Provider form, and the cookies of a session in the Auth Profile form. */
class CookieJarFormTest {
    @Test
    void anAllCookiesRowHasNoOtherFieldAndIsThereOnce() {
        AuthProvider provider = new AuthProvider("p", "P", "", true, "", "", "", List.of(
                new AuthInjectionRule("all", "x", true, AuthInjectionLocation.COOKIE_JAR, "left", "over", AuthInjectionMode.APPEND),
                new AuthInjectionRule("h", "Injection X", true, AuthInjectionLocation.HEADER, "X", "{{auth.x}}", AuthInjectionMode.OVERRIDE)),
                List.of(), List.of(), null, null);
        var form = new AuthProvidersPanel.AuthProviderFormPanel(AuthProviderFormModel.from(provider), List.of());
        JTable rules = form.pages().stream().map(CookieJarFormTest::rules).filter(java.util.Objects::nonNull).findFirst().orElseThrow();
        for (int column = 2; column < 5; column++) {
            assertFalse(rules.isCellEditable(0, column));
            assertTrue(rules.isCellEditable(1, column));
        }
        AuthInjectionRule all = form.toModel().toAuthProvider("p").injectionRules().getFirst();
        assertEquals(new AuthInjectionRule("all", "All cookies", true, AuthInjectionLocation.COOKIE_JAR, "", "{{auth.cookieJar}}", AuthInjectionMode.OVERRIDE), all);

        rules.setValueAt(AuthInjectionLocation.COOKIE_JAR, 1, 1);
        assertEquals(AuthInjectionLocation.HEADER, rules.getValueAt(1, 1), "a second one is refused");
        rules.setValueAt(AuthInjectionLocation.HEADER, 0, 1);
        rules.setValueAt(AuthInjectionLocation.COOKIE_JAR, 1, 1);
        assertEquals(AuthInjectionLocation.COOKIE_JAR, rules.getValueAt(1, 1));
    }

    @Test
    void theProfileFormCarriesTheCookiesThroughWithoutShowingTheirText() {
        String jar = "sid=1; Domain=app.test; HostOnly; Path=/\nlang=vi; Path=/";
        AuthProfileFormModel model = new AuthProfileFormModel("Bob", "", "p", true, Map.of(), Map.of("cookieJar", jar, "t", "1"), Map.of(), Map.of(),
                0L, 1L, TotpReuse.PROJECT_DEFAULT, "");
        var form = new AuthProfilesPanel.AuthProfileFormPanel(List.of(), model, List.of());
        assertEquals(Map.of("cookieJar", jar, "t", "1"), form.toModel().variables());
        var badges = form.sections().stream().filter(s -> s.name().equals("Auth variables") || s.name().equals("Cookies")).map(s -> s.badge().get()).toList();
        assertEquals(List.of("1", "2"), badges);
    }

    @Test
    void theCookiesPageNamesTheSessionsCookiesInOneLine() {
        String jar = String.join("\n", java.util.stream.IntStream.range(0, 9).mapToObj(i -> "c" + i + "=1; Domain=app.test; HostOnly; Path=/").toList());
        var form = new AuthProfilesPanel.AuthProfileFormPanel(List.of(), new AuthProfileFormModel("Bob", "", "p", true, Map.of(),
                Map.of("cookieJar", jar), Map.of(), Map.of(), 0L, 1L, TotpReuse.PROJECT_DEFAULT, ""), List.of());
        Container cookies = form.pages().getLast();
        assertTrue(texts(cookies).stream().anyMatch(text -> text.startsWith("The session holds 9 cookies: c0, c1, c2, c3, c4, c5, …. See and change them")
                || text.startsWith("The session holds 9 cookies: c0, c1, c2, c3, c4, c5, … See and change them")), texts(cookies).toString());
        assertFalse(texts(cookies).contains("No values yet."), "nine cookies are values");
        var none = new AuthProfilesPanel.AuthProfileFormPanel(List.of(), new AuthProfileFormModel("Bob", "", "p", true, Map.of(),
                Map.of(), Map.of(), Map.of(), 0L, 1L, TotpReuse.PROJECT_DEFAULT, ""), List.of());
        assertTrue(texts(none.pages().getLast()).contains("No values yet."), texts(none.pages().getLast()).toString());
    }

    @Test
    void addingAllCookiesTwiceShowsTheRowThatIsThere() throws Exception {
        var form = new AuthProvidersPanel.AuthProviderFormPanel(AuthProviderFormModel.from(provider(List.of(
                new AuthInjectionRule("h", "X", true, AuthInjectionLocation.HEADER, "X", "{{auth.x}}", AuthInjectionMode.OVERRIDE)))), List.of());
        JTable rules = form.pages().stream().map(CookieJarFormTest::rules).filter(java.util.Objects::nonNull).findFirst().orElseThrow();
        Container panel = rules.getParent();
        while (!panel.getClass().getSimpleName().equals("InjectionRulesTablePanel")) panel = panel.getParent();
        var add = panel.getClass().getDeclaredMethod("addAllCookies");
        add.setAccessible(true);
        for (int i = 0; i < 2; i++) add.invoke(panel);
        assertEquals(2, rules.getRowCount());
        assertEquals(1, rules.getSelectedRow());
    }

    @Test
    void onlyRulesThatAreMissingAreSuggested() {
        FlowStep login = new FlowStep("l", "l", true, "", new StoredRequestTemplate("POST", "https", "app.test", 443, "/token", List.of(), ""),
                List.of(new ExtractRule("e", "accessToken", true, ExtractRule.SourceSide.RESPONSE, ExtractRule.ExtractorType.JSON_PATH,
                        "access_token", "accessToken", List.of())), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        List<FlowDefinition> flows = List.of(new FlowDefinition("login", "login", "", true, List.of(login), null, null, null));
        var missing = new AuthProvidersPanel.AuthProviderFormPanel(AuthProviderFormModel.from(provider(List.of())), flows);
        assertTrue(allTexts(missing.pages()).contains("Suggested target rules: 1"), allTexts(missing.pages()));
        var there = new AuthProvidersPanel.AuthProviderFormPanel(AuthProviderFormModel.from(provider(List.of(new AuthInjectionRule("h", "H", true,
                AuthInjectionLocation.HEADER, "authorization", "Bearer {{auth.accessToken}}", AuthInjectionMode.OVERRIDE)))), flows);
        assertFalse(allTexts(there.pages()).contains("Suggested target rules"), allTexts(there.pages()));
    }

    /** Answers change the jar all the time: it is no edit "elsewhere", and the drawer never writes the one it was opened with. */
    @Test
    void savingAnEditedProfileKeepsTheCookiesStoredNow() throws Exception {
        InMemoryAccessRepository access = new InMemoryAccessRepository();
        AccessUiController controller = new AccessUiController(access);
        access.saveAuthProvider(provider(List.of(new AuthInjectionRule("all", "All cookies", true, AuthInjectionLocation.COOKIE_JAR, "",
                "{{auth.cookieJar}}", AuthInjectionMode.OVERRIDE))));
        for (boolean conflict : new boolean[]{false, true}) {
            access.saveAuthProfile(bob("one", "t1", 0L, 1L));
            JTabbedPane tabs = new JTabbedPane();
            SwingUtilities.invokeAndWait(() -> {
                AuthProfilesPanel panel = new AuthProfilesPanel(controller);
                OverlayHost host = new OverlayHost(tabs);
                tabs.addTab("Records", panel);
                tabs.addTab("Other", new javax.swing.JPanel());
                host.setTabs(tabs);
                host.setSize(1200, 700);
                panel.openEditor(access.authProfile("bob").orElseThrow());
                keys(host, "token").setValueAt("typed", 0, 1);
            });
            access.saveAuthProfile(bob("two", conflict ? "t2" : "t1", 5_000L, 2L)); // an answer, or with it a login
            SwingUtilities.invokeAndWait(() -> tabs.setSelectedIndex(1)); // hides the drawer: saves, or keeps the edit when only the user can decide
            SwingUtilities.invokeAndWait(() -> { });
            AuthState stored = access.authProfile("bob").orElseThrow().state();
            assertEquals(conflict ? "t2" : "typed", stored.variables().get("token"));
            assertEquals("sid=two; Domain=app.test; HostOnly; Path=/", stored.variables().get("cookieJar"));
        }
    }

    private static AuthProfile bob(String sid, String token, long expiresAt, long updatedAt) {
        return new AuthProfile("bob", "Bob", "USER", "p", Map.of(), new AuthState(Map.of("cookieJar",
                "sid=" + sid + "; Domain=app.test; HostOnly; Path=/", "token", token), Map.of(), Map.of(), expiresAt, updatedAt), true);
    }

    private static AuthProvider provider(List<AuthInjectionRule> rules) {
        return new AuthProvider("p", "P", "", true, "login", "", "", rules, List.of(), List.of(), null, null);
    }

    private static JTable keys(Container root, String key) {
        for (Component child : root.getComponents()) {
            if (child instanceof JTable table && table.getRowCount() > 0 && key.equals(table.getValueAt(0, 0))) return table;
            JTable found = child instanceof Container container ? keys(container, key) : null;
            if (found != null) return found;
        }
        return null;
    }

    private static String allTexts(List<? extends Container> pages) {
        return pages.stream().map(page -> String.join("\n", texts(page))).collect(java.util.stream.Collectors.joining("\n"));
    }

    private static List<String> texts(Container root) {
        List<String> texts = new java.util.ArrayList<>();
        for (Component child : root.getComponents()) {
            if (child instanceof JTextComponent text) texts.add(text.getText());
            if (child instanceof javax.swing.JLabel label) texts.add(label.getText());
            if (child instanceof Container container) texts.addAll(texts(container));
        }
        return texts;
    }

    private static JTable rules(Component root) {
        if (root instanceof JTable table && table.getColumnCount() > 4 && table.getColumnName(3).equals("Value Template")) return table;
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                JTable found = rules(child);
                if (found != null) return found;
            }
        }
        return null;
    }
}
