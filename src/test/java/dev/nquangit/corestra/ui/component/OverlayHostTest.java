package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.KeyStroke;
import java.awt.Component;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OverlayHostTest {
    private final JTabbedPane tabs = new JTabbedPane();
    private final JPanel first = new JPanel();
    private final JPanel second = new JPanel();
    private final JLabel anchor = new JLabel("row");
    private final OverlayHost host = new OverlayHost(tabs);
    private final List<Component> themed = new ArrayList<>();

    OverlayHostTest() {
        first.add(anchor);
        tabs.addTab("First", first);
        tabs.addTab("Second", second);
        host.setTabs(tabs);
        host.setThemeApplier(themed::add);
        host.setSize(1000, 600);
        host.doLayout();
    }

    private Drawer.Live live(Drawer.Handle handle) {
        return (Drawer.Live) handle;
    }

    @Test
    void opensOverTheOwnerTabThemedAndSizedByRatio() {
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("Corp SSO").body(new JLabel("body")).width(0.5, 100, 2000));
        assertTrue(h.isOpen());
        assertTrue(host.isDrawerOpen());
        Drawer.Panel panel = live(h).panel;
        assertSame(host, panel.getParent());
        assertEquals(List.of(panel), themed);
        host.doLayout();
        assertEquals(first.getWidth() / 2, panel.getWidth(), 1);
        java.awt.Rectangle tab = javax.swing.SwingUtilities.convertRectangle(tabs, first.getBounds(), host);
        assertEquals(tab.x + tab.width, panel.getX() + panel.getWidth(), "right-aligned over the tab content");
        assertEquals(tab.y, panel.getY(), "tab strip stays uncovered");
    }

    @Test
    void opensAtFullWidthImmediatelyWithoutLayoutOrAnimation() {
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("x").body(new JLabel("body")).width(0.5, 100, 2000));
        Drawer.Panel panel = live(h).panel;
        // No doLayout()/timer in between: the very first bounds are the final ones.
        assertEquals(first.getWidth() / 2, panel.getWidth(), 1);
        java.awt.Rectangle tab = javax.swing.SwingUtilities.convertRectangle(tabs, first.getBounds(), host);
        assertEquals(tab.x + tab.width, panel.getX() + panel.getWidth());
        h.stash();
        h.restore();
        assertEquals(first.getWidth() / 2, panel.getWidth(), 1, "restore also comes back at full width");
    }

    @Test
    void openingTheSameKeyAgainBringsBackTheStashedDrawer() {
        AtomicInteger changes = new AtomicInteger();
        host.addDrawerListener(changes::incrementAndGet);
        AtomicInteger closed = new AtomicInteger();
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("Flow settings").body(new JLabel()).key("test.same")
                .onClosed(closed::incrementAndGet));
        h.stash();
        assertEquals(List.of("Flow settings"), host.stashedTitles());
        int before = changes.get();
        Drawer.Handle again = Drawer.open(anchor, new Drawer.Spec("Flow settings").body(new JLabel()).key("test.same"));
        assertSame(h, again, "no second drawer");
        assertFalse(h.isStashed());
        assertTrue(live(h).panel.isVisible());
        assertEquals(0, closed.get(), "the held drawer was not replaced");
        assertTrue(changes.get() > before, "drawer listeners hear the restore");
        assertEquals(List.of(), host.stashedTitles());
        assertSame(h, Drawer.open(anchor, new Drawer.Spec("Flow settings").key("test.same")), "shown: same handle");
        Drawer.Handle other = Drawer.open(anchor, new Drawer.Spec("Other").body(new JLabel()).key("test.other"));
        assertTrue(other != h && other.isOpen() && !h.isOpen(), "another key replaces it");
    }

    private void pressOutside() {
        host.outsideClick(new java.awt.event.MouseEvent(first, java.awt.event.MouseEvent.MOUSE_PRESSED, 0, 0, 5, 5, 1, false));
    }

    @Test
    void aClickOutsideClosesADrawerWithNothingUnsaved() {
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("Target").body(new JLabel()).key("t.target"));
        pressOutside();
        assertFalse(h.isOpen(), "closed, not stashed");
        assertEquals(List.of(), host.stashedTitles());
    }

    @Test
    void aClickOutsideStashesADrawerWithUnsavedEdits() {
        AtomicBoolean dirty = new AtomicBoolean(true);
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("Okta SSO").body(new JLabel()).key("t.provider").dirty(dirty::get));
        pressOutside();
        assertTrue(h.isOpen() && h.isStashed());
        assertEquals(List.of("Okta SSO"), host.stashedTitles());
    }

    @Test
    void aDrawerHiddenWithUnsavedEditsSavesThemFirstAndClosesWhenThatWorked() {
        AtomicBoolean dirty = new AtomicBoolean(true);
        AtomicInteger saves = new AtomicInteger();
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("alice").body(new JLabel()).key("t.profile")
                .dirty(dirty::get).beforeHide(() -> {
                    saves.incrementAndGet();
                    dirty.set(false);
                }));
        pressOutside();
        assertEquals(1, saves.get());
        assertFalse(h.isOpen(), "saved, so closed instead of stashed");
    }

    @Test
    void theSaveKeyOfARecordDrawerIsBoundOnTheWholeDrawerNotOnlyItsPages() {
        AtomicInteger saves = new AtomicInteger();
        JPanel panel = live(Drawer.open(anchor, new Drawer.Spec("Okta").body(new JLabel()).onSave(saves::incrementAndGet))).panel;
        Object name = panel.getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(dev.nquangit.corestra.actions.Hotkeys.stroke(dev.nquangit.corestra.actions.HotkeyAction.DRAWER_SAVE));
        javax.swing.Action save = panel.getActionMap().get(name);
        assertTrue(save.isEnabled());
        save.actionPerformed(null);
        assertEquals(1, saves.get());
    }

    @Test
    void aDrawerWhoseSaveFailsOnHideIsStashedWithItsEdits() {
        AtomicInteger saves = new AtomicInteger();
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("alice").body(new JLabel()).key("t.profile")
                .dirty(() -> true).beforeHide(saves::incrementAndGet));
        pressOutside();
        assertEquals(1, saves.get());
        assertTrue(h.isOpen() && h.isStashed());
    }

    @Test
    void switchingRootTabsSavesADrawerWithUnsavedEdits() {
        AtomicBoolean dirty = new AtomicBoolean(true);
        AtomicInteger saves = new AtomicInteger();
        Drawer.open(anchor, new Drawer.Spec("alice").body(new JLabel()).key("t.profile")
                .dirty(dirty::get).beforeHide(() -> {
                    saves.incrementAndGet();
                    dirty.set(false);
                }));
        tabs.setSelectedComponent(second);
        assertEquals(1, saves.get());
        tabs.setSelectedComponent(first);
        tabs.setSelectedComponent(second);
        assertEquals(1, saves.get(), "nothing unsaved the second time");
    }

    @Test
    void aSectionBadgeThatFailsShowsInvalidInsteadOfBreakingTheNav() {
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("alice").sections(List.of(
                new Drawer.Section("General", null, new JLabel()),
                new Drawer.Section("TOTP", () -> { throw new IllegalArgumentException("bad"); }, new JLabel()))));
        live(h).panel.selectIndex(1, false);
        h.refresh();
        assertTrue(h.isOpen());
    }

    @Test
    void contentWithUnsavedChangesCountsAsDirty() {
        class Editing extends JLabel implements UnsavedChanges {
            @Override public boolean hasUnsavedChanges() { return true; }
        }
        JPanel body = new JPanel();
        body.add(new Editing());
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("If/Then").body(body).key("t.ifThen"));
        pressOutside();
        assertTrue(h.isStashed());
    }

    @Test
    void oneStashPerKeyAndOpeningAnotherKindSetsTheDirtyOneAside() {
        AtomicInteger closed = new AtomicInteger();
        Drawer.Handle flow = Drawer.open(anchor, new Drawer.Spec("Flow settings").body(new JLabel()).key("t.flow")
                .dirty(() -> true).onClosed(closed::incrementAndGet));
        Drawer.Handle profile = Drawer.open(anchor, new Drawer.Spec("alice").body(new JLabel()).key("t.profile").dirty(() -> true));
        assertTrue(profile.isOpen() && !profile.isStashed());
        assertTrue(flow.isOpen() && flow.isStashed(), "kept aside with its edits");
        assertFalse(live(flow).panel.getParent() == host, "its panel left the host");
        assertEquals(List.of("Flow settings"), host.stashedTitles());
        // Back to the flow settings: the profile (dirty, keyed) waits in turn.
        assertSame(flow, Drawer.open(anchor, new Drawer.Spec("Flow settings").key("t.flow")));
        assertFalse(flow.isStashed());
        assertTrue(live(flow).panel.isVisible());
        assertEquals(List.of("alice"), host.stashedTitles());
        assertEquals(0, closed.get());
        // Closing a stash that waits aside runs its close callback.
        profile.dispose();
        assertFalse(profile.isOpen());
        assertEquals(List.of(), host.stashedTitles());
    }

    @Test
    void aCleanDrawerOfTheSameKindForAnotherRecordIsReplaced() {
        Drawer.Handle a = Drawer.open(anchor, new Drawer.Spec("Okta SSO").body(new JLabel()).key("t.provider"));
        Drawer.Handle b = Drawer.open(anchor, new Drawer.Spec("Keycloak").body(new JLabel()).key("t.provider"));
        assertTrue(b != a && b.isOpen());
        assertFalse(a.isOpen());
    }

    @Test
    void aStashOfAnotherTabIsListedOnlyWhileThatTabIsSelected() {
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("alice").body(new JLabel()).key("t.profile").dirty(() -> true));
        h.stash();
        tabs.setSelectedComponent(second);
        assertEquals(List.of(), host.stashedTitles());
        tabs.setSelectedComponent(first);
        assertEquals(List.of("alice"), host.stashedTitles());
    }

    @Test
    void clicksInsideTheDrawerNeverReachTheScrim() {
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("x").body(new JLabel("label only")));
        // Swing gives a click to the deepest component with a mouse listener; the panel must have one so empty
        // space and plain labels inside the drawer do not fall through to the closing scrim.
        assertTrue(live(h).panel.getMouseListeners().length > 0);
        assertTrue(h.isOpen());
    }

    @Test
    void drawerHidesWhileAnotherTabIsShownAndStaysOpen() {
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("x").body(new JLabel()));
        tabs.setSelectedComponent(second);
        assertTrue(h.isOpen());
        assertFalse(live(h).panel.isVisible());
        assertFalse(escapeEnabled(), "Esc falls through while hidden");
        tabs.setSelectedComponent(first);
        assertTrue(live(h).panel.isVisible());
        assertTrue(escapeEnabled());
    }

    @Test
    void unsavedContentShowsANotSavedPillAndTheSaveKeyStoresIt() {
        AtomicBoolean dirty = new AtomicBoolean(true);
        class Editing extends JLabel implements UnsavedChanges {
            @Override public boolean hasUnsavedChanges() { return dirty.get(); }
            @Override public boolean saveChanges() { dirty.set(false); return true; }
        }
        JPanel body = new JPanel();
        body.add(new Editing());
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("Global Retry").body(body).key("t.retry"));
        Drawer.Panel panel = live(h).panel;
        panel.refreshSaveState();
        assertTrue(panel.notSavedShown(), "pill shown while the content holds an edit");
        panel.saveContent();
        assertFalse(dirty.get(), "the save key reached the content");
        panel.refreshSaveState();
        assertFalse(panel.notSavedShown());
    }

    @Test
    void aLongTitleIsCutInsteadOfTheNotSavedPillAndTheButtons() {
        class Editing extends JLabel implements UnsavedChanges {
            @Override public boolean hasUnsavedChanges() { return true; }
        }
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("Global Retry " + "of a very long name ".repeat(12)).body(new Editing())
                .key("t.long").width(0.4, 100, 2000));
        Drawer.Panel panel = live(h).panel;
        panel.refreshSaveState();
        layout(panel);
        JComponent header = (JComponent) ((java.awt.BorderLayout) panel.getLayout()).getLayoutComponent(java.awt.BorderLayout.NORTH);
        for (Component part : header.getComponents()) {
            if (!part.isVisible() || !(part instanceof StatusPill || part instanceof javax.swing.JButton)) continue;
            assertTrue(part.getWidth() >= part.getPreferredSize().width, part + " is cut");
            assertTrue(part.getX() + part.getWidth() <= header.getWidth(), part + " runs over the edge");
        }
    }

    private static void layout(java.awt.Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) if (child instanceof java.awt.Container inner) layout(inner);
    }

    @Test
    void closingOverAnOpenEditAsksTheViewWhileUnloadDoesNot() {
        AtomicInteger asked = new AtomicInteger();
        AtomicBoolean leave = new AtomicBoolean(false);
        class Editing extends JLabel implements UnsavedChanges {
            @Override public boolean hasUnsavedChanges() { return true; }
            @Override public boolean confirmLeave() { asked.incrementAndGet(); return leave.get(); }
        }
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("Watch").body(new Editing()).key("t.watch"));
        assertFalse(h.close(), "Keep editing");
        assertTrue(h.isOpen());
        leave.set(true);
        assertTrue(h.close());
        assertEquals(2, asked.get());
        Drawer.open(anchor, new Drawer.Spec("Watch").body(new Editing()).key("t.watch"));
        host.disposeAll();
        assertEquals(2, asked.get(), "unload asks nothing");
    }

    @Test
    void toastsStayAboveTheFooterOfTheShownDrawer() {
        assertEquals(0, host.footerHeight());
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("Watch").body(new JLabel()).key("t.toast"));
        layout(live(h).panel);
        assertTrue(host.footerHeight() > 0);
        tabs.setSelectedComponent(second);
        assertEquals(0, host.footerHeight(), "hidden behind another tab");
    }

    @Test
    void aDirtySpecWithoutUnsavedContentShowsNoPill() {
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("Okta").body(new JLabel()).dirty(() -> true));
        live(h).panel.refreshSaveState();
        assertFalse(live(h).panel.notSavedShown(), "record drawers keep their own save-on-close pill");
    }

    @Test
    void disposeAllClosesShownAndStashedDrawersWithoutAsking() {
        AtomicInteger closed = new AtomicInteger();
        Drawer.Handle parked = Drawer.open(anchor, new Drawer.Spec("Okta").body(new JLabel()).key("t.a")
                .dirty(() -> true).onCloseRequest(() -> false).onClosed(closed::incrementAndGet));
        Drawer.Handle shown = Drawer.open(anchor, new Drawer.Spec("Flow").body(new JLabel()).key("t.b")
                .onCloseRequest(() -> false).onClosed(closed::incrementAndGet));
        assertTrue(parked.isOpen() && shown.isOpen());
        host.disposeAll();
        assertFalse(parked.isOpen() || shown.isOpen());
        assertEquals(2, closed.get());
        assertFalse(host.holdsDrawers());
    }

    @Test
    void vetoKeepsItOpenAndBlocksReplacement() {
        AtomicBoolean valid = new AtomicBoolean(false);
        AtomicInteger closed = new AtomicInteger();
        Drawer.Handle a = Drawer.open(anchor, new Drawer.Spec("a").body(new JLabel())
                .onCloseRequest(valid::get).onClosed(closed::incrementAndGet));
        assertFalse(a.close());
        assertFalse(host.closeDrawer());
        Drawer.Handle b = Drawer.open(anchor, new Drawer.Spec("b").body(new JLabel()));
        assertFalse(b.isOpen(), "a refused to close");
        assertTrue(a.isOpen());
        valid.set(true);
        Drawer.Handle c = Drawer.open(anchor, new Drawer.Spec("c").body(new JLabel()));
        assertTrue(c.isOpen());
        assertFalse(a.isOpen());
        assertEquals(1, closed.get());
        assertFalse(live(a).panel.getParent() == host, "replaced panel removed");
        c.dispose();
        assertFalse(host.isDrawerOpen());
        assertEquals(1, host.getComponentCount(), "only the content is left");
    }

    @Test
    void sectionsSwitchTheBodyAndReadBadges() {
        JLabel general = new JLabel("general");
        JLabel injection = new JLabel("injection");
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("p").sections(List.of(
                new Drawer.Section("Setup", "General", null, general),
                new Drawer.Section("Setup", "Injection", () -> "3", injection))));
        host.doLayout();
        assertTrue(general.isVisible());
        assertFalse(injection.isVisible());
        h.select("Injection");
        assertTrue(injection.isVisible());
        assertFalse(general.isVisible());
    }

    @Test
    void withoutAHostTheFallbackNeverThrows() {
        Drawer.Handle h = Drawer.open(new JLabel(), new Drawer.Spec("x").body(new JLabel()));
        assertTrue(h.close());
        h.dispose();
    }

    @Test
    void globalDrawerStaysOverEveryTabAndATabStripClickKeepsIt() {
        Drawer.Handle h = Drawer.open(host, new Drawer.Spec("Log").body(new JLabel()).global(true).dirty(() -> true));
        tabs.setSelectedComponent(second);
        assertTrue(live(h).panel.isVisible(), "a global drawer belongs to no tab");
        host.outsideClick(press(tabs));
        assertFalse(h.isStashed(), "switching tabs never hides a global drawer");
        host.outsideClick(press(second));
        assertTrue(h.isStashed(), "a press on the content still hides it");
    }

    @Test
    void tabStripClickHidesATabDrawer() {
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("x").body(new JLabel()).dirty(() -> true));
        host.outsideClick(press(tabs));
        assertTrue(h.isStashed());
    }

    @Test
    void pinnedGlobalDrawerDocksIntoTheSelectedTab() throws Exception {
        Drawer.Handle h = Drawer.open(host, new Drawer.Spec("Log").body(new JLabel()).global(true).pinned(true).width(0.5, 100, 2000));
        settle();
        assertTrue(rightInset(first) > 0);
        tabs.setSelectedComponent(second);
        settle();
        assertEquals(0, rightInset(first), "the old tab gets its border back");
        assertTrue(rightInset(second) > 0, "docked into the newly selected tab");
        h.dispose();
        settle();
        assertEquals(0, rightInset(second));
    }

    @Test
    void pinnedDockingLeavesTheTabContentItsMinimum() throws Exception {
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("x").body(new JLabel()).pinned(true).width(0.99, 100, 5000));
        settle();
        assertTrue(first.getWidth() - live(h).panel.getWidth() >= 320);
    }

    @Test
    void escapeHidesADrawerThatAsksForIt() {
        Drawer.Handle clean = Drawer.open(anchor, new Drawer.Spec("view").body(new JLabel()).escapeStashes(true));
        escape();
        assertFalse(clean.isOpen(), "nothing unsaved: Esc closes a rail view");
        Drawer.Handle rail = Drawer.open(anchor, new Drawer.Spec("view").body(new JLabel()).escapeStashes(true).dirty(() -> true));
        escape();
        assertTrue(rail.isOpen());
        assertTrue(rail.isStashed());
        rail.dispose();
        Drawer.Handle record = Drawer.open(anchor, new Drawer.Spec("record").body(new JLabel()));
        escape();
        assertFalse(record.isOpen(), "other drawers still close on Esc");
    }

    @Test
    void pinnedStateAndWidthAreRememberedPerKey() throws Exception {
        java.util.Map<String, String> prefs = new java.util.HashMap<>();
        FormDialogs.installSizeStore(prefs::get, prefs::put);
        try {
            Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("view").body(new JLabel()).key("k"));
            assertFalse(h.isPinned());
            live(h).togglePin();
            settle();
            live(h).resizedTo(400);
            host.doLayout();
            live(h).resizeDone();
            h.dispose();
            assertEquals("true", prefs.get(FormDialogs.SIZE_PREFIX + "drawer.pinned.k"));
            assertEquals("400", prefs.get(FormDialogs.SIZE_PREFIX + "drawer.width.k"));
            Drawer.Handle again = Drawer.open(anchor, new Drawer.Spec("view").body(new JLabel()).key("k"));
            assertTrue(again.isPinned());
            host.doLayout();
            assertEquals(400, live(again).panel.getWidth());
            live(again).resizedTo(5000); // past what fits: the width on screen is saved
            host.doLayout();
            live(again).resizeDone();
            assertEquals(String.valueOf(live(again).panel.getWidth()), prefs.get(FormDialogs.SIZE_PREFIX + "drawer.width.k"));
        } finally {
            FormDialogs.installSizeStore(null, null);
        }
    }

    @Test
    void onlyTheLeftGripCarriesTheResizeCursor() throws Exception { // the drawer itself once kept it after a drag
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("view").body(new JLabel("body")));
        settle();
        host.doLayout();
        javax.swing.JPanel panel = live(h).panel;
        panel.doLayout();
        Component grip = java.util.Arrays.stream(panel.getComponents())
                .filter(c -> "drawer.resizeGrip".equals(c.getName())).findFirst().orElseThrow();
        assertEquals(java.awt.Cursor.W_RESIZE_CURSOR, grip.getCursor().getType());
        assertEquals(panel.getHeight(), grip.getHeight());
        assertFalse(panel.isCursorSet(), "the drawer panel never sets a cursor its children would inherit");
        for (Component c : panel.getComponents()) {
            if (c != grip) assertTrue(c.getX() >= grip.getWidth(), "content starts right of the grip");
        }
        java.awt.event.MouseEvent down = new java.awt.event.MouseEvent(grip, java.awt.event.MouseEvent.MOUSE_PRESSED, 0, 0, 2, 50, 1, false);
        for (var l : grip.getMouseListeners()) l.mousePressed(down);
        java.awt.event.MouseEvent up = new java.awt.event.MouseEvent(grip, java.awt.event.MouseEvent.MOUSE_RELEASED, 0, 0, 2, 50, 1, false);
        for (var l : grip.getMouseListeners()) l.mouseReleased(up);
        assertFalse(panel.isCursorSet());
        h.dispose();
    }

    @Test
    void aViewLastShownUnderAnotherThemeGetsFreshDelegatesWhenItOpens() throws Exception {
        int[] updates = {0};
        JLabel view = new JLabel("view") {
            @Override public void updateUI() { super.updateUI(); updates[0]++; }
        };
        updates[0] = 0;
        Drawer.open(anchor, new Drawer.Spec("view").body(view)).dispose();
        settle();
        assertEquals(0, updates[0], "made under the current look and feel: left alone");
        view.putClientProperty("corestra.drawer.lookAndFeel", new Object()); // as if shown before a theme switch
        Drawer.open(anchor, new Drawer.Spec("view").body(view)).dispose();
        settle();
        assertEquals(1, updates[0], "stale delegates rebuilt once");
        Drawer.open(anchor, new Drawer.Spec("view").body(view)).dispose();
        settle();
        assertEquals(1, updates[0], "not again while the theme is unchanged");
    }

    @Test
    void aDrawerThatWaitedThroughAThemeSwitchGetsAFreshHeaderToo() throws Exception {
        int[] updates = {0};
        JLabel header = new JLabel("header") {
            @Override public void updateUI() { super.updateUI(); updates[0]++; }
        };
        Drawer.Handle h = Drawer.open(anchor, new Drawer.Spec("Record").body(new JLabel()).header(header).key("t.record").dirty(() -> true));
        settle();
        updates[0] = 0;
        Drawer.open(anchor, new Drawer.Spec("Other").body(new JLabel())).dispose(); // sets the record's drawer aside, off the window
        host.restoreStashed();
        settle();
        assertEquals(0, updates[0], "same theme: left alone");
        JComponent frame = (JComponent) javax.swing.SwingUtilities.getAncestorOfClass(Drawer.Panel.class, header);
        Drawer.open(anchor, new Drawer.Spec("Other").body(new JLabel())).dispose();
        frame.putClientProperty("corestra.drawer.lookAndFeel", new Object()); // as if the theme had switched while it waited
        host.restoreStashed();
        settle();
        assertEquals(1, updates[0], "else dark titles on a dark drawer");
        h.dispose();
    }

    @Test
    void theBringBackKeyOpensADrawerWaitingBehindAClosedOne() throws Exception {
        Drawer.Handle edited = Drawer.open(anchor, new Drawer.Spec("Edit row").body(new JLabel()).key("t.edit").dirty(() -> true));
        Drawer.open(anchor, new Drawer.Spec("Other").body(new JLabel())).dispose();
        settle();
        assertTrue(edited.isStashed());
        host.getActionMap().get("corestra.overlay.stash").actionPerformed(null);
        assertFalse(edited.isStashed(), "it did nothing: no current drawer");
        host.getActionMap().get("corestra.overlay.stash").actionPerformed(null);
        assertTrue(edited.isStashed(), "and hides it again");
        edited.dispose();
    }

    @Test
    void escOutsideAPinnedDrawerLeavesItOpen() {
        Drawer.Handle handle = Drawer.open(anchor, new Drawer.Spec("Side").body(new JLabel()));
        assertTrue(host.getActionMap().get("corestra.overlay.close").isEnabled());
        host.setPinned(live(handle), true);
        assertFalse(host.getActionMap().get("corestra.overlay.close").isEnabled(), "focus is in the content, not in the drawer");
        handle.dispose();
    }

    @Test
    void aDraftIsSetAsideInsteadOfLost() {
        boolean[] typed = {false};
        Drawer.Handle handle = Drawer.open(anchor, new Drawer.Spec("Draft").body(new JLabel()).draft("t.draft", () -> typed[0], "Discard?"));
        typed[0] = true;
        host.outsideClick(press(first));
        assertTrue(handle.isOpen() && handle.isStashed());
        host.restoreStashed();
        typed[0] = false;
        host.outsideClick(press(first));
        assertFalse(handle.isOpen(), "nothing typed: closes");
    }

    private static java.awt.event.MouseEvent press(Component source) {
        return new java.awt.event.MouseEvent(source, java.awt.event.MouseEvent.MOUSE_PRESSED, 0, 0, 1, 1, 1, false);
    }

    private void settle() throws Exception {
        host.doLayout();
        javax.swing.SwingUtilities.invokeAndWait(() -> { });
        javax.swing.SwingUtilities.invokeAndWait(() -> { });
    }

    private static int rightInset(JComponent c) {
        return c.getBorder() == null ? 0 : c.getBorder().getBorderInsets(c).right;
    }

    private void escape() {
        Object key = host.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0));
        host.getActionMap().get(key).actionPerformed(null);
    }

    private boolean escapeEnabled() {
        Object key = host.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0));
        return host.getActionMap().get(key).isEnabled();
    }
}
