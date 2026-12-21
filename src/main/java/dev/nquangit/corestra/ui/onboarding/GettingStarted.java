package dev.nquangit.corestra.ui.onboarding;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * The "Getting started" recipes: three short paths through Corestra, each step a place to jump to and a check that
 * ticks it from the project's own state (never stored). Pure; the panel and bootstrap supply {@link Progress} and the
 * navigation.
 */
public final class GettingStarted {
    private GettingStarted() {
    }

    /** Where a step's "Go" button leads. */
    public enum Target { FLOWISE, AUTH_PROVIDERS, AUTH_PROFILES, SESSION_HANDLER, ACCESS_TEMPLATES, ACCESS_MATRIX, ACCESS_RESULTS }

    /** What the project already holds; each answer ticks one step. Read on the EDT. */
    public interface Progress {
        boolean flowCaptured();

        boolean rulesAdded();

        boolean flowRun();

        boolean providerWithLogin();

        boolean actorProfile();

        boolean liveSession();

        boolean twoActors();

        boolean accessTargets();

        boolean matrixRows();

        boolean results();

        /** Nothing done anywhere yet: a first run. */
        default boolean empty() {
            return !flowCaptured() && !actorProfile() && !providerWithLogin() && !accessTargets();
        }
    }

    /** One step: what to do, where, and whether the project shows it done. */
    public record Step(String label, String hint, Target target, BooleanSupplier done) {
        public Step {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(done, "done");
            hint = hint == null ? "" : hint;
        }
    }

    /** One recipe: a title, what it achieves, its steps in order. */
    public record Recipe(String title, String summary, List<Step> steps) {
        public Recipe {
            steps = List.copyOf(steps);
        }

        public long doneCount() {
            return steps.stream().filter(step -> step.done().getAsBoolean()).count();
        }
    }

    /** The three recipes, ticked from {@code progress}. */
    public static List<Recipe> recipes(Progress progress) {
        Objects.requireNonNull(progress, "progress");
        return List.of(
                new Recipe("Capture a multi-step flow", "Replay a sequence where later requests reuse values from earlier ones.",
                        List.of(
                                new Step("Send requests to Flowise", "Select requests in Proxy history or Repeater, right-click"
                                        + " › Extensions › Corestra › Add to Flowise flow (Ctrl+Alt+F).", Target.FLOWISE, progress::flowCaptured),
                                new Step("Add extract and inject rules", "Flowise › flow tab menu › Analyze & apply rules…, or"
                                        + " right-click the Extract / Inject lists of a step.", Target.FLOWISE, progress::rulesAdded),
                                new Step("Run the flow", "Flowise toolbar › Run flow; the step rows show each status.",
                                        Target.FLOWISE, progress::flowRun))),
                new Recipe("Live re-login for an actor", "Keep one user's session fresh on everything you send through Burp.",
                        List.of(
                                new Step("Auth Provider with a login flow", "Authentication › Auth Providers › +: pick the Flowise"
                                        + " flow that logs in and where the token goes.", Target.AUTH_PROVIDERS, progress::providerWithLogin),
                                new Step("Auth Profile with credentials", "Authentication › Auth Profiles › +: the user's"
                                        + " credentials for that provider.", Target.AUTH_PROFILES, progress::actorProfile),
                                new Step("Enable its Session profile", "Session Handler: enable the profile linked to the Auth"
                                        + " Profile; live traffic then gets its session, and a 401 re-logs in.",
                                        Target.SESSION_HANDLER, progress::liveSession))),
                new Recipe("Access-control matrix", "Send the same requests as several users and compare what each may see.",
                        List.of(
                                new Step("Two actors", "Authentication › Auth Profiles: one profile per user or role.",
                                        Target.AUTH_PROFILES, progress::twoActors),
                                new Step("Request templates", "Right-click requests › Extensions › Corestra › Add to Access"
                                        + " Templates, or Access Testing › Templates.", Target.ACCESS_TEMPLATES, progress::accessTargets),
                                new Step("Generate the matrix", "Access Testing › Matrix › Generate Matrix…: one row per"
                                        + " request and actor.", Target.ACCESS_MATRIX, progress::matrixRows),
                                new Step("Run and read the results", "Access Testing › Matrix › run, then Results.",
                                        Target.ACCESS_RESULTS, progress::results))));
    }
}
