package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthFallbackPolicy;
import dev.nquangit.corestra.auth.AuthKeepAliveConfig;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.auth.AuthRetryPolicy;
import dev.nquangit.corestra.auth.AuthState;
import dev.nquangit.corestra.auth.TotpReuse;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.evaluate.EvaluationProfile;
import dev.nquangit.corestra.access.flow.AccessFlowTarget;
import dev.nquangit.corestra.access.flow.FlowTargetRunMode;
import dev.nquangit.corestra.access.id.AccessIdGenerator;
import dev.nquangit.corestra.access.persistence.AccessWorkspaceDocument;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.AccessRequestTemplateRenderer;
import dev.nquangit.corestra.access.template.AccessScopedVariableStoreFactory;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.variable.TemplateRenderer;
import dev.nquangit.corestra.variable.VariableResolver;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.http.transform.Totp;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccessUiControllerDuplicateTest {
    private final List<AccessWorkspaceDocument> persisted = new ArrayList<>();
    private final InMemoryAccessRepository repository =
            new InMemoryAccessRepository(AccessWorkspaceDocument.empty(), persisted::add);
    private final AccessUiController controller = controller(repository);

    @Test
    void authProfileDuplicateKeepsCredentialsDropsProviderTokensAndStartsDisabled() {
        AuthState state = new AuthState(Map.of("accessToken", "t"), Map.of("X-A", "1"), Map.of("S", "c"), 5L, 7L);
        AuthProfile source = new AuthProfile("auth-a", "Alice", "user", "prov-1",
                Map.of("username", "alice", "otp", "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP"), state, true)
                .withTotpReuse(TotpReuse.WAIT_FOR_FRESH);
        repository.saveAuthProfile(source);
        repository.saveAuthProfile(AuthProfile.manual("auth-b", "Bob", ""));

        AuthProfile copy = controller.duplicateAuthProfile("auth-a", false);
        AuthProfile second = controller.duplicateAuthProfile("auth-a", false);

        assertNotEquals(source.id(), copy.id());
        assertNotEquals(copy.id(), second.id());
        assertEquals("Alice (copy)", copy.name());
        assertEquals("Alice (copy 2)", second.name());
        assertEquals(new AuthProfile(copy.id(), copy.name(), "user", "prov-1", source.credentials(),
                AuthState.empty(), false, TotpReuse.WAIT_FOR_FRESH), copy);
        assertEquals(List.of("auth-a", second.id(), copy.id(), "auth-b"),
                controller.authProfiles().stream().map(AuthProfile::id).toList());
        assertEquals(source, repository.authProfile("auth-a").orElseThrow());
        assertFalse(persisted.isEmpty());
    }

    @Test
    void authProfileBlankTemplateKeepsKeysProviderAndRoleButClearsSecretsAndRuntimeState() throws Exception {
        LinkedHashMap<String, String> credentials = new LinkedHashMap<>();
        credentials.put("username", "alice");
        credentials.put("password", "s3cret");
        credentials.put("otp", "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP");
        repository.saveAuthProfile(new AuthProfile("auth-a", "Alice", "user", "prov-1", credentials,
                new AuthState(Map.of("accessToken", "t"), Map.of(), Map.of(), 5L, 7L), true,
                TotpReuse.ALLOW_REUSE));

        AuthProfile copy = controller.duplicateAuthProfile("auth-a", true);

        assertEquals("Alice (copy)", copy.name());
        assertEquals("user", copy.role());
        assertEquals("prov-1", copy.providerId());
        assertEquals(Map.of("username", "", "password", "", "otp", Totp.EMPTY_URI), copy.credentials());
        assertEquals(AuthState.empty(), copy.state());
        assertEquals(TotpReuse.ALLOW_REUSE, copy.totpReuse());
        assertFalse(copy.enabled(), "blank actors stay out of matrix generation until filled in");
        // The blank copy round-trips through the editor form model and saves unchanged.
        AuthProfile resaved = controller.saveAuthProfile(copy.id(), AuthProfileFormModel.from(copy));
        assertEquals(copy.credentials(), resaved.credentials());
        assertEquals(TotpReuse.ALLOW_REUSE, resaved.totpReuse());
        SwingUtilities.invokeAndWait(() -> {
            var form = new AuthProfilesPanel.AuthProfileFormPanel(List.of(), AuthProfileFormModel.from(resaved), List.of());
            assertEquals("", form.totpCredentials.secretAt(0));
            assertEquals(copy.credentials(), controller.saveAuthProfile(copy.id(), form.toModel()).credentials());
        });
    }

    @Test
    void manualAuthProfileBlankTemplateKeepsHeaderCookieAndVariableNames() {
        repository.saveAuthProfile(new AuthProfile("auth-m", "Manual", "", AuthProfile.MANUAL_PROVIDER_ID, Map.of(),
                new AuthState(Map.of("token", "t"), Map.of("Authorization", "Bearer t"), Map.of("SID", "x"), 9L, 9L),
                true));

        AuthProfile copy = controller.duplicateAuthProfile("auth-m", true);

        assertEquals(Map.of("token", ""), copy.state().variables());
        assertEquals(Map.of("Authorization", ""), copy.state().headers());
        assertEquals(Map.of("SID", ""), copy.state().cookies());
        assertEquals(0L, copy.state().expiresAtEpochMillis());
        assertEquals(0L, copy.state().lastUpdatedAtEpochMillis());
    }

    @Test
    void dataProfileDuplicateKeepsOrClearsValuesAndOwner() {
        repository.saveDataProfile(new DataProfile("data-a", "Alice data", "auth-a",
                Map.of("accountId", "123", "cardId", "9"), true));

        DataProfile full = controller.duplicateDataProfile("data-a", false);
        DataProfile blank = controller.duplicateDataProfile("data-a", true);

        assertEquals(new DataProfile(full.id(), "Alice data (copy)", "auth-a",
                Map.of("accountId", "123", "cardId", "9"), true), full);
        assertEquals(new DataProfile(blank.id(), "Alice data (copy 2)", "",
                Map.of("accountId", "", "cardId", ""), false), blank);
        assertEquals(List.of("data-a", blank.id(), full.id()),
                controller.dataProfiles().stream().map(DataProfile::id).toList());
    }

    @Test
    void providerEvaluationTemplateAndFlowTargetDuplicatesPreserveEveryOtherField() {
        var liveResend = new dev.nquangit.corestra.auth.LiveResendPolicy(List.of("GET", "POST"), "");
        AuthProvider provider = new AuthProvider("prov-1", "SSO", "desc", true, "login", "refresh", "validate",
                List.of(), List.of(), List.of(), AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY,
                600L, AuthKeepAliveConfig.disabled()).withLiveResend(liveResend);
        repository.saveAuthProvider(provider);
        AuthProvider providerCopy = controller.duplicateAuthProvider("prov-1");
        assertNotEquals("prov-1", providerCopy.id());
        assertEquals(new AuthProvider(providerCopy.id(), "SSO (copy)", "desc", true, "login", "refresh", "validate",
                List.of(), List.of(), List.of(), AuthFallbackPolicy.MANUAL_ONLY, AuthRetryPolicy.NO_RETRY,
                600L, AuthKeepAliveConfig.disabled()).withLiveResend(liveResend), providerCopy);

        EvaluationProfile evaluation = new EvaluationProfile("eval-1", "Strict", false, List.of(), List.of(),
                List.of(), List.of());
        repository.saveEvaluationProfile(evaluation);
        EvaluationProfile evalCopy = controller.duplicateEvaluationProfile("eval-1");
        assertEquals(new EvaluationProfile(evalCopy.id(), "Strict (copy)", false, List.of(), List.of(), List.of(),
                List.of()), evalCopy);
        assertNotEquals("eval-1", evalCopy.id());

        AccessRequestTemplate template = controller.saveManualTemplate("Get order",
                new StoredRequestTemplate("GET", "https", "app.test", 443, "/api/orders/{{data.orderId}}",
                        List.of("Accept: */*"), ""),
                OperationMetadata.unknown());
        AccessRequestTemplate templateCopy = controller.duplicateTemplate(template.id());
        assertEquals(new AccessRequestTemplate(templateCopy.id(), "Get order (copy)", template.baseRequest(),
                template.placeholders(), template.operationMetadata(), template.sourceFlowId(),
                template.sourceStepId(), template.sourceRequestHash(), template.enabled()), templateCopy);
        assertNotEquals(template.id(), templateCopy.id());

        FlowDefinition flow = new FlowDefinition("flow-1", "Checkout", "", true, List.of(step("step-1")),
                FlowRuleSet.empty(), AggregationPlan.disabled(), FlowTriggerConfig.none());
        AccessFlowTarget target = new AccessFlowTarget("ft-1", "Target", flow, "flow-1", "Checkout", "hash",
                "step-1", FlowTargetRunMode.FULL_FLOW_EVALUATE_STEP, true, List.of());
        repository.saveFlowTarget(target);
        AccessFlowTarget targetCopy = controller.duplicateFlowTarget("ft-1");
        assertEquals(new AccessFlowTarget(targetCopy.id(), "Target (copy)", flow, "flow-1", "Checkout", "hash",
                "step-1", FlowTargetRunMode.FULL_FLOW_EVALUATE_STEP, true, List.of()), targetCopy);
        assertNotEquals("ft-1", targetCopy.id());
    }

    @Test
    void duplicatingUnknownRecordIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> controller.duplicateAuthProfile("missing", true));
        assertThrows(IllegalArgumentException.class, () -> controller.duplicateDataProfile("missing", false));
    }

    private static FlowStep step(String id) {
        return new FlowStep(id, id, true, "", new StoredRequestTemplate("GET", "https", "example.test", 443, "/",
                List.of(), ""), List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
    }

    @Test
    void createdListenerFiresForNewActorsButNotForEditsOrStateUpdates() {
        List<String> created = new ArrayList<>();
        controller.setAuthProfileCreatedListener(profile -> {
            created.add(profile.name());
            throw new IllegalStateException("listener failures must not fail the save");
        });
        AuthProfile alice = controller.saveAuthProfile("",
                new AuthProfileFormModel("Alice", "", true, Map.of(), Map.of(), Map.of()));
        controller.saveAuthProfile(alice.id(),
                new AuthProfileFormModel("Alice", "admin", true, Map.of(), Map.of(), Map.of()));
        controller.clearAuthProfileState(alice.id());
        controller.duplicateAuthProfile(alice.id(), true);
        AuthProfile bob = controller.saveCredentialValue("", "Bob", "", "", "credentials.username", "bob");
        controller.saveCredentialValue(bob.id(), "", "", "", "credentials.password", "x");

        assertEquals(List.of("Alice", "Alice (copy)", "Bob"), created);
    }

    @Test
    void deletedListenerRunsOnlyWhenAnAuthProfileIsRemoved() {
        AccessUiController controller = controller(new InMemoryAccessRepository());
        List<String> deleted = new ArrayList<>();
        controller.setAuthProfileDeletedListener(id -> {
            deleted.add(id);
            throw new IllegalStateException("listener failures must not fail the delete");
        });
        AuthProfile alice = controller.saveAuthProfile("",
                new AuthProfileFormModel("Alice", "", true, Map.of(), Map.of(), Map.of()));

        assertTrue(controller.deleteAuthProfile(alice.id()));
        assertFalse(controller.deleteAuthProfile(alice.id()));

        assertEquals(List.of(alice.id()), deleted);
    }


    @Test
    void graphQlBatchSplitAndAliasVariantsAddTemplatesAfterTheSource() {
        AccessRequestTemplate batch = controller.saveManualTemplate("Batch", new StoredRequestTemplate("POST", "https", "app.test", 443,
                "/graphql", List.of("Content-Type: application/json"),
                "[{\"query\":\"query Me { me { id } }\"},{\"query\":\"mutation Del($id: ID!) { deleteUser(id: $id) }\",\"variables\":{\"id\":{{data.userId}}}}]"),
                OperationMetadata.unknown());
        AccessRequestTemplate last = controller.saveManualTemplate("Last", new StoredRequestTemplate("GET", "https", "app.test", 443,
                "/x", List.of(), ""), OperationMetadata.unknown());
        List<AccessRequestTemplate> parts = controller.splitGraphQlBatch(batch.id());
        assertEquals(List.of("Batch · query Me", "Batch · mutation Del"), parts.stream().map(AccessRequestTemplate::name).toList());
        assertEquals(List.of("Batch", "Batch · query Me", "Batch · mutation Del", "Last"),
                controller.templates().stream().map(AccessRequestTemplate::name).toList());
        assertTrue(parts.get(1).placeholders().stream().anyMatch(p -> p.toString().contains("userId")), parts.get(1).placeholders().toString());
        assertEquals(dev.nquangit.corestra.access.template.OperationType.STATE_CHANGING, parts.get(1).operationMetadata().operationType());
        assertThrows(IllegalArgumentException.class, () -> controller.splitGraphQlBatch(last.id()));

        AccessRequestTemplate variants = controller.addGraphQlAliasVariants(parts.get(1).id(), 0, "id", List.of("7", "8"));
        assertEquals("Batch · mutation Del · 2 aliases of deleteUser", variants.name());
        assertTrue(variants.baseRequest().body().contains("v2: deleteUser(id: 8)"), variants.baseRequest().body());
    }
    private static AccessUiController controller(InMemoryAccessRepository repository) {
        AtomicInteger ids = new AtomicInteger();
        AccessIdGenerator idGenerator = prefix -> prefix + "-" + ids.incrementAndGet();
        return new AccessUiController(
                repository,
                idGenerator,
                new AccessRequestTemplateRenderer(new TemplateRenderer(new VariableResolver(key -> Optional.empty()))),
                new AccessScopedVariableStoreFactory());
    }
}
