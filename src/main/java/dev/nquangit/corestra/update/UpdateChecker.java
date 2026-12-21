package dev.nquangit.corestra.update;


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
 * Startup update check: one HEAD to the GitHub latest-release page, off the EDT, never retried.
 * Uses the JDK client (not Montoya) so Corestra's own live-traffic handlers never see it.
 */
public final class UpdateChecker {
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

    /** A local build ({@code dev} or a {@code -SNAPSHOT} version): never offered a release. */
    public static boolean isDevBuild(String version) {
        return version == null || version.equals("dev") || version.toUpperCase(java.util.Locale.ROOT).contains("SNAPSHOT");
    }

    /**
     * Starts the single background check; {@code onUpdate} runs on the worker thread only when a newer release exists.
     * Dev/SNAPSHOT builds are skipped (no request): their version is not a release, so every release looked newer.
     */
    public static void checkAsync(Consumer<Update> onUpdate, Consumer<String> onError) {
        String current = currentVersion();
        if (isDevBuild(current)) return;
        Thread worker = new Thread(() -> {
            try {
                // HEAD on the web page, not api.github.com: the API allows only 60 unauthenticated calls/hour per IP
                // (shared VPN/office IPs hit 403). The page answers 302 -> .../releases/tag/vX.Y.Z.
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(5))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
                HttpRequest request = HttpRequest.newBuilder(URI.create(RELEASES_PAGE))
                        .timeout(Duration.ofSeconds(10))
                        .header("User-Agent", "Corestra-update-check")
                        .method("HEAD", HttpRequest.BodyPublishers.noBody()).build();
                HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
                Optional<String> tag = response.headers().firstValue("Location").flatMap(UpdateChecker::tagFromLocation);
                if (tag.isEmpty()) {
                    onError.accept("Update check: no release found (HTTP " + response.statusCode() + ")");
                    return;
                }
                String url = RELEASES_PAGE.replace("/latest", "/tag/" + tag.get());
                if (isNewer(tag.get(), current)) onUpdate.accept(new Update(current, stripV(tag.get()), url));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                onError.accept("Update check failed: " + e.getMessage());
            }
        }, "corestra-update-check");
        worker.setDaemon(true);
        worker.start();
    }

    /** Tag from a {@code .../releases/tag/<tag>} redirect target; empty for anything else. */
    static Optional<String> tagFromLocation(String location) {
        if (location == null) return Optional.empty();
        int at = location.indexOf("/releases/tag/");
        if (at < 0) return Optional.empty();
        String tag = location.substring(at + "/releases/tag/".length()).split("[?#/]", 2)[0];
        return tag.isBlank() ? Optional.empty() : Optional.of(tag);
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
