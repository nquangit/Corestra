package dev.nquangit.corestra.actions;

import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.event.InputEvent;

/** Describes every configurable Corestra hotkey. */
public enum HotkeyAction {
    ADD_TO_FLOW("addToFlow", "Add to Flowise flow…", "Burp-wide", Kind.BURP, "Ctrl+Alt+F"),
    SEND_TO_MANUAL("sendToManual", "Send to Manual Testing flow…", "Burp-wide", Kind.BURP, "Ctrl+Alt+J"),
    SESSION_HEADER("sessionHeader", "Add session header (editor)", "Burp-wide", Kind.BURP, "Ctrl+Alt+H"),
    SELECT_SESSION("selectSession", "Select session (editor)", "Burp-wide", Kind.BURP, "Ctrl+Alt+S"),
    INSERT_VARIABLE("insertVariable", "Insert session variable (editor)", "Burp-wide", Kind.BURP, "Ctrl+Alt+V"),
    COPY_CREDENTIAL("totpCodes", "Copy credential / TOTP (any Burp window)", "Burp-wide", Kind.GLOBAL, "Ctrl+Alt+O"),
    MANUAL_RUN_SELECTED("manual.runSelected", "Run selected request", "Manual Testing", Kind.LOCAL, "Ctrl+Enter"),
    MANUAL_RUN_FROM("manual.runFrom", "Run from selected to end", "Manual Testing", Kind.LOCAL, "Ctrl+Shift+Enter"),
    MANUAL_RUN_ALL("manual.runAll", "Run all requests", "Manual Testing", Kind.LOCAL, "Ctrl+Alt+Enter"),
    MANUAL_RUN_TO_HERE("manual.runToHere", "Run up to selected", "Manual Testing", Kind.LOCAL, "Ctrl+Alt+Shift+Enter"),
    MANUAL_RENDER("manual.render", "Render selected without sending", "Manual Testing", Kind.LOCAL, "Ctrl+Alt+R"),
    MANUAL_CANCEL("manual.cancel", "Stop the run", "Manual Testing", Kind.LOCAL, "Ctrl+Alt+X"),
    MANUAL_CYCLE_VIEW("manual.cycleView", "Cycle editor layout", "Manual Testing", Kind.LOCAL, "Ctrl+Alt+L"),
    MANUAL_BREAKPOINT("manual.toggleBreakpoint", "Toggle breakpoint", "Manual Testing", Kind.LOCAL, "F9"),
    MANUAL_PREVIOUS_LANE("manual.previousLane", "Previous actor lane", "Manual Testing", Kind.LOCAL, "Ctrl+Alt+Left"),
    MANUAL_NEXT_LANE("manual.nextLane", "Next actor lane", "Manual Testing", Kind.LOCAL, "Ctrl+Alt+Right"),
    MANUAL_SAVE("manual.save", "Save manual flow", "Manual Testing", Kind.LOCAL, "Ctrl+S"),
    MANUAL_QUICK_SWITCH("manual.quickSwitch", "Switch manual flow", "Manual Testing", Kind.LOCAL, "Ctrl+Alt+P"),
    COPY_RULES("rules.copy", "Copy rules", "Flowise rules", Kind.LOCAL, MenuShortcut.VALUE + "+Alt+C"),
    PASTE_RULES("rules.paste", "Paste rules", "Flowise rules", Kind.LOCAL, MenuShortcut.VALUE + "+V"),
    MOVE_UP("list.moveUp", "Move up", "Lists", Kind.LOCAL, "Alt+Up"),
    MOVE_DOWN("list.moveDown", "Move down", "Lists", Kind.LOCAL, "Alt+Down"),
    FILTER_LIST("list.filter", "Go to the filter of the list", "Lists", Kind.LOCAL, MenuShortcut.VALUE + "+F"),
    UNDO_REMOVE("list.undo", "Undo the last removal", "Lists", Kind.LOCAL, MenuShortcut.VALUE + "+Z"),
    TOGGLE_DETAILS("workspace.toggleDetails", "Collapse / restore detail tabs", "Flowise & Manual Testing", Kind.LOCAL, "Ctrl+Alt+D"),
    FLOWISE_RUN_STEP("flowise.runStep", "Run the selected step", "Flowise", Kind.LOCAL, "Ctrl+Enter"),
    FLOWISE_STOP("flowise.stop", "Stop the run", "Flowise", Kind.LOCAL, "Ctrl+Alt+X"),
    FLOWISE_HIGHLIGHT("flowise.highlight", "Toggle the extract/inject Highlight view", "Flowise", Kind.LOCAL, "Ctrl+Alt+I"),
    COMMAND_PALETTE("palette.open", "Open command palette (go to / run)", "Corestra tab", Kind.LOCAL, "Ctrl+Alt+K"),
    WATCH_CHECK_NOW("watch.checkNow", "Check now (capture the probe and compare)", "Watch", Kind.LOCAL, "F5"),
    VIEW_WATCH("view.watch", "Show / hide the Watch view (rail)", "Corestra tab", Kind.LOCAL, "Ctrl+Alt+W"),
    VIEW_GLOBAL_RETRY("view.globalRetry", "Show / hide the Global Retry view (rail)", "Corestra tab", Kind.LOCAL, "Ctrl+Alt+G"),
    VIEW_LOG("view.log", "Show / hide the Log view (rail)", "Corestra tab", Kind.LOCAL, "Ctrl+Alt+N"),
    VIEW_SESSIONS("view.sessions", "Show / hide the Sessions view (rail)", "Corestra tab", Kind.LOCAL, "Ctrl+Alt+U"),
    DRAWER_STASH("drawer.stash", "Hide / bring back the side drawer (keeps its state)", "Corestra tab", Kind.LOCAL, "Ctrl+Alt+B"),
    DRAWER_SAVE("drawer.save", "Save the open drawer (Auth Provider / Profile, Global Retry, ...)", "Corestra tab", Kind.LOCAL, "Ctrl+S"),
    RULE_EDITOR_SAVE("flowise.ruleSave", "Save the open rule editor (extract/inject, If/Then)", "Flowise", Kind.LOCAL, "Ctrl+S");

    /** Hotkey registration scope. */
    public enum Kind { BURP, GLOBAL, LOCAL }

    private final String id;
    private final String label;
    private final String group;
    private final Kind kind;
    private final String defaultCombo;

    HotkeyAction(String id, String label, String group, Kind kind, String defaultCombo) {
        this.id = id;
        this.label = label;
        this.group = group;
        this.kind = kind;
        this.defaultCombo = defaultCombo;
    }

    /** Returns the stable preference identifier. */
    public String id() { return id; }

    /** Returns the user-facing action label. */
    public String label() { return label; }

    /** Returns the settings group label. */
    public String group() { return group; }

    /** Returns the registration scope. */
    public Kind kind() { return kind; }

    /** Returns the platform-aware default combo. */
    public String defaultCombo() { return defaultCombo; }

    private static final class MenuShortcut {
        private static final String VALUE = !GraphicsEnvironment.isHeadless()
                && Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx() == InputEvent.META_DOWN_MASK
                ? "Meta" : "Ctrl";
    }
}
