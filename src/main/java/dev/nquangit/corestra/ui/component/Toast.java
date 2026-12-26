package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.ui.CorestraRootPanel;
import dev.nquangit.corestra.ui.component.UiPalette.Tone;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Short, non-focusable notifications at the bottom-right of the Corestra tab (or of the anchor's window): a rounded
 * body with a left bar in the severity colour and an optional action such as "Undo". Up to three stack, newest at the
 * bottom; each hides by itself (later when it has an action) and hovering pauses the timer. Clicking the body closes
 * it. Safe to call from any thread; does nothing when headless.
 *
 * <p>Each toast is its own owned {@link JWindow} rather than a component in Burp's frame: it never touches Burp's
 * root pane or the layered pane the Corestra overlays use, appears over popped-out windows too, and goes away with
 * its owner.</p>
 */
public final class Toast {
    private static final ToastStack<Shown> STACK = new ToastStack<>(); // EDT only

    private Toast() {
    }

    /** Neutral feedback (info colour). */
    public static void show(Component anchor, String text) {
        show(anchor, Tone.INFO, text, null, null);
    }

    /** Something worked: "Copied", "Saved". */
    public static void success(Component anchor, String text) {
        show(anchor, Tone.OK, text, null, null);
    }

    public static void info(Component anchor, String text) {
        show(anchor, Tone.INFO, text, null, null);
    }

    public static void warn(Component anchor, String text) {
        show(anchor, Tone.WARN, text, null, null);
    }

    public static void error(Component anchor, String text) {
        show(anchor, Tone.BAD, text, null, null);
    }

    /**
     * Shows {@code text} in {@code tone}; with {@code actionLabel} and {@code action} it also shows a button (e.g.
     * "Undo") that runs {@code action} on the EDT and closes the toast. Run the result on the EDT to close it earlier.
     */
    public static Runnable show(Component anchor, Tone tone, String text, String actionLabel, Runnable action) {
        if (GraphicsEnvironment.isHeadless()) return () -> { };
        Shown shown = new Shown();
        SwingUtilities.invokeLater(() -> {
            if (!shown.closed) open(shown, anchor, tone == null ? Tone.INFO : tone, text == null ? "" : text,
                    actionLabel != null && action != null ? actionLabel : null, action);
        });
        return () -> {
            shown.closed = true;
            dismiss(shown);
        };
    }

    private static final class Shown {
        JWindow window;
        Timer timer;
        Component host;
        boolean closed;
    }

    private static void open(Shown shown, Component anchor, Tone tone, String text, String actionLabel, Runnable action) {
        Component host = host(anchor);
        Window owner = host instanceof Window window ? window : host == null ? null : SwingUtilities.getWindowAncestor(host);
        shown.host = host;
        shown.window = new JWindow(owner);
        shown.window.setFocusableWindowState(false);
        shown.window.setAlwaysOnTop(false);
        boolean translucent = translucencySupported(shown.window);
        if (translucent) shown.window.setBackground(new Color(0, 0, 0, 0));

        Body body = new Body(tone, translucent);
        if (tone != Tone.INFO) {
            JLabel glyph = new JLabel(switch (tone) { case OK -> "✓"; case BAD -> "✕"; case WARN -> "!"; default -> "•"; });
            glyph.setForeground(tone.foreground());
            glyph.setFont(glyph.getFont().deriveFont(Font.BOLD));
            body.add(glyph, BorderLayout.WEST);
        }
        JLabel label = new JLabel(ChooserPopup.clip(text, 120)); // a toast never grows past the screen
        label.setForeground(UiPalette.text());
        if (text.length() > 120) label.setToolTipText(Tooltips.text(text));
        body.add(label, BorderLayout.CENTER);
        if (actionLabel != null) {
            StyledButton button = StyledButton.ghost(actionLabel);
            button.setFocusable(false);
            button.addActionListener(event -> {
                dismiss(shown);
                action.run();
            });
            body.add(button, BorderLayout.EAST);
        }
        MouseAdapter hover = new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent event) { shown.timer.stop(); }
            @Override public void mouseExited(MouseEvent event) {
                if (body.getMousePosition(true) == null) shown.timer.restart();
            }
            @Override public void mouseClicked(MouseEvent event) {
                if (event.getComponent() != null && !(event.getComponent() instanceof StyledButton)) dismiss(shown);
            }
        };
        for (Component part : body.getComponents()) part.addMouseListener(hover);
        body.addMouseListener(hover);
        shown.window.setContentPane(body);
        shown.window.pack();

        shown.timer = new Timer(ToastStack.visibleMillis(tone, actionLabel != null), event -> dismiss(shown));
        shown.timer.setRepeats(false);
        STACK.push(shown).ifPresent(Toast::close);
        relayout();
        shown.window.setVisible(true);
        shown.timer.start();
    }

    private static void dismiss(Shown shown) {
        if (STACK.remove(shown)) {
            close(shown);
            relayout();
        }
    }

    private static void close(Shown shown) {
        shown.timer.stop();
        shown.window.dispose();
    }

    /** Places the toasts again: one was added or removed, or a drawer opened under them. */
    static void relayout() {
        List<Shown> items = STACK.items();
        if (items.isEmpty()) return;
        Rectangle host = bounds(items.getLast().host);
        List<Dimension> sizes = new ArrayList<>();
        for (Shown item : items) sizes.add(item.window.getSize());
        List<Point> points = ToastStack.layout(host, sizes);
        for (int i = 0; i < items.size(); i++) items.get(i).window.setLocation(points.get(i));
    }

    /** The Corestra root panel holding {@code anchor}, else its window, else the active window. */
    private static Component host(Component anchor) {
        if (anchor != null) {
            Component root = SwingUtilities.getAncestorOfClass(CorestraRootPanel.class, anchor);
            if (root != null && root.isShowing()) return root;
            Window window = anchor instanceof Window w ? w : SwingUtilities.getWindowAncestor(anchor);
            if (window != null && window.isShowing()) return window;
        }
        return KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
    }

    private static Rectangle bounds(Component host) {
        if (host != null && host.isShowing()) {
            int footer = host instanceof CorestraRootPanel root && root.drawerAnchor() instanceof OverlayHost overlay
                    ? overlay.footerHeight() : 0;
            return new Rectangle(host.getLocationOnScreen(), new Dimension(host.getWidth(), host.getHeight() - footer));
        }
        return GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
    }

    private static boolean translucencySupported(Window window) {
        GraphicsDevice device = window.getGraphicsConfiguration().getDevice();
        return device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT);
    }

    /** Rounded body with a severity bar on the left. */
    private static final class Body extends JPanel {
        private static final int BAR = 4;
        private final Tone tone;
        private final boolean rounded;

        Body(Tone tone, boolean rounded) {
            super(new BorderLayout(8, 0));
            this.tone = tone;
            this.rounded = rounded;
            setOpaque(!rounded);
            setBackground(UiPalette.surface());
            setBorder(BorderFactory.createEmptyBorder(6, BAR + 10, 6, 8));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int arc = rounded ? 10 : 0;
                RoundRectangle2D shape = new RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, arc, arc);
                g2.setColor(UiPalette.surface());
                g2.fill(shape);
                Graphics2D bar = (Graphics2D) g2.create();
                bar.clip(shape);
                bar.setColor(tone.foreground());
                bar.fillRect(0, 0, BAR, getHeight());
                bar.dispose();
                g2.setColor(UiPalette.line());
                g2.draw(shape);
            } finally {
                g2.dispose();
            }
        }
    }
}
