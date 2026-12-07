package dev.nquangit.corestra.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Consumer;

/**
 * Startup update check: one GET to the GitHub "latest release" API, off the EDT, never retried.
 * Uses the JDK client (not Montoya) so Corestra's own live-traffic handlers never see it.
 */
public final class UpdateChecker {
    public static final String LATEST_RELEASE_API = "https://api.github.com/repos/nquangit/Corestra/releases/latest";
    public static final String RELEASES_PAGE = "https://github.com/nquangit/Corestra/releases/latest";
    /** Burp user-preference key (global, not per project); absent = disabled. */
    public static final String ENABLED_PREFERENCE = "corestra.updateCheck.enabled";

    /** A release newer than the running build. */
    public record Update(String current, String latest, String url) { }

    private UpdateChecker() { }

    /** Version baked in at build time from {@code pom.xml}; {@code "dev"} when run from an IDE without filtering. */
    public static String currentVersion() {
        try (InputStream in = UpdateChecker.class.getResourceAsStream("/dev/nquangit/corestra/version.properties")) {
            if (in == null) return "dev";
            Properties props = new Properties();
            props.load(in);
            String v = props.getProperty("version", "dev").trim();
            return v.isEmpty() || v.startsWith("${") ? "dev" : v;
        } catch (Exception e) {
            return "dev";
        }
    }

    /** Starts the single background check; {@code onUpdate} runs on the worker thread only when a newer release exists. */
    public static void checkAsync(Consumer<Update> onUpdate, Consumer<String> onError) {
        String current = currentVersion();
        Thread worker = new Thread(() -> {
            try {
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(5))
                        .followRedirects(HttpClient.Redirect.NORMAL)
                        .build();
                HttpRequest request = HttpRequest.newBuilder(URI.create(LATEST_RELEASE_API))
                        .timeout(Duration.ofSeconds(10))
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "Corestra-update-check")
                        .GET().build();
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) {
                    // 404 = no published release yet; not worth reporting.
                    if (response.statusCode() != 404) onError.accept("Update check: HTTP " + response.statusCode());
                    return;
                }
                JsonNode json = new ObjectMapper().readTree(response.body());
                String tag = json.path("tag_name").asText("");
                String url = json.path("html_url").asText(RELEASES_PAGE);
                if (isNewer(tag, current)) onUpdate.accept(new Update(current, stripV(tag), url));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                onError.accept("Update check failed: " + e.getMessage());
            }
        }, "corestra-update-check");
        worker.setDaemon(true);
        worker.start();
    }

    /** True when {@code latest} has a higher MAJOR.MINOR.PATCH than {@code current}; qualifiers like -SNAPSHOT are ignored. */
    public static boolean isNewer(String latest, String current) {
        Optional<int[]> l = parse(latest);
        Optional<int[]> c = parse(current);
        if (l.isEmpty() || c.isEmpty()) return false;
        for (int i = 0; i < 3; i++) {
            if (l.get()[i] != c.get()[i]) return l.get()[i] > c.get()[i];
        }
        return false;
    }

    private static Optional<int[]> parse(String version) {
        if (version == null) return Optional.empty();
        String core = stripV(version.trim()).split("-", 2)[0];
        String[] parts = core.split("\\.");
        if (parts.length != 3) return Optional.empty();
        try {
            return Optional.of(new int[] {
                    Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2])});
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static String stripV(String v) {
        return v.startsWith("v") || v.startsWith("V") ? v.substring(1) : v;
    }
}
