package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.StyledButton;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.interaction.InteractiveInputConfig;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.flow.rule.InjectRule;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.http.extract.ExtractionResult;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.extract.HttpMessageSnapshot;
import dev.nquangit.corestra.http.extract.JsonBodyExtractor;
import dev.nquangit.corestra.integration.HttpBodyBytes;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.http.extract.RegexSuggestionService;
import dev.nquangit.corestra.http.transform.ValueTransformService;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.AwsSigV4Form;
import dev.nquangit.corestra.ui.component.CollapsibleTabs;
import dev.nquangit.corestra.ui.component.JsonPathCompletion;
import dev.nquangit.corestra.ui.component.RegexField;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.intel.RawHttpMessages;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JComboBox;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Window;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A modal dialog for creating or editing an {@link ExtractRule} or {@link InjectRule}.
 *
 * <p>Use the static factory methods to open the dialog:
 * <ul>
 *   <li>{@link #openForExtract(Component, FlowWorkspaceController, FlowStep, ExtractRule, Consumer)}</li>
 *   <li>{@link #openForInject(Component, FlowWorkspaceController, FlowStep, InjectRule, Consumer)}</li>
 * </ul>
 *
 * <p>Flowise edits step rules on the inline {@link RuleEditorPage} instead (the same forms, built with {@code page = true});
 * this dialog remains for Manual Testing and Flow settings.</p>
 *
 * <p>When the user presses OK and the form is valid the supplied callback is invoked with the
 * constructed rule. When the user presses Cancel the dialog closes with no side effects.</p>
 */
public final class RuleEditorDialog extends JDialog {

    // -------------------------------------------------------------------------
    // Static factories
    // -------------------------------------------------------------------------

    /**
     * Opens a modal dialog for creating or editing an {@link ExtractRule}.
     *
     * @param parent     the parent component used to position the dialog
     * @param controller the workspace controller used to inspect the active flow
     * @param step       the step being edited
     * @param rule       an existing rule to edit, or {@code null} to create a new one
     * @param onSave     callback invoked with the saved rule when the user presses OK
     */
    public static void openForExtract(
            Component parent,
            FlowWorkspaceController controller,
            FlowStep step,
            ExtractRule rule,
            Consumer<ExtractRule> onSave) {
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(onSave, "onSave");

        Window window = findWindow(parent);
        RuleEditorDialog dialog = new RuleEditorDialog(window, "Extract Rule",
                buildExtractForm(step, rule, Optional.empty(), onSave));
        dialog.setVisible(true);
    }

    /** Opens an extract editor that can generate a regex from the response selection. */
    public static void openForExtract(
            Component parent,
            FlowWorkspaceController controller,
            FlowStep step,
            ExtractRule rule,
            Optional<dev.nquangit.corestra.http.extract.RegexSelection> selection,
            Consumer<ExtractRule> onSave) {
        openForExtract(parent, controller, step, rule, selection, Optional::empty, onSave);
    }

    /** Opens an extract editor whose previews prefer the currently displayed immutable response. */
    public static void openForExtract(Component parent, FlowWorkspaceController controller, FlowStep step,
                                      ExtractRule rule, Optional<dev.nquangit.corestra.http.extract.RegexSelection> selection,
                                      Supplier<Optional<HttpResponse>> response, Consumer<ExtractRule> onSave) {
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(onSave, "onSave");
        Window window = findWindow(parent);
        RuleEditorDialog dialog = new RuleEditorDialog(window, "Extract Rule",
                buildExtractForm(step, rule, Objects.requireNonNullElse(selection, Optional.empty()), response, onSave));
        dialog.setVisible(true);
    }

    /**
     * Opens a modal dialog for creating or editing an {@link InjectRule}.
     *
     * @param parent     the parent component used to position the dialog
     * @param controller the workspace controller (used to resolve parent window)
     * @param step       the step being edited
     * @param rule       an existing rule to edit, or {@code null} to create a new one
     * @param onSave     callback invoked with the saved rule when the user presses OK
     */
    public static void openForInject(
            Component parent,
            FlowWorkspaceController controller,
            FlowStep step,
            InjectRule rule,
            Consumer<InjectRule> onSave) {
        openForInject(parent, controller, step, rule, null, onSave);
    }

    /** Opens an inject editor enriched with Access Testing variable profiles. */
    public static void openForInject(
            Component parent,
            FlowWorkspaceController controller,
            FlowStep step,
            InjectRule rule,
            AccessUiController accessController,
            Consumer<InjectRule> onSave) {
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(controller, "controller");
        Objects.requireNonNull(onSave, "onSave");

        Window window = findWindow(parent);
        RuleEditorDialog dialog = new RuleEditorDialog(
                window,
                "Inject Rule",
                buildInjectForm(controller.activeFlow(), step, rule, accessController, onSave));
        dialog.setVisible(true);
    }

    // -------------------------------------------------------------------------
    // Constructor
    // -------------------------------------------------------------------------

    private RuleEditorDialog(Window owner, String title, JPanel formContent) {
        super(owner, title, ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(javax.swing.WindowConstants.DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout());
        add(formContent, BorderLayout.CENTER);
        pack();
        java.awt.Rectangle screen = getGraphicsConfiguration().getBounds();
        Insets screenInsets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(getGraphicsConfiguration());
        setSize(Math.min(getWidth(), Math.max(1, screen.width - screenInsets.left - screenInsets.right - 80)),
                Math.min(getHeight(), Math.max(1, screen.height - screenInsets.top - screenInsets.bottom - 80)));
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosed(java.awt.event.WindowEvent event) {
                if (formContent.getClientProperty("cancelExtractionPreview") instanceof Runnable cancel) cancel.run();
            }
        });
        setLocationRelativeTo(owner);
        setResizable(true);
        dev.nquangit.corestra.ui.component.FormDialogs.autoFit(this, "flowise.ruleEditor");
    }

    // -------------------------------------------------------------------------
    // Form builders
    // -------------------------------------------------------------------------

    static JPanel buildExtractForm(
            FlowStep step,
            ExtractRule existing,
            Optional<dev.nquangit.corestra.http.extract.RegexSelection> selection,
            Consumer<ExtractRule> onSave) {
        return buildExtractForm(step, existing, selection, Optional::empty, onSave);
    }

    static JPanel buildExtractForm(FlowStep step, ExtractRule existing,
                                   Optional<dev.nquangit.corestra.http.extract.RegexSelection> selection,
                                   Supplier<Optional<HttpResponse>> response, Consumer<ExtractRule> onSave) {
        Optional<dev.nquangit.corestra.http.extract.RegexSelection> fixed = Objects.requireNonNullElse(selection, Optional.empty());
        return buildExtractForm(step, existing, () -> fixed, response, onSave, false);
    }

    /**
     * Builds the extract form. {@code page} = the inline Flowise editor page: one column, no OK/Cancel bar (the page
     * clicks the hidden {@link #SAVE_BUTTON} button) and the editor selection is read when Suggest is clicked.
     */
    static JPanel buildExtractForm(FlowStep step, ExtractRule existing,
                                   Supplier<Optional<dev.nquangit.corestra.http.extract.RegexSelection>> selectionSource,
                                   Supplier<Optional<HttpResponse>> response, Consumer<ExtractRule> onSave, boolean page) {
        JTextField nameField = new JTextField(existing != null ? existing.name() : "New Extract Rule", 24);
        nameField.setName("ruleName");
        ResultLine resultLine = new ResultLine();
        JCheckBox enabledBox = new dev.nquangit.corestra.ui.component.SwitchBox("Enabled", existing == null || existing.enabled());
        SegmentedControl<ExtractRule.SourceSide> sourceSideCombo = new SegmentedControl<ExtractRule.SourceSide>()
                .addSegment(ExtractRule.SourceSide.RESPONSE, "Response", "Extract from the response")
                .addSegment(ExtractRule.SourceSide.REQUEST, "Request", "Extract from the request that was sent");
        sourceSideCombo.setName("extractSourceSide");
        JComboBox<ExtractRule.ExtractorType> extractorTypeCombo =
                EnumLabels.combo(ExtractRule.ExtractorType.selectableValues());
        // Regex selectors get live syntax checking; the plain field shares its document for every other type.
        RegexField regexSelector = new RegexField(24);
        JTextField selectorField = new JTextField(24);
        selectorField.setDocument(regexSelector.textField().getDocument());
        selectorField.setText(existing != null ? existing.sourceSelector() : "");
        selectorField.setName("extractSelector");
        java.awt.CardLayout selectorCards = new java.awt.CardLayout();
        JPanel selectorCard = new JPanel(selectorCards);
        selectorCard.add(selectorField, "plain");
        selectorCard.add(regexSelector, "regex");
        selectorField.setToolTipText("Dot path: data.token (no $); JSON Pointer: pointer:/data/token; JSONPath: $.data.token, $[..], $..token.");
        extractorTypeCombo.setName("extractType");
        WrappedText jsonHelp = new WrappedText("Dot path: data.token (no $). JSON Pointer: pointer:/data/token.\n"
                + "JSONPath query: $.data.token — starts with $; also supports $[...] and $..token.", 440);
        jsonHelp.setName("jsonSelectorHelp");
        JLabel jsonModeLabel = new JLabel("JSONPath results:");
        JComboBox<ExtractRule.JsonResultMode> jsonMode = EnumLabels.combo(ExtractRule.JsonResultMode.values());
        jsonMode.setName("jsonResultMode");
        jsonMode.setSelectedItem(existing == null ? ExtractRule.JsonResultMode.SINGLE : existing.jsonResultMode());
        jsonMode.setToolTipText("Require one match stops on ambiguity. First deliberately picks the first match. All returns a JSON array. Applies only to rooted JSONPath queries.");
        JTextField variableField = new JTextField(existing != null ? existing.targetVariableName() : "", 24);
        SegmentedControl<ExtractRule.RegexSource> regexSourceCombo = new SegmentedControl<ExtractRule.RegexSource>()
                .addSegment(ExtractRule.RegexSource.BODY, "Body", EnumLabels.label(ExtractRule.RegexSource.BODY))
                .addSegment(ExtractRule.RegexSource.HEADERS, "Headers", EnumLabels.label(ExtractRule.RegexSource.HEADERS))
                .addSegment(ExtractRule.RegexSource.FULL_MESSAGE, "Full", EnumLabels.label(ExtractRule.RegexSource.FULL_MESSAGE));
        regexSourceCombo.setName("extractRegexSource");
        JSpinner regexGroupSpinner = RuleEditorPage.keepsTyped(new JSpinner(new SpinnerNumberModel(
                explicitRegexGroup(existing), 0, 100, 1)));
        JTextArea transformsArea = new JTextArea(
                existing != null ? String.join("\n", existing.transformChain()) : "", 3, 24);
        transformsArea.setLineWrap(false);
        transformsArea.setToolTipText("One transform per line, applied top to bottom");
        JLabel regexSourceLabel = new JLabel("Regex input:");
        JLabel regexGroupLabel = new JLabel("Capture group:");
        JLabel regexHelpLabel = new JLabel("Java regex; first match. Group 0 = full match.");
        JButton testRegexButton = StyledButton.neutral("Test regex");
        JButton suggestRegexButton = StyledButton.neutral("Suggest from editor selection");
        boolean selectedAtOpen = selectionSource.get().isPresent();
        suggestRegexButton.setEnabled(page || selectedAtOpen);
        suggestRegexButton.setToolTipText(Tooltips.text(page || selectedAtOpen
                ? "Build and verify a regex from the text selected in the response editor (or the request editor when the response has no selection). Selections spanning headers and body use FULL_MESSAGE."
                : "Select a value in the request or response editor before opening this dialog"));
        JTextArea testResultLabel = new JTextArea("", 4, 36);
        testResultLabel.setName("extractionPreview");
        testResultLabel.setEditable(false); testResultLabel.setLineWrap(true); testResultLabel.setWrapStyleWord(true);
        JTextArea sampleArea = sampleArea("extractSample");
        JLabel sampleTitle = new JLabel("Last response");
        JComponent live = page ? resultLine : testResultLabel; // the live test runs while this is on screen
        AtomicInteger previewVersion = new AtomicInteger();
        AtomicReference<SwingWorker<ExtractionResult, Void>> previewWorker = new AtomicReference<>();
        // Live test: edits re-run the preview after a short pause, but only while the dialog is on screen.
        javax.swing.Timer liveTest = new javax.swing.Timer(450, null);
        liveTest.setRepeats(false);
        Runnable invalidatePreview = () -> {
            previewVersion.incrementAndGet(); testResultLabel.setText(""); resultLine.show("", UiPalette.Tone.MUTED);
            sampleArea.getHighlighter().removeAllHighlights();
            if (live.isShowing()) liveTest.restart();
        };
        JLabel errorLabel = new JLabel(" ");
        errorLabel.setName("extractRuleError");
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(errorLabel, () -> UiPalette.Tone.BAD.foreground());

        if (existing != null) {
            sourceSideCombo.setSelected(existing.sourceSide());
            extractorTypeCombo.setSelectedItem(existing.extractorType());
            regexSourceCombo.setSelected(existing.regexSource());
        }

        String initialSelector = displayRegexPattern(existing);
        if (existing != null && existing.extractorType() == ExtractRule.ExtractorType.REGEX) {
            selectorField.setText(initialSelector);
        }

        Runnable updateRegexFields = () -> {
            ExtractRule.ExtractorType type = (ExtractRule.ExtractorType) extractorTypeCombo.getSelectedItem();
            boolean regex = type == ExtractRule.ExtractorType.REGEX;
            boolean binary = type == ExtractRule.ExtractorType.BODY_RAW;
            boolean json = type == ExtractRule.ExtractorType.JSON_PATH;
            jsonHelp.setVisible(json); jsonModeLabel.setVisible(json); jsonMode.setVisible(json);
            jsonMode.setEnabled(json && JsonBodyExtractor.isJsonPath(selectorField.getText().strip()));
            selectorField.setEnabled(type != ExtractRule.ExtractorType.BODY_TEXT
                    && type != ExtractRule.ExtractorType.BODY_RAW && type != ExtractRule.ExtractorType.STATUS_CODE);
            selectorCards.show(selectorCard, regex ? "regex" : "plain");
            regexSourceLabel.setVisible(regex);
            regexSourceCombo.setVisible(regex);
            regexGroupLabel.setVisible(regex);
            regexGroupSpinner.setVisible(regex);
            regexHelpLabel.setText(binary
                    ? "Raw body bytes. Convert explicitly: base64Encode, hexEncode, or decodeText[:CHARSET]."
                    : "Java regex; first match. Group 0 = full match.");
            regexHelpLabel.setVisible(regex || binary);
            testRegexButton.setText(regex ? "Test regex" : json ? "Test / Preview JSON" : "Test extraction");
            testRegexButton.setToolTipText("Preview the displayed response or saved snapshot, and the stored request. No network request is sent.");
            suggestRegexButton.setVisible(regex);
            invalidatePreview.run();
        };
        extractorTypeCombo.addActionListener(event -> updateRegexFields.run());
        selectorField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { changed(); }
            @Override public void removeUpdate(DocumentEvent event) { changed(); }
            @Override public void changedUpdate(DocumentEvent event) { changed(); }
            private void changed() {
                jsonMode.setEnabled(extractorTypeCombo.getSelectedItem() == ExtractRule.ExtractorType.JSON_PATH
                        && JsonBodyExtractor.isJsonPath(selectorField.getText().strip()));
                invalidatePreview.run();
            }
        });
        enabledBox.addActionListener(event -> invalidatePreview.run());
        jsonMode.addActionListener(event -> invalidatePreview.run());
        regexSourceCombo.addChangeListener(value -> invalidatePreview.run());
        regexGroupSpinner.addChangeListener(event -> invalidatePreview.run());
        transformsArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { invalidatePreview.run(); }
            @Override public void removeUpdate(DocumentEvent event) { invalidatePreview.run(); }
            @Override public void changedUpdate(DocumentEvent event) { invalidatePreview.run(); }
        });

        JsonPathCompletion.install(selectorField, () -> {
            if (sourceSideCombo.getSelected() == ExtractRule.SourceSide.REQUEST) {
                return step.requestTemplate().body();
            }
            return response.get().map(HttpResponse::bodyToString).orElseGet(() ->
                    RawHttpMessages.responseFromBase64(step.lastResponseRaw())
                            .map(HttpMessageSnapshot::body).orElse(null));
        }, () -> extractorTypeCombo.getSelectedItem() == ExtractRule.ExtractorType.JSON_PATH
                ? JsonPathCompletion.Dialect.EXTRACT : null);

        JPanel form = page ? null : buildGridForm(new Object[][]{
                {"Name:", inline(nameField, enabledBox)},
                {"From:", inline(sourceSideCombo)},
                {"Type:", inline(extractorTypeCombo)},
                {regexSourceLabel, inline(regexSourceCombo)},
                {"Selector:", selectorCard},
                {"", jsonHelp},
                {jsonModeLabel, jsonMode},
                {regexGroupLabel, inline(regexGroupSpinner)},
                {"", regexHelpLabel},
                {"Save to:", variableField},
                {"Transforms:", new JScrollPane(transformsArea)},
                {"", ValueTransformHelp.controls(transformsArea)},
                {"", errorLabel}
        });
        updateRegexFields.run();

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        if (page) {
            suggestRegexButton.setText("Regex from selection");
            collapseBlank(errorLabel);
            wrapper.putClientProperty(ENABLED_BOX, enabledBox);
            JPanel basics = buildGridForm(new Object[][]{
                    {"From:", inline(sourceSideCombo, extractorTypeCombo)},
                    {"Selector:", selectorCard},
                    {regexSourceLabel, inline(regexSourceCombo, regexGroupLabel, regexGroupSpinner)},
                    {"Save to:", variableField},
                    {"Result:", resultLine.with(suggestRegexButton)},
                    {"", errorLabel}
            });
            JPanel more = buildGridForm(new Object[][]{
                    {"Name:", nameField},
                    {"", jsonHelp},
                    {jsonModeLabel, jsonMode},
                    {"", regexHelpLabel},
                    {"Transforms:", new JScrollPane(transformsArea)},
                    {"", ValueTransformHelp.controls(transformsArea)}
            });
            Runnable summary = compactPage(wrapper, basics, more,
                    livePane(inline(sampleTitle, testRegexButton), testResultLabel, sampleArea),
                    () -> moreSummary(nameField, transformsArea, jsonMode.isEnabled() && jsonMode.getSelectedItem() != ExtractRule.JsonResultMode.SINGLE
                            ? EnumLabels.label((ExtractRule.JsonResultMode) jsonMode.getSelectedItem()) : ""));
            for (JTextComponent field : List.of(nameField, transformsArea, selectorField)) field.getDocument().addDocumentListener(onDocumentChange(summary));
            jsonMode.addActionListener(event -> summary.run());
            extractorTypeCombo.addActionListener(event -> summary.run());
        } else {
            wrapper.add(twoColumns(form, livePane(inline(sampleTitle, testRegexButton, suggestRegexButton), testResultLabel, sampleArea)),
                    BorderLayout.CENTER);
        }
        wrapper.putClientProperty("cancelExtractionPreview", (Runnable) () -> {
            liveTest.stop();
            previewVersion.incrementAndGet();
            var worker = previewWorker.get(); if (worker != null) worker.cancel(true);
        });
        regexSelector.setSamples(() -> List.of(sampleArea.getText()));
        AtomicInteger sampleVersion = new AtomicInteger();
        Runnable loadSample = () -> {
            boolean request = sourceSideCombo.getSelected() == ExtractRule.SourceSide.REQUEST;
            sampleTitle.setText(request ? "Stored request" : "Last response");
            HttpResponse shown = request ? null : response.get().orElse(null); // read the editor on the EDT
            int version = sampleVersion.incrementAndGet();
            new SwingWorker<String, Void>() {
                @Override protected String doInBackground() {
                    return clip(request ? requestText(step) : shown != null ? shown.toString() : responseText(step.lastResponseRaw()));
                }

                @Override protected void done() {
                    if (version != sampleVersion.get() || isCancelled()) return;
                    try {
                        sampleArea.setText(get());
                        sampleArea.setCaretPosition(0);
                    } catch (Exception unreadable) {
                        sampleArea.setText("");
                    }
                }
            }.execute();
        };
        sourceSideCombo.addChangeListener(value -> { invalidatePreview.run(); if (live.isShowing()) loadSample.run(); });
        live.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && live.isShowing()) {
                loadSample.run();
                liveTest.restart();
            }
        });

        // A theme switch rebuilds the text area without its highlights.
        dev.nquangit.corestra.ui.component.ThemeChanges.onChange(live, () -> { if (live.isShowing()) liveTest.restart(); });
        liveTest.addActionListener(event -> { if (testRegexButton.isEnabled() && live.isShowing()) testRegexButton.doClick(); });

        JButton okButton = StyledButton.primary("OK");
        JButton cancelButton = StyledButton.neutral("Cancel");

        testRegexButton.addActionListener(event -> {
            try {
                ExtractRule candidate = createExtractRule(
                        existing,
                        nameField.getText(),
                        enabledBox.isSelected(),
                        sourceSideCombo.getSelected(),
                        (ExtractRule.ExtractorType) extractorTypeCombo.getSelectedItem(),
                        selectorField.getText(),
                        variableField.getText().isBlank() ? "preview" : variableField.getText(),
                        transformLines(transformsArea.getText()),
                        regexSourceCombo.getSelected(),
                        (Integer) regexGroupSpinner.getValue()).withJsonResultMode((ExtractRule.JsonResultMode) jsonMode.getSelectedItem());
                int version = previewVersion.incrementAndGet();
                HttpResponse previewResponse = response.get().orElse(null);
                Window previewWindow = javax.swing.SwingUtilities.getWindowAncestor(wrapper);
                testRegexButton.setEnabled(false); testResultLabel.setText("Testing the message snapshot… No request is sent.");
                SwingWorker<ExtractionResult, Void> worker = new SwingWorker<>() {
                    @Override protected ExtractionResult doInBackground() { return testExtraction(step, candidate, previewResponse); }
                    @Override protected void done() {
                        if (previewWindow != null && !previewWindow.isDisplayable()) return;
                        testRegexButton.setEnabled(true);
                        if (isCancelled() || version != previewVersion.get()) return;
                        try {
                            ExtractionResult result = get();
                            testResultLabel.setText(result.isSuccess()
                                    ? "Extracted (" + result.value().length() + " chars):\n" + result.value()
                                    : "Extraction failed: " + result.failureReason());
                            testResultLabel.setCaretPosition(0);
                            resultLine.show(result.isSuccess() ? result.value().isEmpty() ? "(empty value)" : result.value() : result.failureReason(),
                                    result.isSuccess() ? UiPalette.Tone.OK : UiPalette.Tone.BAD);
                            if (result.isSuccess()) highlight(sampleArea, result.value());
                        } catch (Exception failed) {
                            testResultLabel.setText("Could not preview extraction: " + failed.getClass().getSimpleName());
                            resultLine.show(testResultLabel.getText(), UiPalette.Tone.BAD);
                        }
                    }
                };
                previewWorker.set(worker); worker.execute();
            } catch (IllegalArgumentException exception) {
                testResultLabel.setText(selectorField.getText().isBlank()
                        ? "Enter a selector to test it on the stored message."
                        : "Not testable yet: " + exception.getMessage());
                resultLine.show(testResultLabel.getText(), UiPalette.Tone.MUTED);
            }
        });

        suggestRegexButton.addActionListener(event -> {
            Optional<dev.nquangit.corestra.http.extract.RegexSelection> selection = selectionSource.get();
            if (selection.isEmpty()) {
                testResultLabel.setText("Select a value in the request or response editor first.");
                resultLine.show(testResultLabel.getText(), UiPalette.Tone.WARN);
                return;
            }
            dev.nquangit.corestra.http.extract.RegexSelection selected = selection.get();
            RegexSuggestionService.SuggestionResult result = new RegexSuggestionService().suggest(
                    selected.snapshot(), selected.source(), selected.start(), selected.end());
            if (!result.success()) {
                testResultLabel.setText("Suggestion failed: " + result.failureReason());
                resultLine.show(testResultLabel.getText(), UiPalette.Tone.BAD);
                return;
            }
            RegexSuggestionService.Suggestion suggestion = result.suggestion();
            extractorTypeCombo.setSelectedItem(ExtractRule.ExtractorType.REGEX);
            sourceSideCombo.setSelected(selected.side());
            regexSourceCombo.setSelected(suggestion.source());
            regexGroupSpinner.setValue(suggestion.captureGroup());
            selectorField.setText(suggestion.regex());
            testResultLabel.setText("Suggested and verified: " + suggestion.matchCount()
                    + " match" + (suggestion.matchCount() == 1 ? "" : "es"));
        });

        okButton.addActionListener(e -> {
            String name = nameField.getText().strip();
            String selector = selectorField.getText().strip();
            String variable = variableField.getText().strip();

            if (name.isEmpty()) {
                errorLabel.setText("Name must not be empty.");
                openMore(wrapper);
                return;
            }
            if (variable.isEmpty()) {
                errorLabel.setText("Target variable must not be empty.");
                return;
            }

            ExtractRule.ExtractorType type = (ExtractRule.ExtractorType) extractorTypeCombo.getSelectedItem();
            boolean needsSelector = type == ExtractRule.ExtractorType.HEADER
                    || type == ExtractRule.ExtractorType.COOKIE
                    || type == ExtractRule.ExtractorType.JSON_PATH
                    || type == ExtractRule.ExtractorType.REGEX;
            if (needsSelector && selector.isEmpty()) {
                errorLabel.setText("Selector required for " + EnumLabels.label(type) + ".");
                return;
            }

            List<String> transforms = transformLines(transformsArea.getText());
            Optional<String> sendTimeOnly = ValueTransformService.sendTimeOnlyError(transforms);
            if (sendTimeOnly.isPresent()) { errorLabel.setText(sendTimeOnly.get()); openMore(wrapper); return; }
            if (type == ExtractRule.ExtractorType.JSON_PATH) {
                Optional<String> syntaxError = JsonBodyExtractor.validateSelector(selector);
                if (syntaxError.isPresent()) { errorLabel.setText(syntaxError.get()); return; }
            }
            ValueTransformService transformService = new ValueTransformService();
            Optional<String> typeError = type == ExtractRule.ExtractorType.BODY_RAW
                    ? transformService.validateBytesChain(transforms)
                    : transformService.validateTextChain(transforms);
            if (typeError.isPresent()) {
                errorLabel.setText(typeError.orElseThrow());
                openMore(wrapper);
                return;
            }

            if (type == ExtractRule.ExtractorType.REGEX) {
                try {
                    RuleEditorPage.typedNumber(regexGroupSpinner, "Capture group must be a whole number from 0 to 100.");
                } catch (IllegalArgumentException invalid) { errorLabel.setText(invalid.getMessage()); return; }
            }
            ExtractRule saved = createExtractRule(
                    existing,
                    name,
                    enabledBox.isSelected(),
                    sourceSideCombo.getSelected(),
                    type,
                    selector,
                    variable,
                    transforms,
                    regexSourceCombo.getSelected(),
                    (Integer) regexGroupSpinner.getValue()).withJsonResultMode((ExtractRule.JsonResultMode) jsonMode.getSelectedItem());
            onSave.accept(saved);
            if (!page) closeDialog(okButton);
        });

        return withButtons(wrapper, okButton, cancelButton, page);
    }

    static JPanel buildInjectForm(
            FlowDefinition flow,
            FlowStep step,
            InjectRule existing,
            AccessUiController accessController,
            Consumer<InjectRule> onSave) {
        return buildInjectForm(flow, step, existing, accessController, onSave, false);
    }

    /** Builds the inject form; {@code page} as in {@link #buildExtractForm(FlowStep, ExtractRule, Supplier, Supplier, Consumer, boolean)}. */
    static JPanel buildInjectForm(FlowDefinition flow, FlowStep step, InjectRule existing,
                                  AccessUiController accessController, Consumer<InjectRule> onSave, boolean page) {
        return buildInjectForm(flow, step, existing, accessController, onSave, page, null);
    }

    /**
     * Builds the inject form; {@code selectionSource} (null = none) adds "Regex from selection", which turns the
     * value selected in the request editor into a regex replacement rule that rewrites exactly that value.
     */
    static JPanel buildInjectForm(FlowDefinition flow, FlowStep step, InjectRule existing,
                                  AccessUiController accessController, Consumer<InjectRule> onSave, boolean page,
                                  Supplier<Optional<dev.nquangit.corestra.http.extract.RegexSelection>> selectionSource) {
        JTextField nameField = new JTextField(existing != null ? existing.name() : "New Inject Rule", 24);
        nameField.setName("ruleName");
        ResultLine resultLine = new ResultLine();
        JCheckBox enabledBox = new dev.nquangit.corestra.ui.component.SwitchBox("Enabled", existing == null || existing.enabled());
        JComboBox<InjectRule.Target> targetCombo = EnumLabels.combo(InjectRule.Target.editable());
        targetCombo.setName("injectTarget");
        JTextField selectorField = new JTextField(existing != null ? existing.targetSelector() : "", 24);
        selectorField.setName("injectSelector");
        JLabel selectorLabel = new JLabel("Selector:");
        selectorLabel.setLabelFor(selectorField);
        SegmentedControl<InjectRule.ValueSourceType> sourceTypeCombo = new SegmentedControl<InjectRule.ValueSourceType>()
                .addSegment(InjectRule.ValueSourceType.STATIC, "Static", EnumLabels.label(InjectRule.ValueSourceType.STATIC))
                .addSegment(InjectRule.ValueSourceType.VARIABLE, "Variable", EnumLabels.label(InjectRule.ValueSourceType.VARIABLE))
                .addSegment(InjectRule.ValueSourceType.TEMPLATE, "Template", EnumLabels.label(InjectRule.ValueSourceType.TEMPLATE))
                .addSegment(InjectRule.ValueSourceType.INTERACTIVE, "Ask", EnumLabels.label(InjectRule.ValueSourceType.INTERACTIVE));
        sourceTypeCombo.setSelected(InjectRule.ValueSourceType.VARIABLE);
        sourceTypeCombo.setName("injectSourceType");
        InjectionVariableCatalog variableCatalog = new InjectionVariableCatalog(accessController);
        List<InjectionVariableCatalog.VariableOption> variableOptions = variableCatalog.options(flow, step);
        JComboBox<InjectionVariableCatalog.VariableOption> sourceKeyCombo = new JComboBox<>(
                variableOptions.toArray(InjectionVariableCatalog.VariableOption[]::new));
        sourceKeyCombo.setName("injectVariableKey");
        sourceKeyCombo.setEditable(true);
        sourceKeyCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(
                    JList<?> list,
                    Object value,
                    int index,
                    boolean isSelected,
                    boolean cellHasFocus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(
                        list, value, index, isSelected, cellHasFocus);
                if (value instanceof InjectionVariableCatalog.VariableOption option) {
                    label.setText(option.displayLabel());
                }
                return label;
            }
        });
        sourceKeyCombo.setPrototypeDisplayValue(new InjectionVariableCatalog.VariableOption(
                "credentials.username", "Credentials", "Auth profile name", "", true));
        selectExistingVariable(sourceKeyCombo, existing == null ? "" : existing.valueSourceKey());
        JTextField staticValueField = new JTextField(existing != null ? existing.staticValue() : "", 24);
        staticValueField.setName("injectInlineValue");
        JButton insertVariableButton = StyledButton.neutral("Insert selected variable");
        String templateHelp = "Example: Bearer {{auth.refreshToken}} — placeholders use runtime values.";
        insertVariableButton.addActionListener(event -> {
            String key = selectedVariableKey(sourceKeyCombo);
            if (!key.isBlank() && key.chars().noneMatch(ch -> Character.isWhitespace(ch) || ch == '{' || ch == '}')) {
                staticValueField.replaceSelection("{{" + key + "}}");
                staticValueField.requestFocusInWindow();
            }
        });
        var inputConfig = existing != null && existing.interactiveInput() != null
                ? existing.interactiveInput() : InteractiveInputConfig.defaults();
        JTextField promptField = new JTextField(inputConfig.prompt(), 24);
        promptField.setName("interactivePrompt");
        JSpinner timeoutSpinner = RuleEditorPage.keepsTyped(new JSpinner(new SpinnerNumberModel(inputConfig.timeoutSeconds(), 1, 3600, 1)));
        timeoutSpinner.setName("interactiveTimeout");
        JPanel interactiveOptions = new JPanel(new BorderLayout(6, 0));
        JPanel timeoutOptions = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        timeoutOptions.add(new JLabel("Timeout (s):")); timeoutOptions.add(timeoutSpinner);
        interactiveOptions.add(timeoutOptions, BorderLayout.CENTER);
        JLabel promptLabel = new JLabel("Input prompt:");
        promptField.setToolTipText("Asked before this request; cancel or timeout stops execution. Transforms apply to the answer.");
        JTextArea transformsArea = new JTextArea(
                existing != null ? String.join("\n", existing.transformChain()) : "", 3, 24);
        transformsArea.setToolTipText("One transform per line, applied top to bottom");
        JScrollPane transformsScroll = new JScrollPane(transformsArea);
        JPanel transformControls = ValueTransformHelp.controls(transformsArea);
        SegmentedControl<InjectRule.WriteStrategy> strategyCombo = new SegmentedControl<InjectRule.WriteStrategy>()
                .addSegment(InjectRule.WriteStrategy.OVERWRITE, "Overwrite", EnumLabels.label(InjectRule.WriteStrategy.OVERWRITE))
                .addSegment(InjectRule.WriteStrategy.APPEND, "Append", EnumLabels.label(InjectRule.WriteStrategy.APPEND))
                .addSegment(InjectRule.WriteStrategy.SKIP_IF_PRESENT, "Skip if present", EnumLabels.label(InjectRule.WriteStrategy.SKIP_IF_PRESENT));
        JLabel sourceKeyLabel = new JLabel("Variable key:");
        JLabel staticValueLabel = new JLabel("Static value:");
        sourceKeyCombo.setToolTipText(Tooltips.text(variableOptions.isEmpty()
                ? "No known variables yet; enter a custom runtime key."
                : "Choose a known key or type a custom key. The flow stores the key, not a profile."));
        JLabel previewTitle = new JLabel("Preview:");
        WrappedText previewLabel = new WrappedText(" ", 420);
        JButton saveToProfileButton = StyledButton.neutral("Save value to profile…");
        saveToProfileButton.setToolTipText(
                "Save a credentials.* value to Authentication or a data.* value to Access Testing after confirmation");
        saveToProfileButton.setEnabled(false);
        JLabel errorLabel = new JLabel(" ");
        errorLabel.setName("injectValidationError");
        AwsSigV4Form sigV4Form = new AwsSigV4Form(existing != null
                && existing.target() == InjectRule.Target.REQUEST_AWS_SIGV4 ? existing.staticValue() : "");
        sigV4Form.setName("awsSigV4Form");
        JPanel previewRow = new JPanel(new BorderLayout(6, 0));
        previewRow.add(previewLabel, BorderLayout.CENTER);
        previewRow.add(saveToProfileButton, BorderLayout.EAST);
        JPanel staticValueRow = inline(staticValueField, insertVariableButton);
        JLabel interactiveOptionsSpacer = new JLabel();
        JLabel transformControlsSpacer = new JLabel();
        JLabel sigV4Spacer = new JLabel();
        interactiveOptionsSpacer.setVisible(false);
        transformControlsSpacer.setVisible(false);
        sigV4Spacer.setVisible(false);

        if (existing != null) {
            targetCombo.setSelectedItem(existing.target());
            sourceTypeCombo.setSelected(existing.valueSourceType());
            strategyCombo.setSelected(existing.writeStrategy());
        }

        Runnable updateSourceFields = () -> {
            // Signing and header removal take no value: hide every value field.
            boolean isAwsSigV4 = targetCombo.getSelectedItem() == InjectRule.Target.REQUEST_AWS_SIGV4
                    || targetCombo.getSelectedItem() == InjectRule.Target.REQUEST_REMOVE_HEADER;
            boolean isStatic = sourceTypeCombo.getSelected() == InjectRule.ValueSourceType.STATIC;
            boolean isTemplate = sourceTypeCombo.getSelected() == InjectRule.ValueSourceType.TEMPLATE;
            boolean isInteractive = sourceTypeCombo.getSelected() == InjectRule.ValueSourceType.INTERACTIVE;
            boolean showVariable = !isStatic && !isInteractive;
            promptLabel.setVisible(!isAwsSigV4 && isInteractive); promptField.setVisible(!isAwsSigV4 && isInteractive);
            interactiveOptions.setVisible(!isAwsSigV4 && isInteractive);
            sourceKeyLabel.setText(isTemplate ? "Variable to insert:" : "Variable key:");
            sourceKeyLabel.setVisible(!isAwsSigV4 && showVariable);
            sourceKeyCombo.setVisible(!isAwsSigV4 && showVariable);
            previewTitle.setVisible(!isAwsSigV4 && showVariable);
            previewLabel.setVisible(!isAwsSigV4 && showVariable);
            previewRow.setVisible(!isAwsSigV4 && showVariable);
            saveToProfileButton.setVisible(!isAwsSigV4 && showVariable && accessController != null);
            staticValueLabel.setText(isTemplate ? "Value template:" : "Static value:");
            staticValueLabel.setVisible(!isAwsSigV4 && (isStatic || isTemplate));
            staticValueField.setVisible(!isAwsSigV4 && (isStatic || isTemplate));
            staticValueRow.setVisible(!isAwsSigV4 && (isStatic || isTemplate));
            insertVariableButton.setVisible(!isAwsSigV4 && isTemplate);
            staticValueField.setToolTipText(Tooltips.text(isTemplate ? templateHelp : null));
        };
        sourceTypeCombo.addChangeListener(value -> updateSourceFields.run());
        updateSourceFields.run();

        JsonPathCompletion.install(selectorField, () -> step.requestTemplate().body(),
                () -> targetCombo.getSelectedItem() == InjectRule.Target.REQUEST_JSON_PATH
                        ? JsonPathCompletion.Dialect.INJECT : null);

        JLabel valueSourceLabel = new JLabel("Value source:");
        JLabel writeLabel = new JLabel("Write:");
        JPanel valueSourceRow = inline(sourceTypeCombo);
        JPanel writeRow = inline(strategyCombo);
        JLabel transformsLabel = new JLabel("Transforms:");
        JButton suggestRegexButton = StyledButton.neutral("Regex from selection");
        suggestRegexButton.setName("injectSuggestRegex");
        suggestRegexButton.setToolTipText(Tooltips.text("Select the value to replace in the request editor, then click: the rule "
                + "becomes a regex replacement whose match is exactly that value (body, or full request for a start line/header)."));
        JLabel suggestStatus = new JLabel(" ");
        suggestStatus.setName("injectSuggestStatus");
        JPanel suggestRow = new JPanel(new BorderLayout(0, 2)); // status on its own line: the page column is narrow
        suggestRow.add(inline(suggestRegexButton), BorderLayout.NORTH);
        suggestRow.add(suggestStatus, BorderLayout.CENTER);
        JLabel suggestSpacer = new JLabel("");
        suggestRow.setVisible(selectionSource != null);
        suggestRegexButton.addActionListener(event -> {
            Optional<dev.nquangit.corestra.http.extract.RegexSelection> selection = selectionSource.get();
            InjectRegexSuggestion suggestion = suggestInjectRegex(selection.orElse(null),
                    (InjectRule.Target) targetCombo.getSelectedItem());
            suggestStatus.setText(suggestion.message());
            suggestStatus.setToolTipText(Tooltips.text(suggestion.message()));
            if (suggestion.target() == null) return;
            targetCombo.setSelectedItem(suggestion.target());
            selectorField.setText(suggestion.regex());
        });
        JPanel form = page ? null : buildGridForm(new Object[][]{
                {"Name:", inline(nameField, enabledBox)},
                {"Target:", inline(targetCombo, selectorLabel, selectorField)},
                {suggestSpacer, suggestRow},
                {valueSourceLabel, valueSourceRow},
                {writeLabel, writeRow},
                {sourceKeyLabel, sourceKeyCombo},
                {previewTitle, previewRow},
                {promptLabel, promptField},
                {interactiveOptionsSpacer, interactiveOptions},
                {staticValueLabel, staticValueRow},
                {transformsLabel, transformsScroll},
                {transformControlsSpacer, transformControls},
                {sigV4Spacer, sigV4Form},
                {"", errorLabel}
        });

        Runnable updateTargetFields = () -> {
            boolean isAwsSigV4 = targetCombo.getSelectedItem() == InjectRule.Target.REQUEST_AWS_SIGV4;
            boolean noValue = isAwsSigV4 || targetCombo.getSelectedItem() == InjectRule.Target.REQUEST_REMOVE_HEADER;
            selectorLabel.setVisible(!isAwsSigV4);
            selectorField.setVisible(!isAwsSigV4);
            valueSourceLabel.setVisible(!noValue);
            sourceTypeCombo.setVisible(!noValue);
            writeLabel.setVisible(!noValue);
            strategyCombo.setVisible(!noValue);
            writeRow.setVisible(!noValue);
            valueSourceRow.setVisible(!noValue);
            transformsLabel.setVisible(!noValue);
            transformsScroll.setVisible(!noValue);
            transformControls.setVisible(!noValue);
            sigV4Form.setVisible(isAwsSigV4);
            suggestRow.setVisible(selectionSource != null && !noValue);
            suggestRegexButton.setVisible(selectionSource != null && !noValue);
            updateSourceFields.run();
        };
        targetCombo.addActionListener(event -> updateTargetFields.run());
        updateTargetFields.run();

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        JTextArea injectSample = sampleArea("injectPreview");
        JTextArea injectStatus = new JTextArea("", 3, 36);
        injectStatus.setName("injectPreviewStatus");
        injectStatus.setEditable(false); injectStatus.setLineWrap(true); injectStatus.setWrapStyleWord(true);
        JComponent live = page ? resultLine : injectSample; // the preview runs while this is on screen
        JComponent preview = livePane(new JLabel("Stored request after this rule"), injectStatus, injectSample);
        if (page) {
            collapseBlank(errorLabel);
            collapseBlank(suggestStatus);
            wrapper.putClientProperty(ENABLED_BOX, enabledBox);
            JPanel basics = buildGridForm(new Object[][]{
                    {"Target:", inline(targetCombo, selectorField)},
                    {valueSourceLabel, valueSourceRow},
                    {staticValueLabel, staticValueRow}, // before the key: in a template the key is only a helper
                    {sourceKeyLabel, sourceKeyCombo},
                    {promptLabel, promptField},
                    {interactiveOptionsSpacer, interactiveOptions},
                    {sigV4Spacer, sigV4Form},
                    {"Result:", resultLine.with(suggestRegexButton)},
                    {suggestSpacer, suggestStatus},
                    {"", errorLabel}
            });
            JPanel more = buildGridForm(new Object[][]{
                    {"Name:", nameField},
                    {writeLabel, writeRow},
                    {previewTitle, previewRow},
                    {transformsLabel, transformsScroll},
                    {transformControlsSpacer, transformControls}
            });
            Runnable summary = compactPage(wrapper, basics, more, preview, () -> !strategyCombo.isVisible() ? nameField.getText().strip()
                    : moreSummary(nameField, transformsArea, strategyCombo.getSelected() == InjectRule.WriteStrategy.OVERWRITE
                            ? "" : EnumLabels.label(strategyCombo.getSelected())));
            for (JTextComponent field : List.of(nameField, transformsArea)) field.getDocument().addDocumentListener(onDocumentChange(summary));
            strategyCombo.addChangeListener(value -> summary.run());
            targetCombo.addActionListener(event -> summary.run());
        } else {
            wrapper.add(twoColumns(form, preview), BorderLayout.CENTER);
        }
        AtomicInteger injectVersion = new AtomicInteger();
        javax.swing.Timer injectTimer = new javax.swing.Timer(450, null);
        injectTimer.setRepeats(false);
        injectTimer.addActionListener(event -> {
            if (step == null || !live.isShowing()) return;
            InjectRule candidate;
            try {
                InjectRule.Target target = (InjectRule.Target) targetCombo.getSelectedItem();
                InjectRule.ValueSourceType src = sourceTypeCombo.getSelected();
                boolean isVariable = src == InjectRule.ValueSourceType.VARIABLE;
                candidate = target == InjectRule.Target.REQUEST_AWS_SIGV4 || src == InjectRule.ValueSourceType.INTERACTIVE ? null
                        : new InjectRule("preview", "preview", true, target, selectorField.getText().strip(), src,
                        isVariable ? selectedVariableKey(sourceKeyCombo) : "", isVariable ? "" : staticValueField.getText(),
                        strategyCombo.getSelected(), transformLines(transformsArea.getText()), null, null);
            } catch (IllegalArgumentException invalid) {
                injectStatus.setText(selectorField.isVisible() && selectorField.getText().isBlank()
                        ? "Enter the target's name or path to preview the rule." : "Incomplete rule: " + invalid.getMessage());
                resultLine.show(injectStatus.getText(), UiPalette.Tone.MUTED);
                return;
            }
            int version = injectVersion.incrementAndGet();
            new SwingWorker<InjectPreview, Void>() {
                @Override protected InjectPreview doInBackground() { return injectPreview(step, candidate); }

                @Override protected void done() {
                    if (version != injectVersion.get() || isCancelled()) return;
                    try {
                        InjectPreview preview = get();
                        injectStatus.setText(preview.status());
                        injectSample.setText(preview.request());
                        injectSample.setCaretPosition(0);
                        markChangedLines(injectSample, requestText(step));
                        String changed = firstChange(preview.request(), clip(requestText(step)));
                        boolean applied = !preview.status().startsWith("Not applied");
                        resultLine.show(applied && !changed.isEmpty() ? changed : applied && candidate != null
                                        && preview.status().startsWith("Changed") ? "No visible change on the stored request" : preview.status(),
                                !applied ? UiPalette.Tone.BAD : changed.isEmpty() ? UiPalette.Tone.MUTED : UiPalette.Tone.OK);
                    } catch (Exception failed) {
                        injectStatus.setText("Could not preview: " + failed.getClass().getSimpleName());
                        resultLine.show(injectStatus.getText(), UiPalette.Tone.BAD);
                    }
                }
            }.execute();
        });
        Runnable schedulePreview = () -> { if (live.isShowing()) injectTimer.restart(); };
        dev.nquangit.corestra.ui.component.ThemeChanges.onChange(live, schedulePreview);
        targetCombo.addActionListener(event -> schedulePreview.run());
        sourceTypeCombo.addChangeListener(value -> schedulePreview.run());
        strategyCombo.addChangeListener(value -> schedulePreview.run());
        sourceKeyCombo.addActionListener(event -> schedulePreview.run());
        for (javax.swing.text.JTextComponent field : List.of(selectorField, staticValueField, transformsArea))
            field.getDocument().addDocumentListener(onDocumentChange(schedulePreview));
        live.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && live.isShowing()) injectTimer.restart();
            else if (!live.isShowing()) injectTimer.stop();
        });

        JButton okButton = StyledButton.primary("OK");
        JButton cancelButton = StyledButton.neutral("Cancel");

        Runnable updateVariablePreview = () -> {
            Object selected = sourceKeyCombo.getEditor().getItem();
            if (selected instanceof InjectionVariableCatalog.VariableOption option) {
                previewLabel.setText(option.displayPreview());
            } else {
                String key = selectedVariableKey(sourceKeyCombo);
                previewLabel.setText(key.isEmpty()
                        ? "Enter a variable key"
                        : contextHint(key));
            }
            String key = selectedVariableKey(sourceKeyCombo);
            saveToProfileButton.setEnabled(
                    key.startsWith("credentials.") || key.startsWith("data."));
        };
        sourceKeyCombo.addActionListener(event -> updateVariablePreview.run());
        if (sourceKeyCombo.getEditor().getEditorComponent() instanceof JTextField editor) {
            editor.getDocument().addDocumentListener(onDocumentChange(updateVariablePreview));
        }
        saveToProfileButton.addActionListener(event -> {
            String key = selectedVariableKey(sourceKeyCombo);
            try {
                saveVariableToProfile(wrapper, accessController, key);
                reloadVariableOptions(sourceKeyCombo, variableCatalog.options(flow, step), key);
            } catch (IllegalArgumentException | IllegalStateException exception) {
                MessageDialogs.showMessageDialog(wrapper, exception.getMessage(),
                        "Cannot save profile value", JOptionPane.ERROR_MESSAGE);
            }
        });
        updateVariablePreview.run();

        okButton.addActionListener(e -> {
            String name = nameField.getText().strip();
            if (name.isEmpty()) {
                errorLabel.setText("Name must not be empty.");
                openMore(wrapper);
                return;
            }

            InjectRule.Target target = (InjectRule.Target) targetCombo.getSelectedItem();
            String selector = selectorField.getText().strip();
            InjectRule.ValueSourceType srcType = sourceTypeCombo.getSelected();

            if (target == InjectRule.Target.REQUEST_AWS_SIGV4) {
                String sigV4Error = sigV4Form.validationError();
                if (sigV4Error != null) {
                    errorLabel.setText(sigV4Error);
                    return;
                }
                String id = existing != null ? existing.id() : UUID.randomUUID().toString();
                InjectRule saved = new InjectRule(id, name, enabledBox.isSelected(), target, "",
                        InjectRule.ValueSourceType.TEMPLATE, "", sigV4Form.configText(),
                        InjectRule.WriteStrategy.OVERWRITE, List.of(),
                        existing == null ? null : existing.ruleType(), null);
                onSave.accept(saved);
                if (!page) closeDialog(okButton);
                return;
            }

            if (target.usesTargetSelector() && selector.isEmpty()) {
                errorLabel.setText("Selector required for " + EnumLabels.label(target) + ".");
                return;
            }
            if (target == InjectRule.Target.REQUEST_REMOVE_HEADER) {
                onSave.accept(new InjectRule(existing != null ? existing.id() : UUID.randomUUID().toString(), name,
                        enabledBox.isSelected(), target, selector, InjectRule.ValueSourceType.STATIC, "", "",
                        InjectRule.WriteStrategy.OVERWRITE));
                if (!page) closeDialog(okButton);
                return;
            }

            boolean isVariable = srcType == InjectRule.ValueSourceType.VARIABLE;
            String sourceKey = isVariable ? selectedVariableKey(sourceKeyCombo) : "";
            String staticVal = isVariable || srcType == InjectRule.ValueSourceType.INTERACTIVE ? "" : staticValueField.getText();

            if (srcType == InjectRule.ValueSourceType.TEMPLATE && staticVal.isEmpty()) {
                String picked = selectedVariableKey(sourceKeyCombo);
                errorLabel.setText("The value template is empty" + (picked.isEmpty() ? ". Example: Bearer {{auth.token}}"
                        : ": press Insert selected variable to use {{" + picked + "}}"));
                return;
            }
            if (isVariable && sourceKey.isEmpty()) {
                errorLabel.setText("Variable key must not be empty.");
                return;
            }
            if (isVariable && sourceKey.chars().anyMatch(Character::isWhitespace)) {
                errorLabel.setText("Variable key must not contain whitespace.");
                return;
            }

            String id = existing != null ? existing.id() : UUID.randomUUID().toString();
            InjectRule saved;
            try {
                if (srcType == InjectRule.ValueSourceType.INTERACTIVE) {
                    RuleEditorPage.typedNumber(timeoutSpinner, "Timeout must be a whole number from 1 to 3600 seconds.");
                }
            } catch (IllegalArgumentException invalid) { errorLabel.setText(invalid.getMessage()); openMore(wrapper); return; }
            try {
                saved = new InjectRule(
                        id,
                        name,
                        enabledBox.isSelected(),
                        target,
                        selector,
                        srcType,
                        sourceKey,
                        staticVal,
                        strategyCombo.getSelected(),
                        transformLines(transformsArea.getText()),
                        existing == null ? null : existing.ruleType(),
                        srcType == InjectRule.ValueSourceType.INTERACTIVE
                                ? new InteractiveInputConfig(promptField.getText(),
                                        false, (Integer) timeoutSpinner.getValue()) : null);
            } catch (IllegalArgumentException exception) {
                errorLabel.setText(exception.getMessage());
                openMore(wrapper);
                return;
            }
            onSave.accept(saved);
            if (!page) closeDialog(okButton);
        });

        return withButtons(wrapper, okButton, cancelButton, page);
    }

    /** Client property of a page form: the hidden OK button that validates and calls {@code onSave}. */
    static final String SAVE_BUTTON = "corestra.ruleForm.save";
    /** Client property of a page form: the Enabled switch, shown in the page header. */
    static final String ENABLED_BOX = "corestra.ruleForm.enabled";
    /** Client property of a page form: a {@code Consumer<Boolean>} that opens or folds "More". */
    static final String MORE = "corestra.ruleForm.more";

    private static JPanel withButtons(JPanel wrapper, JButton okButton, JButton cancelButton, boolean page) {
        if (page) {
            wrapper.putClientProperty(SAVE_BUTTON, okButton);
            return wrapper;
        }
        cancelButton.addActionListener(e -> closeDialog(cancelButton));
        JPanel buttonBar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        buttonBar.add(okButton);
        buttonBar.add(cancelButton);
        wrapper.add(buttonBar, BorderLayout.SOUTH);
        return wrapper;
    }

    static List<ExtractedVariableOption> availableExtractedVariables(
            FlowDefinition flow,
            FlowStep currentStep) {
        if (flow == null || currentStep == null) {
            return List.of();
        }
        Map<String, ExtractedVariableOption> byKey = new LinkedHashMap<>();
        boolean currentStepFound = false;
        for (FlowStep candidate : flow.steps()) {
            if (candidate.id().equals(currentStep.id())) {
                currentStepFound = true;
                break;
            }
            if (!candidate.enabled()) {
                continue;
            }
            for (ExtractRule rule : candidate.extractRules()) {
                if (!rule.enabled()) {
                    continue;
                }
                ExtractedVariableOption option = new ExtractedVariableOption(
                        rule.targetVariableName(), candidate.name(), rule.name());
                // A later extractor with the same key is the value visible to this step.
                byKey.remove(option.key());
                byKey.put(option.key(), option);
            }
        }
        return currentStepFound ? List.copyOf(byKey.values()) : List.of();
    }

    private static void selectExistingVariable(
            JComboBox<InjectionVariableCatalog.VariableOption> combo,
            String existingKey) {
        if (existingKey == null || existingKey.isBlank()) {
            if (combo.getItemCount() > 0) {
                combo.setSelectedIndex(0);
            }
            return;
        }
        String normalized = existingKey.strip();
        for (int index = 0; index < combo.getItemCount(); index++) {
            InjectionVariableCatalog.VariableOption option = combo.getItemAt(index);
            if (option.key().equals(normalized)) {
                combo.setSelectedIndex(index);
                return;
            }
        }
        combo.getEditor().setItem(normalized);
    }

    static String selectedVariableKey(JComboBox<?> combo) {
        Object selected = combo.getEditor().getItem();
        if (selected instanceof InjectionVariableCatalog.VariableOption option) {
            return option.key();
        }
        if (selected instanceof ExtractedVariableOption option) {
            return option.key();
        }
        return selected == null ? "" : selected.toString().strip();
    }

    private static String contextHint(String key) {
        if (key.startsWith("credentials.") || key.startsWith("auth.")) {
            return "Resolved when this run has an Auth Profile.";
        }
        if (key.startsWith("data.")) {
            return "Resolved when this run has a Data Profile.";
        }
        if (key.startsWith("env.")) {
            return "Add this key in Flowise Run Context or the Access environment.";
        }
        return "Custom key; provide it in Run Context or extract it in an earlier step.";
    }

    private static void reloadVariableOptions(
            JComboBox<InjectionVariableCatalog.VariableOption> combo,
            List<InjectionVariableCatalog.VariableOption> options,
            String selectedKey) {
        combo.removeAllItems();
        options.forEach(combo::addItem);
        selectExistingVariable(combo, selectedKey);
    }

    private static void saveVariableToProfile(
            Component parent,
            AccessUiController accessController,
            String scopedKey) {
        if (accessController == null) {
            throw new IllegalStateException("Authentication and Access Testing profiles are not available.");
        }
        boolean credential = scopedKey != null && scopedKey.startsWith("credentials.");
        boolean data = scopedKey != null && scopedKey.startsWith("data.");
        if (!credential && !data) {
            throw new IllegalArgumentException(
                    "Only credentials.* and data.* keys can be saved to a profile.");
        }

        JComboBox<ProfileChoice> profileCombo = new JComboBox<>();
        if (credential) {
            for (AuthProfile profile : accessController.activeAuthProfiles()) {
                if (profile.anonymous()) continue; // holds no credentials, owns no data
                profileCombo.addItem(new ProfileChoice(profile.id(), profile.name(), false));
            }
        } else {
            for (DataProfile profile : accessController.dataProfiles()) {
                profileCombo.addItem(new ProfileChoice(profile.id(), profile.name(), false));
            }
        }
        ProfileChoice createChoice = new ProfileChoice("", "Create new profile…", true);
        profileCombo.addItem(createChoice);
        if (profileCombo.getItemCount() == 1) {
            profileCombo.setSelectedItem(createChoice);
        }

        JTextField nameField = new JTextField(credential ? "New Auth Profile" : "New Data Profile");
        JTextField roleField = new JTextField();
        JComboBox<ProfileChoice> relationCombo = new JComboBox<>();
        if (credential) {
            relationCombo.addItem(new ProfileChoice(AuthProfile.MANUAL_PROVIDER_ID, "Manual", false));
            for (AuthProvider provider : accessController.activeAuthProviders()) {
                relationCombo.addItem(new ProfileChoice(provider.id(), provider.name(), false));
            }
        } else {
            relationCombo.addItem(new ProfileChoice("", "No owner", false));
            for (AuthProfile profile : accessController.activeAuthProfiles()) {
                if (profile.anonymous()) continue; // holds no credentials, owns no data
                relationCombo.addItem(new ProfileChoice(profile.id(), profile.name(), false));
            }
        }
        JTextField valueField = new JTextField(24);
        JLabel keyLabel = new JLabel(scopedKey);
        JLabel effectLabel = new JLabel("Existing values with this key will be replaced after confirmation.");

        JPanel fields = new JPanel(new GridLayout(0, 2, 6, 6));
        fields.add(new JLabel("Profile:"));
        fields.add(profileCombo);
        fields.add(new JLabel("Variable key:"));
        fields.add(keyLabel);
        fields.add(new JLabel("Value:"));
        fields.add(valueField);
        fields.add(new JLabel("New profile name:"));
        fields.add(nameField);
        if (credential) {
            fields.add(new JLabel("Role:"));
            fields.add(roleField);
            fields.add(new JLabel("Auth provider:"));
        } else {
            fields.add(new JLabel("Owner Auth Profile:"));
        }
        fields.add(relationCombo);

        Runnable updateNewFields = () -> {
            ProfileChoice selected = (ProfileChoice) profileCombo.getSelectedItem();
            boolean creating = selected != null && selected.createNew();
            nameField.setEnabled(creating);
            roleField.setEnabled(creating);
            relationCombo.setEnabled(creating);
        };
        profileCombo.addActionListener(event -> updateNewFields.run());
        updateNewFields.run();

        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.add(fields, BorderLayout.CENTER);
        content.add(effectLabel, BorderLayout.SOUTH);
        if (!dev.nquangit.corestra.ui.component.FormDialogs.showForm(
                parent, content, credential ? "Save Credential Value" : "Save Data Value")) {
            return;
        }

        ProfileChoice profile = (ProfileChoice) profileCombo.getSelectedItem();
        ProfileChoice relation = (ProfileChoice) relationCombo.getSelectedItem();
        if (profile == null) {
            throw new IllegalArgumentException("Select a profile.");
        }
        String value = valueField.getText();
        if (credential) {
            accessController.saveCredentialValue(
                    profile.id(), nameField.getText(), roleField.getText(),
                    relation == null ? AuthProfile.MANUAL_PROVIDER_ID : relation.id(), scopedKey, value);
        } else {
            accessController.saveDataValue(
                    profile.id(), nameField.getText(), relation == null ? "" : relation.id(), scopedKey, value);
        }
        MessageDialogs.showMessageDialog(
                parent,
                "Saved " + scopedKey + " to " + (profile.createNew() ? nameField.getText().strip() : profile.label()) + ".",
                "Profile updated",
                JOptionPane.INFORMATION_MESSAGE);
    }

    private static DocumentListener onDocumentChange(Runnable action) {
        return new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { action.run(); }
            @Override public void removeUpdate(DocumentEvent event) { action.run(); }
            @Override public void changedUpdate(DocumentEvent event) { action.run(); }
        };
    }

    private record ProfileChoice(String id, String label, boolean createNew) {
        @Override
        public String toString() {
            return label;
        }
    }

    record ExtractedVariableOption(String key, String stepName, String ruleName) {
        ExtractedVariableOption {
            key = Objects.requireNonNullElse(key, "").strip();
            stepName = Objects.requireNonNullElse(stepName, "").strip();
            ruleName = Objects.requireNonNullElse(ruleName, "").strip();
        }

        @Override
        public String toString() {
            return key;
        }

        String displayLabel() {
            return key + "  —  " + stepName + " / " + ruleName;
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    // -------------------------------------------------------------------------
    // Two-column layout and live test pane
    // -------------------------------------------------------------------------

    private static final int SAMPLE_LIMIT = 200_000;

    private static JTextArea sampleArea(String name) {
        JTextArea area = new JTextArea(12, 40);
        area.setName(name);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, area.getFont().getSize()));
        return area;
    }

    /** One line with the live result, clipped; the whole text is in its tooltip and under "More". */
    private static final class ResultLine extends JLabel {
        private UiPalette.Tone tone = UiPalette.Tone.MUTED;

        ResultLine() {
            super(" ");
            setName("ruleResult");
            dev.nquangit.corestra.ui.component.ThemeChanges.foreground(this, () -> tone.foreground());
        }

        void show(String text, UiPalette.Tone tone) {
            this.tone = tone;
            String line = clip(Objects.requireNonNullElse(text, "")).replaceAll("\\s+", " ").strip();
            setText(line.isEmpty() ? " " : line);
            setToolTipText(line.isEmpty() ? null : Tooltips.text(text));
            setForeground(tone.foreground());
        }

        /** The line with {@code action} at its right; a long result never widens the row. */
        JPanel with(JComponent action) {
            JPanel row = new JPanel(new BorderLayout(6, 0)) {
                @Override public java.awt.Dimension getPreferredSize() {
                    return new java.awt.Dimension(200, super.getPreferredSize().height);
                }
            };
            row.add(this, BorderLayout.CENTER);
            row.add(action, BorderLayout.EAST);
            return row;
        }
    }

    /** Hides {@code label} while it has no text, so it takes no line in a compact page. */
    private static void collapseBlank(JLabel label) {
        label.addPropertyChangeListener("text", event -> label.setVisible(!label.getText().isBlank()));
        label.setVisible(!label.getText().isBlank());
    }

    /** What "More" holds while it is folded, so a hidden option is never a surprise: "Name · Append · 2 transforms". */
    private static String moreSummary(JTextField name, JTextArea transforms, String option) {
        int count = transformLines(transforms.getText()).size();
        return java.util.stream.Stream.of(name.getText().strip(), option, count == 0 ? "" : count + (count == 1 ? " transform" : " transforms"))
                .filter(part -> !part.isEmpty()).collect(java.util.stream.Collectors.joining(" · "));
    }

    private static void openMore(JComponent wrapper) {
        if (wrapper.getClientProperty(MORE) instanceof Consumer<?>) more(wrapper, true);
    }

    @SuppressWarnings("unchecked")
    static void more(JComponent wrapper, boolean open) {
        if (wrapper.getClientProperty(MORE) instanceof Consumer<?> toggle) ((Consumer<Boolean>) toggle).accept(open);
    }

    /**
     * The inline page: {@code basics} always in view, the rest folded under "More". Opening it gives the page the whole
     * column (the steps shrink to their one-line selector) and folding it gives the steps their place back. Returns
     * what refreshes the summary next to "More".
     */
    private static Runnable compactPage(JPanel wrapper, JComponent basics, JComponent more, JComponent live, Supplier<String> summary) {
        StyledButton toggle = StyledButton.ghost("");
        toggle.setName("ruleMore");
        toggle.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        toggle.setMinimumSize(new java.awt.Dimension(0, 0));
        JPanel folded = new JPanel(new BorderLayout());
        folded.add(more, BorderLayout.NORTH);
        live.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0)); // livePane's left gap is for the dialog's split
        live.setPreferredSize(new java.awt.Dimension(0, 320));
        folded.add(live, BorderLayout.CENTER);
        folded.setVisible(false);
        Runnable refresh = () -> toggle.setText((folded.isVisible() ? "▾ More" : "▸ More")
                + (summary.get().isEmpty() ? "" : "  ·  " + dev.nquangit.corestra.ui.component.ChooserPopup.clip(summary.get(), 48)));
        AtomicReference<CollapsibleTabs> stretched = new AtomicReference<>();
        Consumer<Boolean> open = show -> {
            if (folded.isVisible() == show) return;
            folded.setVisible(show);
            refresh.run();
            wrapper.revalidate();
            CollapsibleTabs column = (CollapsibleTabs) javax.swing.SwingUtilities.getAncestorOfClass(CollapsibleTabs.class, wrapper);
            if (show && column != null && column.mode() == CollapsibleTabs.Mode.NORMAL) {
                column.setMode(CollapsibleTabs.Mode.MAXIMIZED);
                stretched.set(column);
            } else if (!show) {
                CollapsibleTabs mine = stretched.getAndSet(null);
                if (mine != null && mine.mode() == CollapsibleTabs.Mode.MAXIMIZED) mine.setMode(CollapsibleTabs.Mode.NORMAL);
            }
        };
        toggle.addActionListener(event -> open.accept(!folded.isVisible()));
        refresh.run();
        wrapper.putClientProperty(MORE, open);
        JPanel top = new JPanel(new BorderLayout());
        basics.setBorder(BorderFactory.createEmptyBorder());
        top.add(basics, BorderLayout.CENTER);
        top.add(toggle, BorderLayout.SOUTH);
        JPanel stack = new TrackingWidthPanel();
        stack.add(top, BorderLayout.NORTH);
        stack.add(folded, BorderLayout.CENTER);
        JScrollPane scroll = new JScrollPane(stack);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        wrapper.setBorder(BorderFactory.createEmptyBorder(4, 12, 4, 8));
        wrapper.add(scroll, BorderLayout.CENTER);
        return refresh;
    }

    /** Form on the left, live results on the right; the right pane has a fixed size so the dialog never jumps. */
    private static JComponent twoColumns(JComponent form, JComponent live) {
        // Top-aligned and as wide as the viewport: fields shrink instead of clipping (e.g. the Enabled box) or
        // growing a horizontal scrollbar when type-specific help appears.
        JPanel top = new TrackingWidthPanel();
        top.add(form, BorderLayout.NORTH);
        JScrollPane left = new JScrollPane(top);
        left.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        left.setBorder(BorderFactory.createEmptyBorder());
        left.getVerticalScrollBar().setUnitIncrement(16);
        live.setPreferredSize(new java.awt.Dimension(440, 460));
        javax.swing.JSplitPane split = new javax.swing.JSplitPane(javax.swing.JSplitPane.HORIZONTAL_SPLIT, left, live);
        split.setResizeWeight(0.55);
        split.setBorder(BorderFactory.createEmptyBorder());
        return split;
    }

    /** A panel that always fits the scroll viewport's width (vertical scrolling only). */
    private static final class TrackingWidthPanel extends JPanel implements javax.swing.Scrollable {
        TrackingWidthPanel() { super(new BorderLayout()); }
        @Override public java.awt.Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(java.awt.Rectangle r, int o, int d) { return 16; }
        @Override public int getScrollableBlockIncrement(java.awt.Rectangle r, int o, int d) { return r.height; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private static JComponent livePane(JComponent header, JTextArea result, JTextArea sample) {
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.add(dev.nquangit.corestra.ui.component.Section.header("Live test", "Runs on the stored message; nothing is sent."),
                BorderLayout.NORTH);
        top.add(header, BorderLayout.CENTER);
        top.add(new JScrollPane(result), BorderLayout.SOUTH);
        JPanel pane = new JPanel(new BorderLayout(0, 6));
        pane.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 0));
        pane.add(top, BorderLayout.NORTH);
        pane.add(new JScrollPane(sample), BorderLayout.CENTER);
        return pane;
    }

    static String requestText(FlowStep step) {
        var t = step.requestTemplate();
        return t.method() + " " + t.pathAndQuery() + " HTTP/1.1\r\n" + String.join("\r\n", t.headerLines())
                + "\r\n\r\n" + Objects.requireNonNullElse(t.body(), "");
    }

    private static String responseText(String base64) {
        return RawHttpMessages.responseFromBase64(base64)
                .map(s -> s.statusLine() + "\r\n" + String.join("\r\n", s.headers()) + "\r\n\r\n" + s.body())
                .orElse("No stored response yet. Run the step once to test against it.");
    }

    private static String clip(String text) {
        return text.length() <= SAMPLE_LIMIT ? text : text.substring(0, SAMPLE_LIMIT) + "\n… (truncated)";
    }

    /** Marks the first occurrence of {@code value} in the sample and scrolls to it. */
    private static void highlight(JTextArea sample, String value) {
        sample.getHighlighter().removeAllHighlights();
        if (value == null || value.isEmpty()) return;
        int at = sample.getText().indexOf(value);
        if (at < 0) return;
        try {
            sample.getHighlighter().addHighlight(at, at + value.length(),
                    new javax.swing.text.DefaultHighlighter.DefaultHighlightPainter(UiPalette.Tone.WARN.background()));
            sample.setCaretPosition(at);
        } catch (javax.swing.text.BadLocationException ignored) {
            // The sample changed meanwhile; nothing to mark.
        }
    }

    record InjectPreview(String status, String request) { }

    /**
     * The stored request after {@code rule} alone; variables show as their {@code {{key}}}. Never sends, never prompts,
     * and skips send-time-only values (TOTP) so no code is consumed. {@code rule} null = not previewable.
     */
    static InjectPreview injectPreview(FlowStep step, InjectRule rule) {
        String original = requestText(step);
        if (rule == null) return new InjectPreview("No preview: this rule signs the request or asks for its value when sending.", original);
        if ((rule.staticValue() + rule.valueSourceKey()).contains("totp") || ValueTransformService.sendTimeOnlyError(rule.transformChain()).isPresent())
            return new InjectPreview("No preview: TOTP codes are computed only when sending.", original);
        var template = step.requestTemplate();
        var request = new dev.nquangit.corestra.http.inject.InjectionService.MutableHttpRequest(
                template.method() + " " + template.pathAndQuery() + " HTTP/1.1", template.headerLines(),
                Objects.requireNonNullElse(template.body(), ""), template.authority());
        Map<String, String> context = new LinkedHashMap<>();
        for (String key : rule.referencedVariableKeys()) context.put(key, "{{" + key + "}}");
        try {
            var result = new dev.nquangit.corestra.http.inject.InjectionService().apply(List.of(rule), context, request);
            String text = result.requestLine() + "\r\n" + String.join("\r\n", result.headers()) + "\r\n\r\n" + result.body();
            String status = result.problems().isEmpty() ? "Changed lines are highlighted. Variables show as {{name}}."
                    : "Not applied: " + String.join("; ", result.problems());
            return new InjectPreview(status, clip(text));
        } catch (RuntimeException failed) {
            return new InjectPreview("Not applied: " + Objects.requireNonNullElse(failed.getMessage(), failed.getClass().getSimpleName()), original);
        }
    }

    /**
     * The first line of {@code text} that {@code original} does not have, cut to start just before the difference (a
     * JSON body is often one long line); else the first line it lost, as "Removed: …"; "" when nothing changed.
     */
    static String firstChange(String text, String original) {
        List<String> before = original.lines().toList();
        String line = text.lines().filter(l -> !l.isEmpty() && !before.contains(l)).findFirst().orElse("");
        if (line.isEmpty()) {
            List<String> after = text.lines().toList();
            return before.stream().filter(l -> !l.isEmpty() && !after.contains(l)).findFirst().map(l -> "Removed: " + l).orElse("");
        }
        int same = 0; // longest start shared with an original line
        for (String old : before) {
            int at = 0;
            while (at < Math.min(old.length(), line.length()) && old.charAt(at) == line.charAt(at)) at++;
            same = Math.max(same, at);
        }
        return same <= 24 ? line : "…" + line.substring(same - 12);
    }

    private static void markChangedLines(JTextArea area, String original) {
        area.getHighlighter().removeAllHighlights();
        java.util.Set<String> before = new java.util.HashSet<>(original.lines().toList());
        String text = area.getText();
        int start = 0;
        var painter = new javax.swing.text.DefaultHighlighter.DefaultHighlightPainter(UiPalette.Tone.OK.background());
        for (String line : text.split("\n", -1)) {
            String bare = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
            if (!bare.isEmpty() && !before.contains(bare)) {
                try { area.getHighlighter().addHighlight(start, start + line.length(), painter); }
                catch (javax.swing.text.BadLocationException ignored) { return; }
            }
            start += line.length() + 1;
        }
    }

    private static JPanel buildGridForm(Object[][] rows) {
        JPanel panel = new JPanel(new dev.nquangit.corestra.ui.component.ShrinkingGridBagLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));

        GridBagConstraints lc = new GridBagConstraints();
        lc.anchor = GridBagConstraints.WEST;
        lc.insets = new Insets(2, 0, 2, 8);
        lc.gridx = 0;

        GridBagConstraints fc = new GridBagConstraints();
        fc.fill = GridBagConstraints.HORIZONTAL;
        fc.weightx = 1.0;
        fc.insets = new Insets(2, 0, 2, 0);
        fc.gridx = 1;

        for (int i = 0; i < rows.length; i++) {
            lc.gridy = i;
            fc.gridy = i;
            Object labelObj = rows[i][0];
            Object fieldObj = rows[i][1];

            if (labelObj instanceof Component c) {
                panel.add(c, lc);
            } else {
                panel.add(new JLabel(labelObj.toString()), lc);
            }

            if (fieldObj instanceof Component c) {
                panel.add(c, fc);
            } else {
                panel.add(new JLabel(fieldObj.toString()), fc);
            }
        }
        return panel;
    }

    /** Lays related small fields out on one row; text fields and scroll panes take the spare width. */
    /** What "Regex from selection" does in the inject form: a target and selector, or only a message. */
    record InjectRegexSuggestion(InjectRule.Target target, String regex, String message) { }

    /**
     * Maps a request-editor selection to a regex replacement rule whose whole match is the selected value: a body
     * selection uses the body target (unless the full-request target is already chosen), anything in the start line or
     * headers uses the full-request target.
     */
    static InjectRegexSuggestion suggestInjectRegex(dev.nquangit.corestra.http.extract.RegexSelection selection,
                                                    InjectRule.Target current) {
        if (selection == null) return new InjectRegexSuggestion(null, null, "Select the value to replace in the request editor first.");
        if (selection.side() != ExtractRule.SourceSide.REQUEST)
            return new InjectRegexSuggestion(null, null, "Select the value in the request editor (the response editor has a selection).");
        boolean body = selection.source() == ExtractRule.RegexSource.BODY;
        boolean full = !body || current == InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT;
        int shift = body && full
                ? selection.snapshot().regexInput(ExtractRule.RegexSource.HEADERS).length() + 4 // head + CRLFCRLF
                : 0;
        RegexSuggestionService.SuggestionResult result = new RegexSuggestionService().suggestReplacement(selection.snapshot(),
                full ? ExtractRule.RegexSource.FULL_MESSAGE : ExtractRule.RegexSource.BODY,
                selection.start() + shift, selection.end() + shift);
        if (!result.success()) return new InjectRegexSuggestion(null, null, "Suggestion failed: " + result.failureReason());
        RegexSuggestionService.Suggestion suggestion = result.suggestion();
        return new InjectRegexSuggestion(full ? InjectRule.Target.REQUEST_FULL_REGEX_REPLACEMENT : InjectRule.Target.REQUEST_REGEX_REPLACEMENT,
                suggestion.regex(), suggestion.unique() ? "Suggested and verified: matches only the selection."
                        : "Suggested: matches " + suggestion.matchCount() + " places; every match is replaced.");
    }

    private static JPanel inline(Object... parts) {
        JPanel row = new JPanel(new dev.nquangit.corestra.ui.component.ShrinkingGridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.anchor = GridBagConstraints.WEST;
        boolean grows = false;
        for (Object part : parts) {
            Component component = part instanceof Component given ? given : new JLabel(part.toString());
            boolean grow = component instanceof JTextField || component instanceof JScrollPane;
            grows |= grow;
            if (component instanceof javax.swing.JComboBox<?> combo) component = capped(combo, 170);
            c.weightx = grow ? 1 : 0;
            c.fill = grow ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
            c.insets = new Insets(0, c.gridx == 0 ? 0 : 6, 0, 0);
            row.add(component, c);
            c.gridx++;
        }
        if (!grows) {
            c.weightx = 1;
            row.add(Box.createHorizontalGlue(), c);
        }
        return row;
    }

    /**
     * A combo in a row: as wide as its longest label up to {@code maxWidth} (an enum such as the inject target has
     * labels of 300+ px that would push the fields next to it out of a narrow page), and able to shrink further.
     */
    private static JComponent capped(javax.swing.JComboBox<?> combo, int maxWidth) {
        JPanel holder = new JPanel(new BorderLayout()) {
            @Override public java.awt.Dimension getPreferredSize() {
                java.awt.Dimension size = combo.getPreferredSize();
                return new java.awt.Dimension(Math.min(size.width, maxWidth), size.height);
            }

            @Override public java.awt.Dimension getMinimumSize() {
                return new java.awt.Dimension(60, combo.getMinimumSize().height);
            }
        };
        holder.setOpaque(false);
        holder.add(combo, BorderLayout.CENTER);
        holder.setVisible(combo.isVisible());
        // Callers show/hide the combo itself; the holder follows so the row keeps no empty slot.
        combo.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentShown(java.awt.event.ComponentEvent e) { holder.setVisible(true); }

            @Override public void componentHidden(java.awt.event.ComponentEvent e) { holder.setVisible(false); }
        });
        return holder;
    }

    private static ExtractRule createExtractRule(
            ExtractRule existing,
            String name,
            boolean enabled,
            ExtractRule.SourceSide sourceSide,
            ExtractRule.ExtractorType type,
            String selector,
            String variable,
            List<String> transforms,
            ExtractRule.RegexSource regexSource,
            int regexGroup) {
        return new ExtractRule(
                existing != null ? existing.id() : UUID.randomUUID().toString(),
                name.strip().isEmpty() ? "Regex preview" : name.strip(),
                enabled,
                sourceSide,
                type,
                selector.strip(),
                variable.strip(),
                transforms,
                regexSource,
                type == ExtractRule.ExtractorType.REGEX ? regexGroup : null);
    }

    static ExtractionResult testExtraction(FlowStep step, ExtractRule rule) {
        return testExtraction(step, rule, null);
    }

    static ExtractionResult testExtraction(FlowStep step, ExtractRule rule, HttpResponse displayedResponse) {
        HttpMessageSnapshot request = new HttpMessageSnapshot(
                step.requestTemplate().method() + " " + step.requestTemplate().pathAndQuery() + " HTTP/1.1",
                step.requestTemplate().headerLines(),
                step.requestTemplate().body());
        HttpMessageSnapshot response = displayedResponse == null ? decodeResponseSnapshot(step.lastResponseRaw())
                : dev.nquangit.corestra.integration.HttpMessageSnapshots.response(displayedResponse, List.of(rule));
        return new ExtractionService().extract(rule, request, response);
    }

    private static HttpMessageSnapshot decodeResponseSnapshot(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        try {
            return parseRawMessage(Base64.getDecoder().decode(encoded));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static HttpMessageSnapshot parseRawMessage(byte[] raw) {
        int separator = -1;
        int separatorLength = 0;
        for (int index = 0; index < raw.length - 1; index++) {
            if (index + 3 < raw.length && raw[index] == '\r' && raw[index + 1] == '\n'
                    && raw[index + 2] == '\r' && raw[index + 3] == '\n') {
                separator = index;
                separatorLength = 4;
                break;
            }
            if (raw[index] == '\n' && raw[index + 1] == '\n') {
                separator = index;
                separatorLength = 2;
                break;
            }
        }
        if (separator < 0) return null;
        String head = new String(raw, 0, separator, java.nio.charset.StandardCharsets.UTF_8);
        byte[] bodyBytes = java.util.Arrays.copyOfRange(raw, separator + separatorLength, raw.length);
        String body = new String(bodyBytes, java.nio.charset.StandardCharsets.UTF_8);
        String[] lines = head.split("\\r?\\n", -1);
        List<String> headers = new ArrayList<>();
        for (int index = 1; index < lines.length; index++) {
            if (!lines[index].isBlank()) {
                headers.add(lines[index]);
            }
        }
        return new HttpMessageSnapshot(lines.length == 0 ? "" : lines[0], headers, body, bodyBytes);
    }

    static List<String> transformLines(String text) {
        return text == null ? List.of() : text.lines().map(String::stripLeading)
                .filter(line -> !line.isEmpty()).toList();
    }

    private static int explicitRegexGroup(ExtractRule rule) {
        if (rule == null || rule.regexGroupIndex() == null) {
            return legacyRegexGroup(rule == null ? "" : rule.sourceSelector());
        }
        return rule.regexGroupIndex();
    }

    private static String displayRegexPattern(ExtractRule rule) {
        if (rule == null || rule.regexGroupIndex() != null) {
            return rule == null ? "" : rule.sourceSelector();
        }
        String selector = rule.sourceSelector();
        int separator = selector.lastIndexOf('|');
        if (separator >= 0 && legacyRegexGroup(selector) >= 0) {
            String suffix = selector.substring(separator + 1).strip();
            if (suffix.chars().allMatch(Character::isDigit)) {
                return selector.substring(0, separator);
            }
        }
        return selector;
    }

    private static int legacyRegexGroup(String selector) {
        int separator = selector == null ? -1 : selector.lastIndexOf('|');
        if (separator < 0 || separator == selector.length() - 1) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(selector.substring(separator + 1).strip()));
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private static void closeDialog(Component c) {
        Window w = findWindow(c);
        if (w != null) {
            w.dispose();
        }
    }

    private static Window findWindow(Component c) {
        if (c == null) {
            return null;
        }
        Component cur = c;
        while (cur != null) {
            if (cur instanceof Window w) {
                return w;
            }
            cur = cur.getParent();
        }
        return null;
    }
}
