package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewRailTest {
    private final JTabbedPane tabs = new JTabbedPane();
    private final JPanel first = new JPanel();
    private final JPanel second = new JPanel();
    private final OverlayHost host = new OverlayHost(tabs);
    private final ViewRail rail = new ViewRail(host, tabs);

    ViewRailTest() {
        tabs.addTab("First", first);
        tabs.addTab("Second", second);
        host.setTabs(tabs);
        host.setSize(1000, 600);
        host.doLayout();
        rail.setSize(ViewRail.WIDTH, 400);
    }

    private List<Component> visibleItems() {
        rail.doLayout();
        List<Component> out = new ArrayList<>();
        for (Component c : rail.getComponents()) if (c.isVisible() && !ViewRail.LABELS_ITEM.equals(c.getName())) out.add(c);
        return out;
    }

    @Test
    void iconsGetVisibleSlotsWhateverTheTheme() {
        rail.addView("A", ViewRail.Icon.COMPARE, "A", new JLabel());
        rail.addView("B", ViewRail.Icon.EYE, "B", new JLabel());
        List<Component> items = visibleItems();
        assertEquals(2, items.size());
        assertEquals(ViewRail.WIDTH, rail.getPreferredSize().width);
        for (var c : items) assertTrue(c.getWidth() > 20 && c.getHeight() > 20);
        assertTrue(items.get(1).getY() > items.get(0).getY());
    }

    @Test
    void theSearchButtonSitsOnTopAndOpensThePalette() {
        rail.addView("Target", ViewRail.Icon.TARGET, "Target", new JLabel(), first, null);
        int[] opened = {0};
        rail.setPaletteAction(() -> opened[0]++, dev.nquangit.corestra.actions.HotkeyAction.COMMAND_PALETTE);
        List<Component> items = visibleItems();
        Component search = items.stream().filter(c -> ViewRail.PALETTE_ITEM.equals(c.getName())).findFirst().orElseThrow();
        Component target = items.stream().filter(c -> "rail.Target".equals(c.getName())).findFirst().orElseThrow();
        assertTrue(search.getY() < target.getY(), "search first, above the tab's views");
        rail.click(search);
        assertEquals(1, opened[0]);
        assertFalse(host.isDrawerOpen(), "opens the palette, not a drawer");
        assertTrue(((javax.swing.JComponent) search).getToolTipText().contains("Ctrl+Alt+K"));
    }

    @Test
    void aSecondViewWithTheSameNameIsRefused() { // Manual's If/Then once silently replaced Flowise's
        rail.addView("If/Then", ViewRail.Icon.BRANCH, "A", new JLabel(), first, null);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> rail.addView("If/Then", ViewRail.Icon.BRANCH, "B", new JLabel(), new JLabel(), null));
    }

    @Test
    void tabViewsShowOnlyForTheirTabAndGlobalViewsAlways() {
        rail.addView("Compare", ViewRail.Icon.COMPARE, "Compare", new JLabel(), first, null);
        rail.addView("Log", ViewRail.Icon.LOG, "Log", new JLabel());
        List<Component> onFirst = visibleItems();
        assertEquals(2, onFirst.size());
        assertTrue(onFirst.get(0).getY() > onFirst.get(1).getY(), "the tab's views come after the global ones");
        tabs.setSelectedComponent(second);
        List<Component> onSecond = visibleItems();
        assertEquals(1, onSecond.size(), "only the global view");
        assertEquals(onFirst.get(1).getY(), onSecond.get(0).getY());
    }

    private Component item(String name) {
        rail.doLayout();
        for (Component c : rail.getComponents()) if (("rail." + name).equals(c.getName())) return c;
        throw new AssertionError(name);
    }

    @Test
    void globalViewsFollowTheirSectionsNotTheInstallOrder() {
        rail.arrange("Live traffic", "Sessions", "Watch");
        rail.arrange("Diagnostics", "Log");
        for (String name : List.of("Watch", "Log", "Unlisted", "Sessions")) rail.addView(name, ViewRail.Icon.EYE, name, new JLabel());
        List<String> order = visibleItems().stream().sorted(java.util.Comparator.comparingInt(Component::getY))
                .map(Component::getName).toList();
        assertEquals(List.of("rail.Sessions", "rail.Watch", "rail.Log", "rail.Unlisted"), order);
    }

    /** A parent like the root panel: the open rail covers the content. */
    private JPanel root() {
        JPanel root = new JPanel(new java.awt.BorderLayout()) {
            @Override public void doLayout() { super.doLayout(); rail.placeOverlay(); }
        };
        root.add(rail, java.awt.BorderLayout.EAST);
        root.add(host, java.awt.BorderLayout.CENTER);
        root.setSize(1000, 600);
        root.doLayout();
        return root;
    }

    private static void ticks(ViewRail rail, boolean inside, int count) {
        for (int i = 0; i < count; i++) rail.hoverTick(inside);
    }

    @Test
    void hoverOpensNamesOverTheContentAndLeavingClosesThem() {
        rail.addView("Log", ViewRail.Icon.LOG, "Log", new JLabel());
        rail.setLabels(ViewRail.Labels.HOVER);
        JPanel root = root();
        int rowY = item("Log").getY();
        ticks(rail, true, 2);
        ticks(rail, false, 1);
        ticks(rail, true, 3);
        assertFalse(rail.overlaying(), "passing over the rail does not open it");
        ticks(rail, true, 5);
        assertTrue(rail.overlaying());
        root.doLayout();
        assertTrue(rail.getWidth() > ViewRail.WIDTH);
        assertEquals(1000, rail.getX() + rail.getWidth(), "grows to the left");
        assertEquals(1000 - ViewRail.WIDTH, host.getWidth(), "the content keeps its width");
        assertEquals(rowY, item("Log").getY(), "rows stay under the pointer");
        ticks(rail, false, 2);
        ticks(rail, true, 1);
        ticks(rail, false, 5);
        assertTrue(rail.overlaying(), "a short slip outside does not close it");
        ticks(rail, false, 1);
        assertFalse(rail.overlaying());
        root.doLayout();
        assertEquals(ViewRail.WIDTH, rail.getWidth());
    }

    private static java.awt.image.BufferedImage picture(Component item) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(item.getWidth(), item.getHeight(),
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = image.createGraphics();
        item.paint(g);
        g.dispose();
        return image;
    }

    @Test
    void theIconLooksTheSameWithAndWithoutItsName() {
        rail.addView("Log", ViewRail.Icon.LOG, "Log", new JLabel());
        rail.setLabels(ViewRail.Labels.NEVER);
        root();
        var bare = picture(item("Log"));
        assertEquals(KitColors.railTile().getRGB(), bare.getRGB(5, 6), "the tile fills the bare icon's box");
        rail.setLabels(ViewRail.Labels.ALWAYS);
        root();
        var named = picture(item("Log"));
        int names = named.getWidth() - bare.getWidth();
        assertTrue(names > 20);
        for (int x = 0; x < bare.getWidth(); x++) {
            for (int y = 0; y < bare.getHeight(); y++) assertEquals(bare.getRGB(x, y), named.getRGB(names + x, y));
        }
    }

    private static boolean paints(java.awt.image.BufferedImage image, java.awt.Color color) {
        for (int x = 0; x < image.getWidth(); x++) {
            for (int y = 0; y < image.getHeight(); y++) if (image.getRGB(x, y) == color.getRGB()) return true;
        }
        return false;
    }

    @Test
    void theIconIsOrangeAndTurnsWhiteOnItsOrangeTileWhileOpen() {
        rail.addView("Log", ViewRail.Icon.LOG, "Log", new JLabel());
        root();
        assertTrue(paints(picture(item("Log")), KitColors.railGlyph()));
        assertTrue(paints(picture(item("Log")), KitColors.railTile()), "the tile stays grey");
        rail.click(item("Log"));
        var open = picture(item("Log"));
        assertTrue(paints(open, UiPalette.onAccent()) && paints(open, KitColors.railSelected()));
        assertFalse(paints(open, KitColors.railGlyph()));
    }

    @Test
    void groupsStartWithATitleAndALineWhichNeverMoveTheIcons() {
        rail.arrange("Diagnostics", "Log");
        rail.addView("Log", ViewRail.Icon.LOG, "Log", new JLabel());
        rail.setLabels(ViewRail.Labels.NEVER);
        root();
        int row = item("Log").getY();
        rail.setLabels(ViewRail.Labels.ALWAYS);
        root();
        assertEquals(row, item("Log").getY());
        assertFalse(rail.nameFont().isBold() || rail.headingFont().isBold(), "only the view on screen stands out");
        var named = picture(rail);
        int ruled = 0;
        for (int y = 0; y < row; y++) if (named.getRGB(rail.getWidth() - 12, y) == KitColors.railRule().getRGB()) ruled++;
        assertEquals(1, ruled, "the line runs from the title to the right edge");
    }

    @Test
    void theOpenRailFitsTheNameOfAWaitingDrawer() {
        rail.addView("Log", ViewRail.Icon.LOG, "Log", new JLabel());
        rail.setLabels(ViewRail.Labels.ALWAYS);
        root();
        int before = rail.getWidth();
        JLabel anchor = new JLabel();
        first.add(anchor);
        String title = "Flow settings · Checkout with login";
        Drawer.Handle settings = Drawer.open(anchor, new Drawer.Spec(title).body(new JLabel()).key("t.flow").dirty(() -> true));
        settings.stash();
        int text = rail.getFontMetrics(rail.nameFont()).stringWidth(title);
        assertTrue(rail.getPreferredSize().width >= ViewRail.WIDTH + text + 12, "which flow is waiting must be readable");
        tabs.setSelectedComponent(second);
        assertEquals(before, rail.getPreferredSize().width, "not waiting on this tab");
        tabs.setSelectedComponent(first);
        settings.dispose();
        assertEquals(before, rail.getPreferredSize().width);

        Drawer.Handle endless = Drawer.open(anchor, new Drawer.Spec("x".repeat(400)).body(new JLabel()).key("t.flow").dirty(() -> true));
        endless.stash();
        assertTrue(rail.getPreferredSize().width < 340, "a very long name is clipped, not the content");
        endless.dispose();
    }

    @Test
    void aClickOnABareIconKeepsNamesInUntilThePointerLeaves() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> { // on the EDT: the real timer cannot tick in between
            rail.addView("Log", ViewRail.Icon.LOG, "Log", new JLabel());
            rail.setLabels(ViewRail.Labels.HOVER);
            rail.click(item("Log")); // the first the rail hears of the pointer (it came in with a button down)
            assertTrue(rail.watchingPointer(), "else it misses the pointer leaving and ignores the next visit");
            assertTrue(rail.shown("Log"));
            ticks(rail, true, 20);
            assertFalse(rail.overlaying(), "would cover the view just opened");
            rail.hoverTick(false);
            ticks(rail, true, 5);
            assertTrue(rail.overlaying());
        });
    }

    @Test
    void namesAlwaysTakeRoomAndTheChoiceIsKept() {
        rail.addView("Log", ViewRail.Icon.LOG, "Log", new JLabel());
        java.util.Map<String, String> stored = new java.util.HashMap<>(java.util.Map.of(ViewRail.LABELS_PREF, "ALWAYS"));
        rail.usePreferences(stored::get, stored::put);
        assertEquals(ViewRail.Labels.ALWAYS, rail.labels());
        root();
        assertTrue(rail.getWidth() > ViewRail.WIDTH);
        assertEquals(1000 - rail.getWidth(), host.getWidth());
        ticks(rail, true, 20);
        assertFalse(rail.overlaying());
        rail.setLabels(ViewRail.Labels.NEVER);
        ticks(rail, true, 20);
        assertFalse(rail.overlaying());
        assertEquals(ViewRail.WIDTH, rail.getPreferredSize().width);
        ViewRail other = new ViewRail(host, tabs);
        other.usePreferences(key -> "true", (key, value) -> { });
        assertEquals(ViewRail.Labels.HOVER, other.labels(), "an unknown stored value keeps the default");
    }

    @Test
    void showOpensAGlobalViewAndToggleHidesIt() {
        JLabel log = new JLabel("log");
        rail.addView("Log", ViewRail.Icon.LOG, "Log", log);
        assertNull(rail.show("Nope"));
        assertSame(log, rail.show("Log"));
        assertTrue(rail.shown("Log"));
        assertTrue(host.isDrawerOpen());
        tabs.setSelectedComponent(second);
        assertTrue(rail.shown("Log"), "a global view stays over another tab");
        assertTrue(log.isVisible() && log.getParent() != null);
        rail.toggle("Log");
        assertFalse(rail.shown("Log"));
        assertFalse(host.isDrawerOpen(), "nothing unsaved: closed, so no outline is left on the icon");
        rail.toggle("Log");
        assertTrue(rail.shown("Log"));
    }

    /** A view with an edit open. */
    private static final class Editing extends JLabel implements UnsavedChanges {
        boolean unsaved = true;

        @Override public boolean hasUnsavedChanges() { return unsaved; }
    }

    @Test
    void aViewWithUnsavedEditsIsStashedAndOutlinedWithoutAnExtraItem() {
        Editing view = new Editing();
        rail.addView("If/Then", ViewRail.Icon.BRANCH, "If/Then", view, first, null);
        rail.show("If/Then");
        rail.toggle("If/Then");
        assertFalse(rail.shown("If/Then"));
        assertTrue(host.isDrawerOpen(), "stashed, the edit is kept");
        assertNull(visibleStashItem(), "a rail view's own stash has no extra item");
        assertTrue(((javax.swing.JComponent) visibleItems().get(0)).getToolTipText().contains("unsaved"));
        rail.toggle("If/Then");
        assertTrue(rail.shown("If/Then"));
    }

    @Test
    void stashesOfDifferentKindsWaitSideBySide() {
        rail.addView("Log", ViewRail.Icon.LOG, "Log", new JLabel());
        JLabel anchor = new JLabel();
        first.add(anchor);

        Drawer.Handle flow = Drawer.open(anchor, new Drawer.Spec("Flow settings").body(new JLabel()).key("t.flow").dirty(() -> true));
        Drawer.Handle provider = Drawer.open(anchor, new Drawer.Spec("Okta SSO").body(new JLabel()).key("t.provider").dirty(() -> true));
        assertTrue(flow.isOpen() && flow.isStashed(), "set aside, not closed");
        provider.stash();
        assertEquals(List.of("Flow settings", "Okta SSO"), rail.stashedItemTitles());
        rail.show("Log"); // a clean rail view does not push them out
        assertEquals(List.of("Flow settings", "Okta SSO"), rail.stashedItemTitles());
        tabs.setSelectedComponent(second);
        assertEquals(List.of(), rail.stashedItemTitles(), "only while their tab is selected");
    }

    @Test
    void newsIsClearedWhenShownAndIgnoredWhileShown() {
        rail.addView("Log", ViewRail.Icon.LOG, "Log", new JLabel());
        rail.setNews("Log", "3 new errors/warnings");
        javax.swing.JComponent item = (javax.swing.JComponent) visibleItems().get(0);
        assertTrue(item.getToolTipText().contains("3 new errors/warnings"));
        rail.show("Log");
        assertFalse(item.getToolTipText().contains("new errors"));
        rail.setNews("Log", "1 new error/warning");
        assertFalse(item.getToolTipText().contains("new error"), "ignored while on screen");
    }

    @Test
    void anAlertStaysWhileShownUntilCleared() {
        rail.addView("Sessions", ViewRail.Icon.SESSION, "Sessions", new JLabel());
        rail.setAlert("Sessions", "live session handling paused");
        javax.swing.JComponent item = (javax.swing.JComponent) visibleItems().get(0);
        rail.show("Sessions");
        assertTrue(item.getToolTipText().contains("paused"), "kept while on screen");
        assertEquals("live session handling paused", rail.alert("Sessions"));
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(32, 32, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = image.createGraphics();
        item.paint(g); // key glyph and dot paint without errors
        g.dispose();
        rail.setAlert("Sessions", null);
        assertFalse(item.getToolTipText().contains("paused"));
    }

    @Test
    void aStashedForeignDrawerGetsATemporaryItemUntilItIsBack() {
        rail.addView("Log", ViewRail.Icon.LOG, "Log", new JLabel());
        JLabel anchor = new JLabel();
        first.add(anchor);
        Drawer.Handle settings = Drawer.open(anchor, new Drawer.Spec("Flow settings").body(new JLabel()));
        assertEquals(1, visibleItems().size());
        settings.stash();
        Component stash = visibleStashItem();
        assertTrue(stash != null);
        assertTrue(((javax.swing.JComponent) stash).getToolTipText().startsWith("Bring back Flow settings"));
        tabs.setSelectedComponent(second);
        assertNull(visibleStashItem(), "only while its tab is selected");
        tabs.setSelectedComponent(first);
        rail.doLayout();
        // A click on the item brings the drawer back.
        java.awt.event.MouseEvent click = new java.awt.event.MouseEvent(stash, java.awt.event.MouseEvent.MOUSE_RELEASED,
                0, java.awt.event.InputEvent.BUTTON1_DOWN_MASK, 5, 5, 1, false, java.awt.event.MouseEvent.BUTTON1);
        for (var l : stash.getMouseListeners()) l.mouseReleased(click);
        assertFalse(settings.isStashed());
        assertNull(visibleStashItem());
        settings.stash();
        assertTrue(visibleStashItem() != null);
        settings.dispose();
        assertNull(visibleStashItem(), "gone once closed");
    }

    @Test
    void countBadgeShowsUpToNinePlus() {
        rail.addView("Target", ViewRail.Icon.BRANCH, "Target", new JLabel(), first, null);
        assertNull(rail.countText("Target"));
        rail.setCount("Target", 3);
        assertEquals("3", rail.countText("Target"));
        rail.setCount("Target", 12);
        assertEquals("9+", rail.countText("Target"));
        rail.setCount("Target", 0);
        assertNull(rail.countText("Target"));
        rail.setCount("Nope", 2); // unknown names are ignored
        rail.setCount("Target", 4);
        rail.setNews("Target", true);
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(32, 32, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = image.createGraphics();
        visibleItems().get(0).paint(g); // pill and dot paint without errors
        g.dispose();
    }

    /** The visible item that is not a registered view (the stashed-drawer item), or null. */
    private Component visibleStashItem() {
        for (Component c : visibleItems()) {
            if (ViewRail.STASHED_ITEM.equals(c.getName())) return c;
        }
        return null;
    }
}
