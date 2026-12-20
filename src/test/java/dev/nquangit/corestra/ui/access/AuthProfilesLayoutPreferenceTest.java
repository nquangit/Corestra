package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import javax.swing.SwingUtilities;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthProfilesLayoutPreferenceTest {
    @Test
    void cardsByDefaultThenTheLastUsedLayoutWins() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Map<String, String> prefs = new HashMap<>();
            AuthProfilesPanel first = panel();
            first.usePreferences(prefs::get, prefs::put);
            assertTrue(first.cardLayout());

            layoutButton(first).doClick();
            assertEquals("rows", prefs.get(AuthProfilesPanel.LAYOUT_PREF));
            assertFalse(first.cardLayout());

            AuthProfilesPanel next = panel();
            next.usePreferences(prefs::get, prefs::put);
            assertFalse(next.cardLayout()); // last used, not the default
            layoutButton(next).doClick();
            assertEquals("cards", prefs.get(AuthProfilesPanel.LAYOUT_PREF));
        });
    }

    private static AbstractButton layoutButton(AuthProfilesPanel panel) {
        return (AbstractButton) panel.tabActions().getComponent(0);
    }

    private static AuthProfilesPanel panel() {
        AtomicInteger ids = new AtomicInteger();
        return new AuthProfilesPanel(new AccessUiController(new InMemoryAccessRepository(),
                prefix -> prefix + "-" + ids.incrementAndGet(),
                new AccessRequestTemplateRenderer(new TemplateRenderer(new VariableResolver(key -> Optional.empty()))),
                new AccessScopedVariableStoreFactory()));
    }
}
