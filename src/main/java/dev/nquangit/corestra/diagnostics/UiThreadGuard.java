package dev.nquangit.corestra.diagnostics;

import javax.swing.SwingUtilities;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every place that hands a request to the network asks this first: a send on the UI thread freezes Burp until the answer
 * arrives. For the user it is logged as an ERROR once per caller and the send goes on (a slow feature beats a broken one);
 * under Surefire ({@link #STRICT_PROPERTY}, set in {@code pom.xml}) it fails the test.
 */
public final class UiThreadGuard {
    static final String STRICT_PROPERTY = "corestra.strictUiThread";
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    private UiThreadGuard() { }

    /** @param what what is about to happen, e.g. "HTTP request sent" */
    public static void check(String what) {
        check(what, Boolean.getBoolean(STRICT_PROPERTY));
    }

    static void check(String what, boolean strict) {
        if (!SwingUtilities.isEventDispatchThread()) return;
        List<StackTraceElement> stack = List.of(new Throwable().getStackTrace());
        // The oldest Corestra frame of this event is the listener that has to move its work to a background thread.
        String caller = UiWatchdog.label(UiWatchdog.corestraFrames(stack).getLast());
        String message = what + " on the UI thread · " + caller;
        // An Error, so that no "send failed" handling on the way up hides it.
        if (strict) throw new AssertionError(message);
        if (REPORTED.add(message)) CorestraLog.error(CorestraLog.Area.EXTENSION, "Burp UI", message,
                "Burp's window does not react until the answer arrives. The request was sent anyway; this caller is logged once.\n\n"
                        + String.join("\n", stack.stream().map(frame -> "at " + frame).toList()));
    }
}
