package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.ui.component.AwsSigV4Form;
import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import java.util.List;
import java.util.Arrays;
import java.util.Base64;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class RuleEditorDialogTest {
    private static final StoredRequestTemplate TEMPLATE = new StoredRequestTemplate(
            "GET", "https", "example.test", 443, "/", List.of(), "");

    @Test
    void interactiveFormRestoresPromptAndSavesEditedConfigurationWithoutVariablePicker() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var rule = new dev.nquangit.corestra.flow.rule.InjectRule("otp", "SMS OTP", true,
                    dev.nquangit.corestra.flow.rule.InjectRule.Target.REQUEST_FORM_FIELD, "otp",
                    dev.nquangit.corestra.flow.rule.InjectRule.ValueSourceType.INTERACTIVE, "", "",
                    dev.nquangit.corestra.flow.rule.InjectRule.WriteStrategy.OVERWRITE, List.of("trim"), null,
                    new dev.nquangit.corestra.interaction.InteractiveInputConfig("Enter SMS code", true, 60));
            var saved = new java.util.concurrent.atomic.AtomicReference<dev.nquangit.corestra.flow.rule.InjectRule>();
            var form = RuleEditorDialog.buildInjectForm(null, step("s", "OTP", true, List.of()), rule, null, saved::set);
            javax.swing.JTextField prompt = named(form, "interactivePrompt", javax.swing.JTextField.class);
            assertEquals("Enter SMS code", prompt.getText());
            assertTrue(prompt.isVisible());
            assertFalse(named(form, "injectVariableKey", javax.swing.JComboBox.class).isVisible());
            prompt.setText("Enter verification code");
            assertNull(named(form, "interactiveSecret", javax.swing.JCheckBox.class));
            named(form, "interactiveTimeout", javax.swing.JSpinner.class).setValue(120);
            button(form, "OK").doClick();
            assertEquals(new dev.nquangit.corestra.interaction.InteractiveInputConfig("Enter verification code", false, 120),
                    saved.get().interactiveInput());
            assertEquals(List.of("trim"), saved.get().transformChain());
            assertEquals("", saved.get().staticValue());
        });
    }

    @Test
    void sigV4TargetUsesTheDedicatedFormAndSavesAConfigBlock() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            String config = "accessKey={{credentials.awsAccessKey}}\n"
                    + "secretKey={{credentials.awsSecretKey}}\n"
                    + "region=us-east-1\nservice=s3\nsignedHeaders=all\npayload=unsigned\ncontentSha256=true";
            var rule = new InjectRule("sig", "Sign request", true,
                    InjectRule.Target.REQUEST_AWS_SIGV4, "", InjectRule.ValueSourceType.TEMPLATE, "", config,
                    InjectRule.WriteStrategy.OVERWRITE, List.of(), null, null);
            var saved = new java.util.concurrent.atomic.AtomicReference<InjectRule>();

            var form = RuleEditorDialog.buildInjectForm(null, step("s", "Signed", true, List.of()),
                    rule, null, saved::set);

            assertTrue(named(form, "awsSigV4Form", AwsSigV4Form.class).isVisible());
            assertFalse(named(form, "injectSelector", javax.swing.JTextField.class).isVisible());
            assertFalse(named(form, "injectSourceType", dev.nquangit.corestra.ui.component.SegmentedControl.class).isVisible());
            assertEquals("{{credentials.awsSecretKey}}",
                    named(form, "awsSecretKey", javax.swing.JTextField.class).getText());

            button(form, "OK").doClick();

            assertEquals(InjectRule.Target.REQUEST_AWS_SIGV4, saved.get().target());
            assertEquals(InjectRule.ValueSourceType.TEMPLATE, saved.get().valueSourceType());
            assertEquals(InjectRule.WriteStrategy.OVERWRITE, saved.get().writeStrategy());
            assertEquals("", saved.get().targetSelector());
            assertEquals("", saved.get().valueSourceKey());
            assertEquals(List.of(), saved.get().transformChain());
            assertEquals(config, saved.get().staticValue());
        });
    }

    private static <T extends java.awt.Component> T named(java.awt.Container parent, String name, Class<T> type) {
        for (java.awt.Component component : parent.getComponents()) {
            if (name.equals(component.getName()) && type.isInstance(component)) return type.cast(component);
            if (component instanceof java.awt.Container container) {
                T found = named(container, name, type); if (found != null) return found;
            }
        }
        return null;
    }

    private static javax.swing.JButton button(java.awt.Container parent, String text) {
        for (java.awt.Component component : parent.getComponents()) {
            if (component instanceof javax.swing.JButton value && value.getText().equals(text)) return value;
            if (component instanceof java.awt.Container container) {
                var found = button(container, text); if (found != null) return found;
            }
        }
        return null;
    }

    @Test
    void editorsOfferRawBodyWithoutTheLegacyPurposeSpecificExtractor() {
        var options = Arrays.stream(ExtractRule.ExtractorType.selectableValues()).map(Enum::name).toList();
        assertTrue(options.contains("BODY_RAW"));
        assertTrue(options.contains("BODY_TEXT"));
        assertFalse(options.contains("BODY_BASE64"));
    }

    @Test
    void binaryPreviewKeepsSavedResponseBytesAndMatchesRuntimeExtraction() {
        byte[] body = new byte[256];
        for (int i = 0; i < body.length; i++) body[i] = (byte) i;
        for (String separator : List.of("\r\n", "\n")) {
            byte[] head = ("HTTP/1.1 200 OK" + separator + "Content-Type: image/png"
                    + separator + separator).getBytes(StandardCharsets.US_ASCII);
            byte[] raw = Arrays.copyOf(head, head.length + body.length);
            System.arraycopy(body, 0, raw, head.length, body.length);
            FlowStep step = step("image", "Image", true, List.of())
                    .withLastResponseRaw(Base64.getEncoder().encodeToString(raw));
            ExtractRule rule = new ExtractRule("image", "Image", true, ExtractRule.SourceSide.RESPONSE,
                    ExtractRule.ExtractorType.BODY_RAW, "", "imageUrl", List.of("base64Encode", "prefix:data:image/png;base64,"));

            var result = RuleEditorDialog.testExtraction(step, rule);

            assertTrue(result.isSuccess(), result.failureReason());
            assertEquals("data:image/png;base64," + Base64.getEncoder().encodeToString(body), result.value());
            assertArrayEquals(body, Base64.getDecoder().decode(result.value().split(",", 2)[1]));
        }
    }

    @Test
    void previewReportsUnavailableResponseInsteadOfEncodingMalformedSavedData() {
        ExtractRule rule = new ExtractRule("image", "Image", true, ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.BODY_RAW, "", "imageUrl", List.of());
        for (String raw : List.of("", "!invalid-base64", Base64.getEncoder().encodeToString(
                "HTTP/1.1 200 OK".getBytes(StandardCharsets.US_ASCII)))) {
            var result = RuleEditorDialog.testExtraction(step("image", "Image", true, List.of()).withLastResponseRaw(raw), rule);
            assertFalse(result.isSuccess());
            assertEquals("No response message available", result.failureReason());
        }
    }

    @Test
    void injectionChoicesContainOnlyEnabledExtractorsFromEarlierEnabledSteps() {
        FlowStep first = step("first", "Login", true, List.of(
                extract("token-old", "Old token", true, "token"),
                extract("disabled", "Disabled", false, "ignored")));
        FlowStep skipped = step("skipped", "Disabled step", false, List.of(
                extract("skipped-token", "Skipped token", true, "ignoredStep")));
        FlowStep second = step("second", "Refresh", true, List.of(
                extract("token-new", "Fresh token", true, "token"),
                extract("csrf", "CSRF", true, "csrf")));
        FlowStep current = step("current", "Target", true, List.of(
                extract("current-value", "Current", true, "tooLate")));
        FlowStep later = step("later", "Later", true, List.of(
                extract("later-value", "Later", true, "future")));
        FlowDefinition flow = new FlowDefinition(
                "flow", "Flow", "", true, List.of(first, skipped, second, current, later),
                FlowRuleSet.empty(), AggregationPlan.disabled(), FlowTriggerConfig.none());

        List<RuleEditorDialog.ExtractedVariableOption> options =
                RuleEditorDialog.availableExtractedVariables(flow, current);

        assertEquals(List.of("token", "csrf"), options.stream().map(
                RuleEditorDialog.ExtractedVariableOption::key).toList());
        assertEquals("Refresh", options.get(0).stepName());
        assertEquals("Fresh token", options.get(0).ruleName());
        assertEquals(List.of(), RuleEditorDialog.availableExtractedVariables(
                flow, step("not-in-flow", "Stale", true, List.of())));
    }

    @Test
    void selectedVariableStoresTheKeyInsteadOfItsSourceDescription() {
        RuleEditorDialog.ExtractedVariableOption option =
                new RuleEditorDialog.ExtractedVariableOption("token", "Login", "Extract token");
        JComboBox<RuleEditorDialog.ExtractedVariableOption> combo = new JComboBox<>(
                new RuleEditorDialog.ExtractedVariableOption[]{option});
        combo.setEditable(true);
        combo.setSelectedItem(option);

        assertEquals("token", RuleEditorDialog.selectedVariableKey(combo));
        assertEquals("token  —  Login / Extract token", option.displayLabel());
    }

    /** Issue #168: in the ~420 px inline editor the transforms field kept 3 lines (GridBag used to fall back to minimum sizes). */
    @Test
    void transformsFieldKeepsItsLinesInANarrowInlinePage() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            FlowStep step = step("s", "Login", true, List.of());
            for (javax.swing.JPanel page : List.of(
                    RuleEditorDialog.buildInjectForm(null, step, null, null, rule -> { }, true),
                    RuleEditorDialog.buildExtractForm(step, null, java.util.Optional::empty, java.util.Optional::empty, rule -> { }, true))) {
                RuleEditorDialog.more(page, true); // transforms are folded under "More"
                page.setSize(420, 1200);
                for (int pass = 0; pass < 3; pass++) layoutTree(page);
                javax.swing.JTextArea transforms = transformsArea(page);
                java.awt.Component box = javax.swing.SwingUtilities.getAncestorOfClass(javax.swing.JScrollPane.class, transforms);
                int line = transforms.getFontMetrics(transforms.getFont()).getHeight();
                assertTrue(box.getHeight() >= 3 * line, "transforms box is " + box.getHeight() + " px high");
                assertTrue(box.getWidth() >= 150, "transforms box is " + box.getWidth() + " px wide");
                // The long target labels must not push the selector or the Enabled box off the right edge.
                for (String name : List.of("injectSelector", "extractSelector")) {
                    java.awt.Component field = named(page, name, java.awt.Component.class);
                    if (field == null || !field.isVisible()) continue;
                    java.awt.Rectangle r = javax.swing.SwingUtilities.convertRectangle(field.getParent(), field.getBounds(), page);
                    assertTrue(r.width >= 40, name + " is " + r.width + " px wide");
                    assertTrue(r.x + r.width <= 420, name + " ends at " + (r.x + r.width));
                }
            }
        });
    }

    @Test
    void theResultLineStartsNearTheChangeOfALongBodyLine() {
        String head = "POST / HTTP/1.1\r\nX-A: 1\r\n\r\n", start = "{\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\":1,\"user\":\"";
        assertEquals("…\":1,\"user\":\"{{u}}\"}",
                RuleEditorDialog.firstChange(head + start + "{{u}}\"}", head + start + "alice\"}"));
        assertEquals("X-A: 2", RuleEditorDialog.firstChange(head.replace("1\r\n\r", "2\r\n\r"), head));
        assertEquals("Removed: X-A: 1", RuleEditorDialog.firstChange("POST / HTTP/1.1\r\n\r\n", head));
        assertEquals("", RuleEditorDialog.firstChange(head, head));
    }

    private static void layoutTree(java.awt.Component component) {
        if (component instanceof java.awt.Container container) {
            container.doLayout();
            for (java.awt.Component child : container.getComponents()) layoutTree(child);
        }
    }

    private static javax.swing.JTextArea transformsArea(java.awt.Component root) {
        if (root instanceof javax.swing.JTextArea area && "One transform per line, applied top to bottom".equals(area.getToolTipText())) return area;
        if (root instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                javax.swing.JTextArea found = transformsArea(child);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static FlowStep step(
            String id,
            String name,
            boolean enabled,
            List<ExtractRule> extractRules) {
        return new FlowStep(
                id,
                name,
                enabled,
                "",
                TEMPLATE,
                extractRules,
                List.of(),
                List.of(),
                null);
    }

    private static ExtractRule extract(
            String id,
            String name,
            boolean enabled,
            String variable) {
        return new ExtractRule(
                id,
                name,
                enabled,
                ExtractRule.SourceSide.RESPONSE,
                ExtractRule.ExtractorType.HEADER,
                "X-Value",
                variable,
                List.of());
    }

    @Test
    void injectPreviewShowsTheStoredRequestAfterTheRuleAndSkipsSendTimeValues() {
        var withHeader = new FlowStep("p", "Preview", true, "", new StoredRequestTemplate("GET", "https", "example.test", 443,
                "/me", List.of("Host: example.test", "Accept: */*"), ""), List.of(), List.of(), List.of(), FlowStep.StepErrorStrategy.FAIL_FLOW);
        var bearer = new InjectRule("b", "Bearer", true, InjectRule.Target.REQUEST_HEADER, "Authorization",
                InjectRule.ValueSourceType.TEMPLATE, "", "Bearer {{auth.token}}", InjectRule.WriteStrategy.OVERWRITE);
        var preview = RuleEditorDialog.injectPreview(withHeader, bearer);
        assertTrue(preview.request().contains("Authorization: Bearer {{auth.token}}"), preview.request());
        assertTrue(preview.request().startsWith("GET /me HTTP/1.1"));
        assertTrue(preview.status().startsWith("Changed lines"), preview.status());
        var totp = new InjectRule("t", "OTP", true, InjectRule.Target.REQUEST_HEADER, "X-OTP",
                InjectRule.ValueSourceType.TEMPLATE, "", "{{totp:JBSWY3DPEHPK3PXP}}", InjectRule.WriteStrategy.OVERWRITE);
        assertTrue(RuleEditorDialog.injectPreview(withHeader, totp).status().contains("TOTP"));
        assertTrue(RuleEditorDialog.injectPreview(withHeader, null).status().startsWith("No preview"));
    }
}
