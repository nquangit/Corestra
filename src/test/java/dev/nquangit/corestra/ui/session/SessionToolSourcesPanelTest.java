package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.session.SessionToolSources;
import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SessionToolSourcesPanelTest {
    @Test
    void roundTripsSourcesWithoutReportingLoadsAsEdits() {
        AtomicInteger changes = new AtomicInteger();
        SessionToolSourcesPanel panel = new SessionToolSourcesPanel(changes::incrementAndGet);
        assertEquals(SessionToolSources.DEFAULT, panel.sources());

        SessionToolSources only = new SessionToolSources(false, List.of("REPEATER", "OTHER"), true);
        panel.setSources(only);
        assertEquals(only, panel.sources());

        SessionToolSources allWithExtensions = new SessionToolSources(true, List.of(), true);
        panel.setSources(allWithExtensions);
        assertEquals(allWithExtensions, panel.sources(), "All Burp tools stores no list");
        assertEquals(0, changes.get(), "loading a profile is not an edit");
    }

    @Test
    void onlyTheseSegmentAndToolChipsProduceSelectedSources() {
        SessionToolSourcesPanel panel = new SessionToolSourcesPanel(() -> { });
        button(panel, "Only these").doClick();
        for (String label : List.of("Proxy", "Repeater", "Intruder", "Scanner", "Other")) {
            if (!List.of("Repeater", "Other").contains(label)) button(panel, label).doClick();
        }

        assertEquals(new SessionToolSources(false, List.of("REPEATER", "OTHER"), false), panel.sources());
    }

    private static AbstractButton button(Container root, String text) {
        return descendants(root).stream().filter(component -> component instanceof AbstractButton button
                && text.equals(button.getText())).map(AbstractButton.class::cast).findFirst().orElseThrow();
    }

    private static List<Component> descendants(Container root) {
        List<Component> result = new ArrayList<>();
        for (Component child : root.getComponents()) {
            result.add(child);
            if (child instanceof Container container) result.addAll(descendants(container));
        }
        return result;
    }
}
