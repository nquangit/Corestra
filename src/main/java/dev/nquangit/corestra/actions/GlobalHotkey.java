package dev.nquangit.corestra.actions;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.Window;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * A hotkey that works in every Burp window (any tab, dialog or Corestra panel), not only in the
 * contexts Burp's hotkey API supports. It listens through the JVM's focus manager, so it only fires
 * while a Burp window has focus, and it consumes the key press it handles.
 */
public final class GlobalHotkey implements AutoCloseable {
    private final KeyEventDispatcher dispatcher;

    private GlobalHotkey(KeyEventDispatcher dispatcher) {
        this.dispatcher = dispatcher;
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher);
    }

    /**
     * Registers {@code combo} (canonical {@link CorestraHotkeys} format); {@code action} runs on the EDT
     * with the focused component (or the active window) as anchor. Blank combo registers nothing.
     */
    public static GlobalHotkey register(String combo, Consumer<Component> action) {
        Objects.requireNonNull(action, "action");
        if (combo == null || combo.isBlank()) {
            return null;
        }
        String canonical = CorestraHotkeys.normalize(combo);
        return new GlobalHotkey(event -> {
            if (event.getID() != KeyEvent.KEY_PRESSED || !matches(canonical, event.getModifiersEx(), event.getKeyCode())) {
                return false;
            }
            KeyboardFocusManager focus = KeyboardFocusManager.getCurrentKeyboardFocusManager();
            Component owner = focus.getFocusOwner();
            Window window = focus.getActiveWindow();
            Component anchor = owner != null ? owner : window;
            SwingUtilities.invokeLater(() -> action.accept(anchor));
            return true;
        });
    }

    /** Whether a key press (extended modifiers + key code) is exactly {@code combo}. */
    static boolean matches(String combo, int modifiersEx, int keyCode) {
        String[] parts = combo.split("\\+");
        int wanted = 0;
        for (int i = 0; i < parts.length - 1; i++) {
            wanted |= switch (parts[i]) {
                case "Ctrl" -> InputEvent.CTRL_DOWN_MASK;
                case "Alt" -> InputEvent.ALT_DOWN_MASK;
                case "Shift" -> InputEvent.SHIFT_DOWN_MASK;
                default -> InputEvent.META_DOWN_MASK; // Meta, Cmd
            };
        }
        int relevant = InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK
                | InputEvent.META_DOWN_MASK;
        if ((modifiersEx & relevant) != wanted) {
            return false;
        }
        String key = parts[parts.length - 1].toUpperCase(Locale.ROOT);
        int expected = key.length() == 1 ? KeyEvent.getExtendedKeyCodeForChar(key.charAt(0))
                : KeyEvent.VK_F1 + Integer.parseInt(key.substring(1)) - 1;
        // F13-F24 are not contiguous with F1-F12 in AWT.
        if (key.length() > 1 && Integer.parseInt(key.substring(1)) > 12) {
            expected = KeyEvent.VK_F13 + Integer.parseInt(key.substring(1)) - 13;
        }
        return keyCode == expected;
    }

    @Override
    public void close() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(dispatcher);
    }
}
