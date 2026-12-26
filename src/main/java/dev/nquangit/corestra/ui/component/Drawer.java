package dev.nquangit.corestra.ui.component;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.Border;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FocusTraversalPolicy;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * A non-modal, web-style side drawer at the right of the Corestra tab that opened it (shown at full width at once).
 *
 * <pre>{@code
 * Drawer.Handle h = Drawer.open(table, new Drawer.Spec("Corp SSO")
 *         .sections(List.of(new Drawer.Section("General", null, generalForm),
 *                           new Drawer.Section("Injection", () -> "3", injectionTable)))
 *         .header(testLoginButton)
 *         .footerText("Saved automatically · Esc to close")
 *         .onCloseRequest(form::validateAndShowErrors));
 * }</pre>
 *
 * <p>Shown inside the nearest {@link OverlayHost} ancestor of {@code anchor}; without one (tests, components
 * shown in their own window) the same content opens in a non-modal dialog, so callers never break. Esc, the
 * ✕ button, Close and a click on the dimmed area all go through {@link Spec#onCloseRequest}.</p>
 */
public final class Drawer {
    private Drawer() {
    }

    /**
     * One page of a drawer with a left nav.
     *
     * @param group     nav heading shown above this row when it differs from the previous row's, or {@code null}
     * @param name      nav label (also the key for {@link Handle#select})
     * @param badge     small count/marker next to the label ({@code null}/blank = none); re-read on refresh
     * @param component the page shown when the row is selected
     */
    public record Section(String group, String name, Supplier<String> badge, Component component) {
        public Section {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(component, "component");
        }

        /** A section without a nav heading. */
        public Section(String name, Supplier<String> badge, Component component) {
            this(null, name, badge, component);
        }
    }

    /** What a drawer shows. Fluent setters; only the title is required, plus a body or sections. */
    public static final class Spec {
        private final String title;
        private Component body;
        private List<Section> sections = List.of();
        private List<Component> header = List.of();
        private javax.swing.Icon icon;
        private List<Component> footerButtons = List.of();
        private String footerText = "Esc to close";
        private double widthRatio = 0.65;
        private int minWidth = 420;
        private int maxWidth = 1200;
        private BooleanSupplier onCloseRequest;
        private Runnable onClosed;
        private String key;
        private Component region;
        private boolean pinned;
        private boolean global;
        private String draftQuestion;
        private boolean escapeStashes;
        private Runnable onStateChange;
        private BooleanSupplier dirty;
        private Runnable beforeHide;
        private Runnable onSave;

        public Spec(String title) {
            this.title = Objects.requireNonNullElse(title, "");
        }

        /** The single body (ignored when sections are set). */
        public Spec body(Component body) {
            this.body = body;
            return this;
        }

        /** The caller's components (body or section pages): they may outlive one drawer and miss a theme change. */
        List<Component> contents() {
            List<Component> out = new ArrayList<>();
            if (sections.isEmpty() && body != null) out.add(body);
            for (Section s : sections) out.add(s.component());
            return out;
        }

        /** Pages with a left nav; the first is selected on open. */
        public Spec sections(List<Section> sections) {
            this.sections = List.copyOf(sections);
            return this;
        }

        /** Icon before the title (e.g. the record's avatar or kind glyph). */
        public Spec icon(javax.swing.Icon icon) {
            this.icon = icon;
            return this;
        }

        /** Extra components in the header after the title (e.g. a status pill or "▶ Test login"). */
        public Spec header(Component... components) {
            this.header = List.of(components);
            return this;
        }

        /** Buttons in the footer before the built-in Close button. */
        public Spec footerButtons(Component... buttons) {
            this.footerButtons = List.of(buttons);
            return this;
        }

        /** Muted text on the left of the footer, e.g. "Saved automatically · Esc to close". */
        public Spec footerText(String text) {
            this.footerText = Objects.requireNonNullElse(text, "");
            return this;
        }

        /** Width as a share of the tab (default 0.65), clamped to {@code [min, max]} pixels and the tab width. */
        public Spec width(double ratio, int min, int max) {
            this.widthRatio = ratio;
            this.minWidth = min;
            this.maxWidth = max;
            return this;
        }

        /** Veto: return {@code false} to keep the drawer open (e.g. after showing inline validation errors). */
        public Spec onCloseRequest(BooleanSupplier veto) {
            this.onCloseRequest = veto;
            return this;
        }

        /**
         * Unsaved edits: while {@code true}, a click outside or Esc hides (stashes) the drawer instead of closing it,
         * and opening another drawer keeps this one aside (one per {@link #key}). Content implementing
         * {@link UnsavedChanges} counts too.
         */
        public Spec dirty(BooleanSupplier dirty) {
            this.dirty = dirty;
            return this;
        }

        /**
         * Runs before a drawer with unsaved edits is hidden (click outside, Esc, another drawer, another root tab),
         * e.g. to save a valid record; when it leaves nothing unsaved the drawer closes instead of being stashed.
         */
        public Spec beforeHide(Runnable beforeHide) {
            this.beforeHide = beforeHide;
            return this;
        }

        /** What the save hotkey runs while the focus is anywhere in the drawer, its header included. */
        public Spec onSave(Runnable onSave) {
            this.onSave = onSave;
            return this;
        }

        /**
         * Typed work the drawer never loses by accident: while {@code dirty} a click outside, Esc or another drawer sets
         * it aside on the rail, and ✕ or Close asks {@code question} first. Set the body before this.
         */
        public Spec draft(String key, BooleanSupplier dirty, String question) {
            return draft(key, dirty, question, "Discard", "Keep editing");
        }

        /** {@link #draft(String, BooleanSupplier, String)} with buttons that say what closing does and what stays. */
        public Spec draft(String key, BooleanSupplier dirty, String question, String close, String keep) {
            draftQuestion = question;
            return key(key).dirty(dirty).onCloseRequest(() -> !dirty.getAsBoolean()
                    || MessageDialogs.confirm(body, question, title, close, keep));
        }

        /** Runs once after the drawer closed. */
        public Spec onClosed(Runnable onClosed) {
            this.onClosed = onClosed;
            return this;
        }

        /**
         * Stable key of one feature's drawer: the width the user drags to and the pinned state are remembered per key
         * (prefs). The host keeps at most one drawer per key (shown or stashed): opening a spec with the same key and
         * title brings that drawer back; another title (another record) closes it first.
         */
        public Spec key(String key) {
            this.key = key;
            return this;
        }

        /** Unpinned, the drawer floats over this component (e.g. the request/response area) instead of the whole tab. */
        public Spec region(Component region) {
            this.region = region;
            return this;
        }

        /** Runs after the drawer was shown, hidden (stashed/other tab), pinned or unpinned. */
        public Spec onStateChange(Runnable onStateChange) {
            this.onStateChange = onStateChange;
            return this;
        }

        void stateChanged() {
            if (onStateChange != null) onStateChange.run();
        }

        /** Belongs to no root tab: stays on screen over whichever tab is selected (global rail views). */
        public Spec global(boolean global) {
            this.global = global;
            return this;
        }

        boolean isGlobal() {
            return global;
        }

        /** Esc hides (stashes) the drawer instead of asking it to close (views opened from a {@link ViewRail}). */
        public Spec escapeStashes(boolean escapeStashes) {
            this.escapeStashes = escapeStashes;
            return this;
        }

        boolean escapeStashes() {
            return escapeStashes;
        }

        /** Opens already pinned (docked as a side panel); with a {@link #key} the user's last choice wins. */
        public Spec pinned(boolean pinned) {
            this.pinned = pinned;
            return this;
        }

        /** What closing this draft loses, as a question; null = not a {@link #draft}. */
        String draftQuestion() {
            return draftQuestion;
        }

        String key() {
            return key;
        }

        Component region() {
            return region;
        }

        String title() {
            return title;
        }

        double widthRatio() {
            return widthRatio;
        }

        int minWidth() {
            return minWidth;
        }

        int maxWidth() {
            return maxWidth;
        }
    }

    /** Control over an opened drawer. */
    public interface Handle {
        /** Asks the drawer to close (the veto may refuse). @return {@code true} when it is closed afterwards */
        boolean close();

        /** Closes without asking the veto. */
        void dispose();

        /** {@code true} while the drawer is open (also while hidden because another root tab is shown). */
        boolean isOpen();

        /** Selects the nav section with this name (no-op without sections or unknown name). */
        void select(String sectionName);

        /** Re-reads the section badges. */
        void refresh();

        /** Hides the drawer keeping its state; Corestra's view rail (or the stash hotkey) brings it back. */
        default void stash() { }

        /** Shows a stashed drawer again. */
        default void restore() { }

        /** {@code true} while hidden by {@link #stash()}. */
        default boolean isStashed() { return false; }

        /** {@code true} while docked as a side panel. */
        default boolean isPinned() { return false; }
    }

    private static final String WIDTH_KEY = "drawer.width.";
    private static final String PINNED_KEY = "drawer.pinned.";

    /**
     * Opens a drawer for {@code anchor}. When another drawer is open in the same host it must agree to close
     * first, unless it has unsaved edits and a {@link Spec#key key}: then it is stashed instead. If it refuses, the
     * returned handle reports {@link Handle#isOpen()} {@code false}. When the host already holds a drawer with the
     * same key (shown or stashed) and the same title, that drawer is brought back and its handle returned
     * ({@code spec} is then ignored); with another title (another record of the same kind) the held one is closed
     * first, after asking when it has unsaved edits.
     */
    public static Handle open(Component anchor, Spec spec) {
        Objects.requireNonNull(spec, "spec");
        OverlayHost host = anchor == null ? null
                : anchor instanceof OverlayHost h ? h
                : (OverlayHost) SwingUtilities.getAncestorOfClass(OverlayHost.class, anchor);
        Live held = host == null ? null : host.byKey(spec.key);
        if (held != null) {
            boolean dirty = held.dirty();
            if (held.spec.title.equals(spec.title) || dirty && !host.confirmReplace(held, spec)) {
                host.reveal(held);
                return held;
            }
            if (dirty && held.spec.draftQuestion != null) held.dispose(); // just answered: do not ask the same again
            else if (!held.close()) {
                host.reveal(held);
                return held;
            }
        }
        Live live = new Live(spec);
        if (host != null) {
            live.host = host;
            live.pinned = spec.pinned;
            if (spec.key != null) {
                try { live.userWidth = Integer.parseInt(Objects.requireNonNullElse(FormDialogs.read(WIDTH_KEY + spec.key), "0").strip()); }
                catch (NumberFormatException ignored) { live.userWidth = 0; }
                String pinned = FormDialogs.read(PINNED_KEY + spec.key);
                if (pinned != null) live.pinned = Boolean.parseBoolean(pinned.strip());
            }
            live.panel.showDockControls();
            live.panel.updatePin(live.pinned);
            live.open = host.show(live, anchor);
        } else {
            live.openDialog(anchor);
        }
        return live;
    }

    /** An opened drawer: its panel and where it is shown. */
    static final class Live implements Handle {
        final Spec spec;
        final Panel panel;
        OverlayHost host;
        JDialog dialog;
        boolean open;
        boolean pinned;
        boolean stashed;
        /** The root tab it belongs to (null = global or a host without tabs). */
        Component owner;
        /** Width the user dragged to (0 = from the spec's ratio). */
        int userWidth;

        /** Unsaved edits: the spec's supplier, or content implementing {@link UnsavedChanges}. */
        boolean dirty() {
            return spec.dirty != null && spec.dirty.getAsBoolean() || hasUnsaved(panel);
        }

        /** Gives a drawer about to be hidden with unsaved edits the chance to save them ({@link Spec#beforeHide}). */
        void beforeHide() {
            if (spec.beforeHide != null && dirty()) spec.beforeHide.run();
        }

        private static boolean hasUnsaved(Component component) {
            return !unsaved(component).isEmpty();
        }

        /** Content under {@code component} holding an unsaved edit, in tree order. */
        static List<UnsavedChanges> unsaved(Component component) {
            List<UnsavedChanges> out = new ArrayList<>();
            collectUnsaved(component, out);
            return out;
        }

        private static void collectUnsaved(Component component, List<UnsavedChanges> out) {
            if (component instanceof UnsavedChanges changes && changes.hasUnsavedChanges()) out.add(changes);
            if (component instanceof java.awt.Container container) {
                for (Component child : container.getComponents()) collectUnsaved(child, out);
            }
        }

        Live(Spec spec) {
            this.spec = spec;
            this.panel = new Panel(spec, this);
        }

        @Override
        public void stash() {
            if (open && host != null) host.stash(this);
        }

        @Override
        public void restore() {
            if (open && host != null) host.restore(this);
        }

        @Override
        public boolean isStashed() {
            return stashed;
        }

        @Override
        public boolean isPinned() {
            return pinned;
        }

        void togglePin() {
            if (open && host != null) host.setPinned(this, !pinned);
            panel.updatePin(pinned);
            if (spec.key != null) FormDialogs.write(PINNED_KEY + spec.key, String.valueOf(pinned));
        }

        void resizedTo(int width) {
            userWidth = Math.max(240, width);
            if (host != null) host.relayout();
        }

        void resizeDone() {
            if (host != null) userWidth = host.clampedWidth(userWidth); // save what is on screen, not the raw drag
            if (spec.key != null && userWidth > 0) FormDialogs.write(WIDTH_KEY + spec.key, String.valueOf(userWidth));
        }

        boolean mayClose() {
            if (spec.onCloseRequest != null) return spec.onCloseRequest.getAsBoolean();
            return unsaved(panel).stream().allMatch(UnsavedChanges::confirmLeave);
        }

        /** Called once the drawer left the screen. */
        void closed() {
            if (!open) return;
            open = false;
            if (spec.onClosed != null) spec.onClosed.run();
        }

        @Override
        public boolean close() {
            if (!open) return true;
            if (host != null) return host.requestClose(this);
            if (!mayClose()) return false;
            dispose();
            return true;
        }

        @Override
        public void dispose() {
            if (!open) return;
            if (host != null) {
                host.forceClose(this);
            } else if (dialog != null) {
                dialog.dispose();
                closed();
            }
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void select(String sectionName) {
            panel.select(sectionName);
        }

        @Override
        public void refresh() {
            panel.refreshBadges();
        }

        private void openDialog(Component anchor) {
            if (GraphicsEnvironment.isHeadless()) return;
            Window owner = anchor == null ? null : SwingUtilities.getWindowAncestor(anchor);
            dialog = new JDialog(owner, spec.title, java.awt.Dialog.ModalityType.MODELESS);
            dialog.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
            dialog.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    close();
                }
            });
            dialog.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                    .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "corestra.drawer.close");
            dialog.getRootPane().getActionMap().put("corestra.drawer.close", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    close();
                }
            });
            dialog.setContentPane(panel);
            UiPolish.apply(panel);
            Rectangle screen = owner != null ? owner.getGraphicsConfiguration().getBounds()
                    : GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            int baseWidth = owner != null ? owner.getWidth() : 1280;
            Rectangle size = DrawerState.bounds(new Rectangle(0, 0, Math.min(baseWidth, screen.width), 0),
                    spec.widthRatio, spec.minWidth, spec.maxWidth);
            int height = Math.min(screen.height - 40, owner != null ? (int) (owner.getHeight() * 0.85) : 640);
            dialog.setSize(Math.max(size.width, 360), Math.max(height, 320));
            dialog.setLocationRelativeTo(owner);
            open = true;
            dialog.setVisible(true);
            panel.focusFirst();
        }
    }

    /** The drawer frame {@code content} is shown in, or null outside a drawer. */
    public static Component frameOf(Component content) {
        return SwingUtilities.getAncestorOfClass(Panel.class, content);
    }

    /** Drawer chrome: header, optional nav, body, footer. */
    static final class Panel extends JPanel {
        private final JPanel cards = new JPanel(new CardLayout());
        private final List<NavRow> rows = new ArrayList<>();
        private final List<Section> sections;
        private final JComponent bodyHolder;
        private final IconButton pin;
        private final IconButton stash;
        private final Grip grip;
        /** Shown while content implementing {@link UnsavedChanges} holds an edit (polled only while on screen). */
        private final StatusPill notSaved = new StatusPill("Not saved", UiPalette.Tone.WARN) {
            @Override public Dimension getMinimumSize() { return getPreferredSize(); } // a long title is cut, not this
        };
        private final javax.swing.Timer saveState = new javax.swing.Timer(500, e -> {
            if (isShowing()) refreshSaveState();
        });

        Panel(Spec spec, Live live) {
            super(null);
            grip = new Grip(live);
            setLayout(new BorderLayout() { // the grip covers the left border; the rest is an ordinary BorderLayout
                @Override public void addLayoutComponent(Component comp, Object constraints) {
                    if (comp != grip) super.addLayoutComponent(comp, constraints);
                }

                @Override public void layoutContainer(Container target) {
                    super.layoutContainer(target);
                    grip.setBounds(0, 0, ResizeEdge.WIDTH, target.getHeight());
                }
            });
            add(grip);
            Runnable close = live::close;
            this.sections = spec.sections;
            setBorder(new ResizeEdge());
            setFocusCycleRoot(true);
            // Swing routes a click to the deepest component with a mouse listener; without one here, clicks on labels
            // and empty space would fall through to the content underneath.
            MouseAdapter swallow = new MouseAdapter() { };
            addMouseListener(swallow);
            addMouseMotionListener(swallow);
            addMouseWheelListener(swallow);
            getAccessibleContext().setAccessibleName(spec.title);

            JPanel header = new Bar();
            header.setLayout(new BoxLayout(header, BoxLayout.X_AXIS));
            header.setBorder(BorderFactory.createCompoundBorder(new BottomLine(), BorderFactory.createEmptyBorder(6, 12, 6, 8)));
            JLabel title = new JLabel(spec.title);
            if (spec.icon != null) {
                title.setIcon(spec.icon);
                title.setIconTextGap(8);
            }
            Font base = UIManager.getFont("Label.font");
            if (base != null) title.setFont(base.deriveFont(Font.BOLD, base.getSize2D() + 2f));
            title.setMinimumSize(new Dimension(0, title.getPreferredSize().height)); // the title is cut, never the pill or a button
            title.setToolTipText(Tooltips.text(spec.title));
            header.add(title);
            for (Component c : spec.header) {
                header.add(Box.createHorizontalStrut(8));
                header.add(c);
            }
            notSaved.setVisible(false);
            notSaved.setToolTipText("Changes not saved yet: " + saveHint() + " · a click outside or Esc only hides the drawer");
            header.add(Box.createHorizontalStrut(8));
            header.add(notSaved);
            header.add(Box.createHorizontalGlue());
            HotkeyBinder.bind(this, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, dev.nquangit.corestra.actions.HotkeyAction.DRAWER_SAVE,
                    "corestra.drawer.saveContent");
            getActionMap().put("corestra.drawer.saveContent", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent e) {
                    if (spec.onSave != null) spec.onSave.run();
                    else saveContent();
                }

                /** Only while something is unsaved, so the key still reaches other bindings otherwise. */
                @Override public boolean isEnabled() { return spec.onSave != null || !Live.unsaved(Panel.this).isEmpty(); }
            });
            pin = new IconButton(IconButton.Glyph.PIN, "Pin: dock as a side panel (stays open while you click elsewhere)", null, live::togglePin);
            stash = new IconButton(IconButton.Glyph.CHEVRONS_RIGHT, "Hide, keeping its state (bring it back from the rail at the right edge)",
                    dev.nquangit.corestra.actions.HotkeyAction.DRAWER_STASH, live::stash);
            pin.setVisible(false);
            stash.setVisible(false);
            header.add(pin);
            header.add(stash);
            header.add(Box.createHorizontalStrut(4));
            JButton x = StyledButton.neutral("✕");
            x.setToolTipText("Close (Esc)");
            x.getAccessibleContext().setAccessibleName("Close");
            x.addActionListener(e -> close.run());
            header.add(x);
            add(header, BorderLayout.NORTH);

            if (sections.isEmpty()) {
                bodyHolder = cards;
                if (spec.body != null) cards.add(spec.body, "body");
            } else {
                JPanel nav = new Bar();
                nav.setLayout(new BoxLayout(nav, BoxLayout.Y_AXIS));
                nav.setBorder(BorderFactory.createCompoundBorder(new RightLine(), BorderFactory.createEmptyBorder(6, 0, 6, 0)));
                String lastGroup = null;
                for (int i = 0; i < sections.size(); i++) {
                    Section s = sections.get(i);
                    if (s.group() != null && !s.group().equals(lastGroup)) {
                        GroupHeader g = new GroupHeader(s.group(), i == 0);
                        if (base != null) g.setFont(base.deriveFont(Font.BOLD, Math.max(9f, base.getSize2D() - 2f)));
                        nav.add(g);
                    }
                    lastGroup = s.group();
                    NavRow row = new NavRow(this, i, s);
                    rows.add(row);
                    nav.add(row);
                    cards.add(s.component(), String.valueOf(i));
                }
                nav.add(Box.createVerticalGlue());
                add(nav, BorderLayout.WEST);
                bodyHolder = cards;
                selectIndex(0, false);
            }
            add(cards, BorderLayout.CENTER);

            JPanel footer = new Bar();
            footer.setLayout(new BorderLayout(8, 0));
            footer.setBorder(BorderFactory.createCompoundBorder(new TopLine(), BorderFactory.createEmptyBorder(4, 12, 4, 8)));
            JLabel text = new JLabel(spec.footerText);
            text.setForeground(KitColors.muted());
            footer.add(text, BorderLayout.CENTER);
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            buttons.setOpaque(false);
            for (Component b : spec.footerButtons) buttons.add(b);
            JButton closeButton = StyledButton.neutral("Close");
            closeButton.addActionListener(e -> close.run());
            buttons.add(closeButton);
            footer.add(buttons, BorderLayout.EAST);
            add(footer, BorderLayout.SOUTH);
        }

        private static String saveHint() {
            String key = dev.nquangit.corestra.actions.Hotkeys.combo(dev.nquangit.corestra.actions.HotkeyAction.DRAWER_SAVE);
            return key.isEmpty() ? "use the drawer's Save" : key + " saves";
        }

        /** Shows the "Not saved" pill while content implementing {@link UnsavedChanges} holds an edit. */
        void refreshSaveState() {
            boolean show = !Live.unsaved(this).isEmpty();
            if (show == notSaved.isVisible()) return;
            notSaved.setVisible(show);
            revalidate();
            repaint();
        }

        /** Room the Close button takes at the bottom edge. */
        int footerHeight() {
            return ((BorderLayout) getLayout()).getLayoutComponent(BorderLayout.SOUTH).getHeight();
        }

        boolean notSavedShown() {
            return notSaved.isVisible();
        }

        /** The drawer save hotkey: saves every content holding an edit; each shows its own errors. */
        void saveContent() {
            List<UnsavedChanges> pending = Live.unsaved(this);
            if (pending.isEmpty()) return;
            boolean saved = true;
            for (UnsavedChanges changes : pending) saved &= changes.saveChanges();
            if (!saved) Toast.error(this, "Not saved: check the form"); // saved: the pill goes and the view says so
            refreshSaveState();
        }

        @Override
        public void addNotify() {
            super.addNotify();
            saveState.start();
        }

        @Override
        public void removeNotify() {
            saveState.stop(); // never outlives the drawer (unload, record set aside)
            super.removeNotify();
        }

        /** Pin/hide only make sense inside an {@link OverlayHost} (not in the dialog fallback). */
        void showDockControls() {
            pin.setVisible(true);
            stash.setVisible(true);
        }

        void updatePin(boolean pinned) {
            pin.setGlyph(pinned ? IconButton.Glyph.PINNED : IconButton.Glyph.PIN,
                    pinned ? "Unpin: float over the content again" : "Pin: dock as a side panel (stays open while you click elsewhere)");
        }

        void select(String name) {
            for (int i = 0; i < sections.size(); i++) {
                if (sections.get(i).name().equals(name)) {
                    selectIndex(i, false);
                    return;
                }
            }
        }

        void selectIndex(int index, boolean focusRow) {
            if (index < 0 || index >= rows.size()) return;
            for (NavRow row : rows) row.selected = row.index == index;
            ((CardLayout) cards.getLayout()).show(cards, String.valueOf(index));
            refreshBadges();
            if (focusRow) rows.get(index).requestFocusInWindow();
        }

        void refreshBadges() {
            for (NavRow row : rows) row.refresh();
            repaint();
        }

        /** Moves focus to the first focusable component of the body (falls back to the first in the drawer). */
        void focusFirst() {
            SwingUtilities.invokeLater(() -> {
                if (!isShowing()) return;
                FocusTraversalPolicy policy = getFocusTraversalPolicy();
                if (policy == null) return;
                Component first = policy.getFirstComponent(this);
                Component c = first;
                for (int guard = 0; c != null && guard < 500; guard++) {
                    if (SwingUtilities.isDescendingFrom(c, bodyHolder)) {
                        c.requestFocusInWindow();
                        return;
                    }
                    c = policy.getComponentAfter(this, c);
                    if (c == first) break;
                }
                if (first != null) first.requestFocusInWindow();
            });
        }
    }

    /** One nav row: selection bar, label, optional badge. Up/Down move, click/Enter/Space select. */
    /** A category title in the nav: small muted capitals and a rule to the right; not clickable. */
    private static final class GroupHeader extends JLabel {
        GroupHeader(String text, boolean first) {
            super(text.toUpperCase(java.util.Locale.ROOT));
            setBorder(BorderFactory.createEmptyBorder(first ? 4 : 12, 12, 4, 10));
            setAlignmentX(LEFT_ALIGNMENT);
        }

        @Override public Color getForeground() { return KitColors.muted(); }

        @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            FontMetrics fm = g.getFontMetrics(getFont());
            java.awt.Insets in = getInsets();
            int x = in.left + fm.stringWidth(getText()) + 8, y = in.top + fm.getAscent() - fm.getAscent() / 3;
            if (x < getWidth() - in.right) { g.setColor(KitColors.line()); g.drawLine(x, y, getWidth() - in.right, y); }
        }
    }

    /** Badge colour by what it says: errors red, warnings amber, "on"/"OK" green; anything else neutral (null). */
    static UiPalette.Tone badgeTone(String badge) {
        String b = badge == null ? "" : badge.strip().toLowerCase(java.util.Locale.ROOT);
        if (b.contains("error") || b.contains("invalid")) return UiPalette.Tone.BAD;
        if (b.contains("warning")) return UiPalette.Tone.WARN;
        if (b.equals("on") || b.equals("ok")) return UiPalette.Tone.OK;
        return null;
    }

    private static final class NavRow extends JLabel {
        private final Panel owner;
        private final int index;
        private final Section section;
        private boolean selected, hover;
        private String badge = "";
        private static final int INDENT = 20; // items sit under their category title (12)

        NavRow(Panel owner, int index, Section section) {
            this.owner = owner;
            this.index = index;
            this.section = section;
            setFocusable(true);
            setAlignmentX(LEFT_ALIGNMENT);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            getAccessibleContext().setAccessibleName(section.name());
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    owner.selectIndex(index, true);
                }

                @Override public void mouseEntered(MouseEvent e) { hover = true; repaint(); }

                @Override public void mouseExited(MouseEvent e) { hover = false; repaint(); }
            });
            addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent e) {
                    repaint();
                }

                @Override
                public void focusLost(FocusEvent e) {
                    repaint();
                }
            });
            bind(KeyEvent.VK_UP, () -> owner.selectIndex(index - 1, true));
            bind(KeyEvent.VK_DOWN, () -> owner.selectIndex(index + 1, true));
            bind(KeyEvent.VK_ENTER, () -> owner.selectIndex(index, true));
            bind(KeyEvent.VK_SPACE, () -> owner.selectIndex(index, true));
        }

        private void bind(int key, Runnable action) {
            String id = "corestra.nav." + key;
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), id);
            getActionMap().put(id, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    action.run();
                }
            });
        }

        void refresh() {
            String b;
            try {
                b = section.badge() == null ? null : section.badge().get();
            } catch (RuntimeException invalid) {
                b = "invalid"; // e.g. a table that cannot be read while half edited
            }
            badge = b == null ? "" : b.strip();
            getAccessibleContext().setAccessibleDescription(badge.isEmpty() ? null : badge);
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(font());
            int badgeWidth = badge.isEmpty() ? 0 : fm.stringWidth(badge) + 16;
            return new Dimension(Math.max(150, fm.stringWidth(section.name()) + badgeWidth + INDENT + 18), fm.getHeight() + 10);
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }

        private Font font() {
            Font f = UIManager.getFont("Label.font");
            if (f == null) f = getFont();
            return selected ? f.deriveFont(Font.BOLD) : f;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            if (selected) {
                g2.setColor(KitColors.selection());
                g2.fillRect(0, 0, w, h);
                g2.setColor(KitColors.selectionBar());
                g2.fillRect(0, 0, 3, h);
            } else if (hover) {
                g2.setColor(UiTheme.blend(KitColors.bar(), KitColors.line(), 0.45f));
                g2.fillRect(0, 0, w, h);
            }
            g2.setFont(font());
            FontMetrics fm = g2.getFontMetrics();
            int baseline = (h - fm.getHeight()) / 2 + fm.getAscent();
            int right = w - 10;
            if (!badge.isEmpty()) {
                int bw = fm.stringWidth(badge) + 10;
                int bh = fm.getHeight() - 2;
                UiPalette.Tone tone = badgeTone(badge);
                g2.setColor(tone == null ? KitColors.line() : tone.background());
                g2.fillRoundRect(right - bw, (h - bh) / 2, bw, bh, bh, bh);
                g2.setColor(tone == null ? KitColors.text() : tone.foreground());
                g2.drawString(badge, right - bw + 5, baseline);
                right -= bw + 6;
            }
            g2.setColor(KitColors.text());
            String name = section.name();
            Rectangle clip = new Rectangle(INDENT, 0, Math.max(0, right - INDENT), h);
            g2.clip(clip);
            g2.drawString(name, INDENT, baseline);
            g2.setClip(null);
            if (isFocusOwner()) {
                g2.setColor(KitColors.focus());
                g2.setStroke(new BasicStroke(1.2f));
                g2.drawRect(4, 1, w - 9, h - 3);
            }
            g2.dispose();
        }
    }

    /** Header/footer/nav background: a slightly tinted bar, resolved at paint time. */
    private static final class Bar extends JPanel {
        Bar() {
            setOpaque(true);
        }

        @Override
        protected void paintComponent(Graphics g) {
            g.setColor(KitColors.bar());
            g.fillRect(0, 0, getWidth(), getHeight());
        }
    }

    /** One-pixel theme line on one side. */
    private abstract static class Line implements Border {
        private final Insets insets;

        Line(int top, int left, int bottom, int right) {
            insets = new Insets(top, left, bottom, right);
        }

        @Override
        public Insets getBorderInsets(Component c) {
            return (Insets) insets.clone();
        }

        @Override
        public boolean isBorderOpaque() {
            return true;
        }

        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            g.setColor(KitColors.line());
            if (insets.top > 0) g.fillRect(x, y, w, 1);
            if (insets.left > 0) g.fillRect(x, y, 1, h);
            if (insets.bottom > 0) g.fillRect(x, y + h - 1, w, 1);
            if (insets.right > 0) g.fillRect(x + w - 1, y, 1, h);
        }
    }

    /** The drawer's left edge: a 1 px line plus a grab strip (the panel's own area) for drag-to-resize. */
    /**
     * The drag handle over the drawer's left border. It owns the resize cursor: set on the drawer itself, the cursor
     * was inherited by every child and stayed after a drag.
     */
    static final class Grip extends JComponent {
        private int startX = -1, startWidth;

        Grip(Live live) {
            setName("drawer.resizeGrip");
            setOpaque(false); // the border paints the edge underneath
            setCursor(Cursor.getPredefinedCursor(Cursor.W_RESIZE_CURSOR));
            MouseAdapter drag = new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) {
                    if (live.host == null || getParent() == null) return;
                    startX = e.getXOnScreen();
                    startWidth = getParent().getWidth();
                }

                @Override public void mouseDragged(MouseEvent e) {
                    if (startX >= 0) live.resizedTo(startWidth + startX - e.getXOnScreen());
                }

                @Override public void mouseReleased(MouseEvent e) {
                    if (startX >= 0) live.resizeDone();
                    startX = -1;
                }
            };
            addMouseListener(drag);
            addMouseMotionListener(drag);
        }
    }

    private static final class ResizeEdge extends Line {
        static final int WIDTH = 5;

        ResizeEdge() {
            super(0, WIDTH, 0, 0);
        }

        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            g.setColor(KitColors.line());
            g.fillRect(x, y, 1, h);
            g.setColor(KitColors.bar());
            g.fillRect(x + 1, y, WIDTH - 1, h);
            g.setColor(KitColors.muted());
            for (int dy = -8; dy <= 8; dy += 4) g.fillRect(x + 2, y + h / 2 + dy, 2, 2); // grip dots
        }
    }

    private static final class RightLine extends Line {
        RightLine() {
            super(0, 0, 0, 1);
        }
    }

    private static final class TopLine extends Line {
        TopLine() {
            super(1, 0, 0, 0);
        }
    }

    private static final class BottomLine extends Line {
        BottomLine() {
            super(0, 0, 1, 0);
        }
    }

    /** Returns true when {@code c} is a drawer panel or inside one. */
    static boolean insideDrawer(Component c) {
        return c instanceof Panel || c != null && SwingUtilities.getAncestorOfClass(Panel.class, c) != null;
    }
}
