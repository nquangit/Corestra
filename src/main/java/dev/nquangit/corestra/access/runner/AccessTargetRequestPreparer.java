package dev.nquangit.corestra.access.runner;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.access.template.RenderedAccessRequest;
import dev.nquangit.corestra.variable.DefaultRuntimeValueProvider;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.variable.ScopedVariableStore;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.flow.StoredRequestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Renders an access target request and applies configured/manual auth without sending HTTP.
 */
public final class AccessTargetRequestPreparer {
    private final AccessRequestTemplateRenderer templateRenderer;
    private final AccessScopedVariableStoreFactory storeFactory;
    private final ManualAuthApplier manualAuthApplier;
    private final AuthProviderRequestApplier providerAuthApplier;
    private final StoredRequestHttpRequestAdapter requestAdapter;

    /**
     * Creates a target request preparer.
     *
     * @param templateRenderer access template renderer
     * @param storeFactory scoped variable store factory
     * @param manualAuthApplier manual auth applier
     * @param requestAdapter raw request adapter
     */
    public AccessTargetRequestPreparer(
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            ManualAuthApplier manualAuthApplier,
            StoredRequestHttpRequestAdapter requestAdapter) {
        this(
                templateRenderer,
                storeFactory,
                manualAuthApplier,
                new AuthProviderRequestApplier(
                        new TemplateRenderer(new VariableResolver(new DefaultRuntimeValueProvider()))),
                requestAdapter);
    }

    AccessTargetRequestPreparer(
            AccessRequestTemplateRenderer templateRenderer,
            AccessScopedVariableStoreFactory storeFactory,
            ManualAuthApplier manualAuthApplier,
            AuthProviderRequestApplier providerAuthApplier,
            StoredRequestHttpRequestAdapter requestAdapter) {
        this.templateRenderer = Objects.requireNonNull(templateRenderer, "templateRenderer");
        this.storeFactory = Objects.requireNonNull(storeFactory, "storeFactory");
        this.manualAuthApplier = Objects.requireNonNull(manualAuthApplier, "manualAuthApplier");
        this.providerAuthApplier = Objects.requireNonNull(providerAuthApplier, "providerAuthApplier");
        this.requestAdapter = Objects.requireNonNull(requestAdapter, "requestAdapter");
    }

    /**
     * Prepares one target request for later synchronized sending.
     *
     * @param template access request template
     * @param authProfile target auth profile
     * @param authProvider target auth provider, or null for manual auth
     * @param dataProfile target data profile, or null
     * @param env environment variables
     * @param scenario scenario variables
     * @param legacy legacy variables
     * @param mode render mode
     * @param baseWarnings existing warnings to carry forward
     * @return prepared request
     */
    public PreparedAccessRequest prepare(
            AccessRequestTemplate template,
            AuthProfile authProfile,
            AuthProvider authProvider,
            DataProfile dataProfile,
            Map<String, String> env,
            Map<String, String> scenario,
            Map<String, String> legacy,
            RenderMode mode,
            List<String> baseWarnings) {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(authProfile, "authProfile");
        RenderMode renderMode = Objects.requireNonNullElse(mode, RenderMode.STRICT);
        ScopedVariableStore store = storeFactory.from(env, authProfile.state(), dataProfile, scenario, legacy);
        RenderedAccessRequest rendered = templateRenderer.render(
                scrubbed(template, dev.nquangit.corestra.auth.runtime.AuthInjectionRuleRenderer.identityScrubber(authProfile,
                        isManual(authProfile) && !authProfile.anonymous() ? null : authProvider)),
                store,
                renderMode);
        List<String> renderWarnings = warnings(baseWarnings, rendered.warnings());
        if (!rendered.success()) {
            return PreparedAccessRequest.invalid(
                    "Unresolved variables: " + unresolvedSummary(rendered),
                    renderWarnings);
        }

        List<String> preparedWarnings = new ArrayList<>(renderWarnings);
        StoredRequestTemplate request = authorize(rendered.renderedRequest(), authProfile, authProvider, store,
                renderMode, preparedWarnings);
        return PreparedAccessRequest.success(request, requestAdapter.rawRequest(request), preparedWarnings);
    }

    /**
     * Applies an actor's identity to an already rendered request: the provider's injection rules (configured actors),
     * the actor's own auth state, then AWS SigV4 signing. Shared by target, post-check and teardown requests.
     *
     * @param request rendered request
     * @param authProfile actor
     * @param authProvider actor's provider, or null
     * @param store variables for rule values
     * @param mode render mode
     * @param warnings receives rule warnings
     * @return the request as the actor sends it
     */
    public StoredRequestTemplate authorize(
            StoredRequestTemplate request,
            AuthProfile authProfile,
            AuthProvider authProvider,
            ScopedVariableStore store,
            RenderMode mode,
            List<String> warnings) {
        RenderMode renderMode = Objects.requireNonNullElse(mode, RenderMode.STRICT);
        if (authProvider != null && !isManual(authProfile)) {
            AuthProviderApplicationResult providerResult = providerAuthApplier.apply(
                    request,
                    authProvider,
                    store,
                    renderMode);
            request = providerResult.request();
            warnings.addAll(providerResult.warnings());
        }
        AuthState authState = authProfile.state();
        request = manualAuthApplier.apply(request, authState, store, renderMode);
        AuthProviderApplicationResult signed = providerAuthApplier.sign(
                request, isManual(authProfile) ? null : authProvider, authProfile);
        warnings.addAll(signed.warnings());
        return signed.request();
    }

    private static String unresolvedSummary(RenderedAccessRequest rendered) {
        return rendered.issues().stream()
                .map(issue -> issue.location() + " " + issue.unresolvedVariable().placeholder()
                        + " " + issue.unresolvedVariable().errorType())
                .collect(Collectors.joining("; "));
    }

    @SafeVarargs
    private static List<String> warnings(List<String>... groups) {
        ArrayList<String> values = new ArrayList<>();
        for (List<String> group : groups) {
            if (group != null) {
                values.addAll(group);
            }
        }
        return List.copyOf(values);
    }

    /** {@code template} whose base request no longer carries captured identity (the same instance when nothing was removed). */
    private static AccessRequestTemplate scrubbed(AccessRequestTemplate template,
                                                  dev.nquangit.corestra.http.inject.IdentityScrubber scrubber) {
        dev.nquangit.corestra.flow.StoredRequestTemplate scrubbed = scrubber.scrub(template.baseRequest());
        if (scrubbed == template.baseRequest()) return template;
        return new AccessRequestTemplate(template.id(), template.name(), scrubbed, template.placeholders(),
                template.operationMetadata(), template.sourceFlowId(), template.sourceStepId(),
                template.sourceRequestHash(), template.enabled());
    }

    private static boolean isManual(AuthProfile authProfile) {
        return authProfile.manualAuth(); // manual and Anonymous profiles never log in
    }
}
