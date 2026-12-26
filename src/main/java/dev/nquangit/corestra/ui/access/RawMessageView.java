package dev.nquangit.corestra.ui.access;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import burp.api.montoya.ui.editor.EditorOptions;
import burp.api.montoya.ui.editor.HttpRequestEditor;
import burp.api.montoya.ui.editor.HttpResponseEditor;

import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import java.awt.Component;
import java.awt.Font;

/**
 * A raw HTTP message shown in Burp's own request/response editor, or in a wrapping text area when there is no Burp
 * (tests, previews outside Burp). Holds only text; never sends anything.
 */
abstract class RawMessageView {
    abstract Component component();

    /** The view in a panel (Burp's editor component is not always a JComponent). */
    javax.swing.JPanel panel() {
        javax.swing.JPanel panel = new javax.swing.JPanel(new java.awt.BorderLayout());
        panel.add(component(), java.awt.BorderLayout.CENTER);
        return panel;
    }

    abstract void setText(String raw);

    abstract String getText();

    /** Request view; {@code editable} lets the user type a raw request. */
    static RawMessageView request(MontoyaApi api, boolean editable) {
        if (api == null) return new Text(editable);
        HttpRequestEditor editor = editable ? api.userInterface().createHttpRequestEditor()
                : api.userInterface().createHttpRequestEditor(EditorOptions.READ_ONLY);
        return new RawMessageView() {
            private String blank = "";

            @Override Component component() { return editor.uiComponent(); }

            @Override
            void setText(String raw) {
                editor.setRequest(HttpRequest.httpRequest(raw == null ? "" : dev.nquangit.corestra.http.WireText.keepBytes(raw)));
                if (raw == null || raw.isEmpty()) {
                    HttpRequest request = editor.getRequest();
                    blank = request == null ? "" : request.toString();
                }
            }

            @Override
            String getText() {
                HttpRequest request = editor.getRequest();
                String text = request == null ? "" : request.toString();
                return text.equals(blank) ? "" : text;
            }
        };
    }

    /** Read-only response view. */
    static RawMessageView response(MontoyaApi api) {
        if (api == null) return new Text(false);
        HttpResponseEditor editor = api.userInterface().createHttpResponseEditor(EditorOptions.READ_ONLY);
        return new RawMessageView() {
            private String text = "";

            @Override Component component() { return editor.uiComponent(); }

            @Override
            void setText(String raw) {
                text = raw == null ? "" : raw;
                editor.setResponse(HttpResponse.httpResponse(text));
            }

            @Override String getText() { return text; }
        };
    }

    private static final class Text extends RawMessageView {
        private final JTextArea area = new JTextArea();
        private final JScrollPane scroll = new JScrollPane(area);

        Text(boolean editable) {
            area.setEditable(editable);
            area.setLineWrap(true);
            area.setWrapStyleWord(true);
            area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));
        }

        @Override Component component() { return scroll; }

        @Override
        void setText(String raw) {
            area.setText(raw == null ? "" : raw);
            area.setCaretPosition(0);
        }

        @Override String getText() { return area.getText(); }
    }
}
