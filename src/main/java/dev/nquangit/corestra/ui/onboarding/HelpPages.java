package dev.nquangit.corestra.ui.onboarding;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.ui.component.Toast;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Desktop;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The GitHub wiki pages behind "Help: …" palette commands. Jar users have no repository, so in-product help points
 * here, never at {@code guides/*.md}. Pages open in the desktop browser; without one the link is copied.
 */
public final class HelpPages {
    public static final String WIKI = "https://github.com/nquangit/Corestra/wiki";

    /** Topic (palette label after "Help: ") → wiki page name, in palette order. */
    public static final Map<String, String> TOPICS = topics();

    private HelpPages() {
    }

    private static Map<String, String> topics() {
        Map<String, String> topics = new LinkedHashMap<>();
        topics.put("Getting started", "Getting-Started");
        topics.put("Flowise flows and steps", "Flowise-Flows-and-Steps");
        topics.put("Extract and inject rules", "Flowise-Extract-and-Inject");
        topics.put("Manual Testing", "Manual-Testing");
        topics.put("Authentication", "Authentication");
        topics.put("Session Handler", "Session-Handler");
        topics.put("Access Testing", "Access-Testing-Overview");
        topics.put("Watch", "Watch");
        topics.put("Global Retry", "Global-Retry");
        topics.put("Log", "Log");
        topics.put("Hotkeys and settings", "Project-Settings-and-Hotkeys");
        topics.put("FAQ", "FAQ");
        topics.put("Troubleshooting", "Troubleshooting");
        return java.util.Collections.unmodifiableMap(topics);
    }

    /** The wiki URL of {@code page} (a page name such as {@code Global-Retry}). */
    public static String url(String page) {
        return WIKI + "/" + page;
    }

    /** Opens {@code url} in the desktop browser off the EDT; without one (or when it fails) copies it and says so. */
    public static void open(Component anchor, String url) {
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            copy(anchor, url);
            return;
        }
        Thread worker = new Thread(() -> {
            try {
                Desktop.getDesktop().browse(URI.create(url));
            } catch (Exception exception) {
                CorestraLog.warn(CorestraLog.Area.EXTENSION, "Help", "Could not open the browser", CorestraLog.describe(exception));
                SwingUtilities.invokeLater(() -> copy(anchor, url));
            }
        }, "corestra-help-browse");
        worker.setDaemon(true);
        worker.start();
    }

    private static void copy(Component anchor, String url) {
        try {
            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(url), null);
            Toast.info(anchor, "No browser available: link copied (" + url + ")");
        } catch (RuntimeException busy) { // headless or clipboard busy
            Toast.info(anchor, "Open " + url);
        }
    }
}
