package dev.nquangit.corestra.ui.flowise;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.message.HttpMessage;
import burp.api.montoya.ui.Selection;
import burp.api.montoya.ui.editor.EditorOptions;
import burp.api.montoya.ui.editor.HttpRequestEditor;
import burp.api.montoya.ui.editor.HttpResponseEditor;
import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
import dev.nquangit.corestra.flow.rule.ExtractRule;
import dev.nquangit.corestra.http.extract.RegexSelection;
import dev.nquangit.corestra.ui.flowise.highlight.HighlightPane;

import javax.swing.BorderFactory;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.Objects;
import java.util.Optional;

/**
 * Embeds a Burp-native read-only request viewer and read-only response viewer side by side.
 *
 * <p>Step name, enable/disable and Send via live in the step list and the view strip, not here.</p>
 */
public final class RequestResponsePanel extends JPanel {

    private final RequestResponseController reqRespController;
    private final HttpRequestEditor requestEditor;
    private final HttpResponseEditor responseEditor;
    private final JComboBox<String> requestView = new JComboBox<>(new String[]{"Template", "Last sent"});
    private final JComboBox<String> responseView = new JComboBox<>(new String[]{"Saved", "Last run"});
    private final JLabel lastRunLabel = new JLabel();
    private final HighlightPane highlight;

    public RequestResponsePanel(
            FlowWorkspaceController workspaceController,
            MontoyaApi api,
            FlowExecutionLog executionLog) {
        super(new BorderLayout());
        Objects.requireNonNull(workspaceController, "workspaceController");
        Objects.requireNonNull(api, "api");
        Objects.requireNonNull(executionLog, "executionLog");

        requestEditor = api.userInterface().createHttpRequestEditor(EditorOptions.READ_ONLY);
        responseEditor = api.userInterface().createHttpResponseEditor(EditorOptions.READ_ONLY);

        highlight = new HighlightPane(workspaceController, requestEditor, responseEditor,
                api.userInterface()::currentEditorFont);
        reqRespController = new RequestResponseController(
                workspaceController, requestEditor, responseEditor, api, executionLog, label -> {
                    lastRunLabel.setText(label);
                    lastRunLabel.setToolTipText(label == null || label.isBlank() ? null : dev.nquangit.corestra.ui.component.Tooltips.text(label));
                    highlight.refresh(); // after every editor refresh (flow/step change, Flow Log update)
                });
        requestView.addActionListener(event -> {
            reqRespController.setShowLastSent("Last sent".equals(requestView.getSelectedItem()));
            updateLastRunLabelVisibility();
        });
        responseView.addActionListener(event -> {
            reqRespController.setShowLastRun("Last run".equals(responseView.getSelectedItem()));
            updateLastRunLabelVisibility();
        });

        // Wrap both editors in panels with equal preferred widths.
        // JSplitPane.resetToPreferredSizes() places the divider at:
        //   leftPref + (available - leftPref - rightPref) * resizeWeight = available/2
        // When mainSplit later adjusts and gives this pane more space, resizeWeight(0.5)
        // distributes the delta equally — so the 50/50 split is preserved without any listeners.
        Dimension equalPref = new Dimension(100, 100);
        JPanel reqWrapper = new JPanel(new BorderLayout());
        reqWrapper.setPreferredSize(equalPref);
        reqWrapper.setMinimumSize(new Dimension(0, 0));
        reqWrapper.add(titled("Request", requestView, null, null), BorderLayout.NORTH);
        reqWrapper.add(highlight.requestCard(requestEditor.uiComponent()), BorderLayout.CENTER);

        JPanel respWrapper = new JPanel(new BorderLayout());
        respWrapper.setPreferredSize(equalPref);
        respWrapper.setMinimumSize(new Dimension(0, 0));
        respWrapper.add(titled("Response", responseView, lastRunLabel, highlight.toggle()), BorderLayout.NORTH);
        respWrapper.add(highlight.responseCard(responseEditor.uiComponent()), BorderLayout.CENTER);

        // Keeps 50/50 (or the user's drag) across resizes, theme changes and the Highlight toggle.
        JSplitPane splitPane = new dev.nquangit.corestra.ui.component.ProportionalSplitPane(JSplitPane.HORIZONTAL_SPLIT, reqWrapper, respWrapper, 0.5);
        splitPane.setBorder(BorderFactory.createEmptyBorder());

        updateLastRunLabelVisibility();
        add(splitPane, BorderLayout.CENTER);
    }

    /** The line over one editor: which message it shows, and what belongs to it. */
    private static JPanel titled(String name, JComboBox<String> view, JLabel note, java.awt.Component end) {
        JLabel title = new JLabel(name);
        title.setLabelFor(view);
        JPanel west = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        west.add(title);
        west.add(view);
        JPanel bar = new JPanel(new BorderLayout(4, 0));
        bar.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 8));
        bar.add(west, BorderLayout.WEST);
        if (note != null) {
            note.setMinimumSize(new Dimension(0, 0));
            bar.add(note, BorderLayout.CENTER);
        }
        if (end != null) bar.add(end, BorderLayout.EAST);
        bar.setPreferredSize(new Dimension(100, 36)); // the same over both, so the editors start on one line
        return bar;
    }

    private void updateLastRunLabelVisibility() {
        lastRunLabel.setVisible("Last sent".equals(requestView.getSelectedItem())
                || "Last run".equals(responseView.getSelectedItem()));
    }

    /**
     * Returns the current editor selection translated to regex-suggestion coordinates.
     *
     * <p>The response editor's selection wins when both editors have one; otherwise the request
     * editor's selection is used, so regex rules can be suggested for either side. A selection in
     * the start line or headers maps to {@code HEADERS}, one in the body to {@code BODY}, and one
     * crossing the header/body boundary to {@code FULL_MESSAGE}.
     *
     * @return selection suitable for regex suggestion
     */
    public Optional<RegexSelection> regexSelection() {
        Optional<RegexSelection> response = responseEditor.selection().flatMap(selection ->
                map(ExtractRule.SourceSide.RESPONSE, responseEditor.getResponse(), selection));
        if (response.isPresent()) {
            return response;
        }
        return requestEditor.selection().flatMap(selection ->
                map(ExtractRule.SourceSide.REQUEST, requestEditor.getRequest(), selection));
    }

    private static Optional<RegexSelection> map(ExtractRule.SourceSide side, HttpMessage message, Selection selection) {
        if (message == null || selection.contents().length() == 0) {
            return Optional.empty();
        }
        try {
            ByteArray raw = message.toByteArray();
            int bodyOffset = Math.min(message.bodyOffset(), raw.length());
            int start = selection.offsets().startIndexInclusive();
            int end = selection.offsets().endIndexExclusive();
            if (start < 0 || end > raw.length() || start >= end) {
                return Optional.empty();
            }
            // Montoya offsets are bytes; convert to characters as decoded by the same ByteArray.
            String head = bodyOffset == 0 ? "" : raw.subArray(0, bodyOffset).toString();
            int startChar = charOffset(raw, bodyOffset, head, start);
            int endChar = charOffset(raw, bodyOffset, head, end);
            return RegexSelection.fromRawMessage(side, head, message.bodyToString(), startChar, endChar);
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    private static int charOffset(ByteArray raw, int bodyOffset, String head, int byteOffset) {
        if (byteOffset <= bodyOffset) {
            return byteOffset == 0 ? 0 : raw.subArray(0, byteOffset).toString().length();
        }
        return head.length() + raw.subArray(bodyOffset, byteOffset).toString().length();
    }

    /** The extract/inject Highlight view of both editors (wired to the rule tables by the workspace). */
    public HighlightPane highlight() {
        return highlight;
    }

    /** Returns the response currently shown for optional extraction discovery. */
    public Optional<burp.api.montoya.http.message.responses.HttpResponse> displayedResponse() {
        return ResponseExtractionDialog.available(responseEditor.getResponse());
    }
}
