package dev.nquangit.corestra.ui.onboarding;

import dev.nquangit.corestra.ui.palette.CommandRegistry;
import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GettingStartedTest {
    /** Progress whose answers are the names in {@code done}. */
    private static GettingStarted.Progress progress(Set<String> done) {
        return new GettingStarted.Progress() {
            @Override public boolean flowCaptured() { return done.contains("flowCaptured"); }
            @Override public boolean rulesAdded() { return done.contains("rulesAdded"); }
            @Override public boolean flowRun() { return done.contains("flowRun"); }
            @Override public boolean providerWithLogin() { return done.contains("providerWithLogin"); }
            @Override public boolean actorProfile() { return done.contains("actorProfile"); }
            @Override public boolean liveSession() { return done.contains("liveSession"); }
            @Override public boolean twoActors() { return done.contains("twoActors"); }
            @Override public boolean accessTargets() { return done.contains("accessTargets"); }
            @Override public boolean matrixRows() { return done.contains("matrixRows"); }
            @Override public boolean results() { return done.contains("results"); }
        };
    }

    @Test
    void threeRecipesTickFromTheProject() {
        Set<String> done = new java.util.HashSet<>();
        List<GettingStarted.Recipe> recipes = GettingStarted.recipes(progress(done));
        assertEquals(List.of("Capture a multi-step flow", "Live re-login for an actor", "Access-control matrix"),
                recipes.stream().map(GettingStarted.Recipe::title).toList());
        assertTrue(progress(done).empty());
        done.addAll(Set.of("flowCaptured", "flowRun"));
        assertEquals(2, recipes.get(0).doneCount(), "steps read the project each time");
        assertFalse(progress(done).empty());
        assertEquals(GettingStarted.Target.ACCESS_MATRIX, recipes.get(2).steps().get(2).target());
    }

    @Test
    void panelShowsStatesAndGoNavigates() throws Exception {
        Set<String> done = new java.util.HashSet<>(Set.of("flowCaptured"));
        List<GettingStarted.Target> went = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            GettingStartedPanel panel = new GettingStartedPanel(progress(done), went::add, () -> { });
            assertEquals("Done", panel.states().get(0));
            assertEquals("To do", panel.states().get(1));
            assertTrue(panel.summaryText().startsWith("1 of 10 steps done"), panel.summaryText());
            done.add("rulesAdded");
            panel.refresh();
            assertEquals("Done", panel.states().get(1));
            panel.go(3);
            assertEquals(List.of(GettingStarted.Target.AUTH_PROVIDERS), went);
        });
    }

    @Test
    void paletteListsGettingStartedAndOneHelpCommandPerWikiPage() {
        List<String> shown = new ArrayList<>();
        AtomicReference<String> opened = new AtomicReference<>();
        List<CommandRegistry.Command> commands = Onboarding.commands(new JLabel(), shown::add, (anchor, url) -> opened.set(url));
        assertEquals(Onboarding.VIEW, commands.get(0).label());
        commands.get(0).run().run();
        assertEquals(List.of(Onboarding.VIEW), shown);
        List<CommandRegistry.Command> help = commands.stream().filter(c -> c.group().equals(Onboarding.HELP)).toList();
        assertEquals(HelpPages.TOPICS.size(), help.size());
        help.stream().filter(c -> c.label().equals("Help: Global Retry")).findFirst().orElseThrow().run().run();
        assertEquals("https://github.com/nquangit/Corestra/wiki/Global-Retry", opened.get());
    }
}
