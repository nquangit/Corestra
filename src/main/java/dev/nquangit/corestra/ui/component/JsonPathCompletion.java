package dev.nquangit.corestra.ui.component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Autocompletes JSON selectors in a text field from a sample JSON body (captured response or
 * stored request), so users pick real paths instead of typing them blind.
 *
 * <p>Typing filters the candidates (case-insensitive, prefix matches first); Ctrl+Space opens the
 * full list; Up/Down move, Enter or a click accepts, Escape closes. The rendered syntax follows
 * what the user started typing: {@code $} gives rooted JSONPath, {@code pointer:} gives JSON
 * Pointer, anything else gives the dot path the rule type understands.</p>
 */
public final class JsonPathCompletion {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_DEPTH = 32;
    private static final int MAX_NODES = 5_000;
    private static final int MAX_SHOWN = 200;
    private static final int MAX_BODY_CHARS = 2_097_152;

    /** Which selector dialect the field's rule evaluates. */
    public enum Dialect {
        /** Extractor: dot path addresses objects only, so array paths are rendered as {@code $...}. */
        EXTRACT,
        /** JSON body injector: dot path with {@code [index]} segments. */
        INJECT
    }

    /** One selectable node: its path segments (String key or Integer index) and a value preview. */
    public record Candidate(List<Object> segments, String preview) {
        public Candidate {
            segments = List.copyOf(segments);
        }

        /** Renders the selector in the syntax the user started typing. */
        public String render(Dialect dialect, String typed) {
            String prefix = Objects.requireNonNullElse(typed, "").strip();
            if (prefix.startsWith("pointer:")) return pointer();
            boolean hasIndex = segments.stream().anyMatch(Integer.class::isInstance);
            if (prefix.startsWith("$") || (dialect == Dialect.EXTRACT && hasIndex)) return "$" + dotted(true);
            return dotted(false);
        }

        private String dotted(boolean rooted) {
            StringBuilder path = new StringBuilder();
            for (Object segment : segments) {
                if (segment instanceof Integer index) {
                    path.append('[').append(index).append(']');
                } else {
                    if (rooted || !path.isEmpty()) path.append('.');
                    path.append(segment);
                }
            }
            return path.toString();
        }

        private String pointer() {
            StringBuilder path = new StringBuilder("pointer:");
            for (Object segment : segments) {
                path.append('/').append(segment.toString().replace("~", "~0").replace("/", "~1"));
            }
            return path.toString();
        }
    }

    private JsonPathCompletion() {
    }

    /**
     * Lists every addressable node of a JSON document in document order.
     *
     * @param json JSON text; anything that is not a JSON object or array yields no candidates
     * @return candidates for objects, arrays and leaves (the root itself is excluded)
     */
    public static List<Candidate> candidates(String json) {
        if (json == null || json.length() > MAX_BODY_CHARS) return List.of();
        String trimmed = json.strip();
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return List.of();
        try {
            List<Candidate> result = new ArrayList<>();
            visit(MAPPER.readTree(trimmed), new ArrayList<>(), result);
            return result;
        } catch (Exception malformed) {
            return List.of();
        }
    }

    /** Keeps candidates whose rendered path contains the typed text; prefix matches first. */
    public static List<String> filter(List<Candidate> candidates, Dialect dialect, String typed) {
        String needle = Objects.requireNonNullElse(typed, "").strip().toLowerCase(Locale.ROOT);
        List<String> prefix = new ArrayList<>();
        List<String> contains = new ArrayList<>();
        for (Candidate candidate : candidates) {
            String rendered = candidate.render(dialect, typed);
            String lower = rendered.toLowerCase(Locale.ROOT);
            if (lower.equals(needle)) continue;
            if (lower.startsWith(needle)) prefix.add(label(rendered, candidate));
            else if (lower.contains(needle)) contains.add(label(rendered, candidate));
        }
        prefix.addAll(contains);
        return prefix.size() > MAX_SHOWN ? prefix.subList(0, MAX_SHOWN) : prefix;
    }

    private static String label(String rendered, Candidate candidate) {
        return rendered + "    = " + candidate.preview();
    }

    private static String pathOf(String label) {
        int separator = label.indexOf("    = ");
        return separator < 0 ? label : label.substring(0, separator);
    }

    private static void visit(JsonNode node, List<Object> path, List<Candidate> out) {
        if (out.size() >= MAX_NODES || path.size() > MAX_DEPTH) return;
        if (!path.isEmpty()) out.add(new Candidate(path, preview(node)));
        if (node.isObject()) {
            var fields = node.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                // shortcut: keys that dot paths cannot address are skipped; use pointer: by hand for them.
                if (field.getKey().isEmpty() || field.getKey().matches(".*[.\\[\\]\\s'\"].*")) continue;
                path.add(field.getKey());
                visit(field.getValue(), path, out);
                path.removeLast();
            }
        } else if (node.isArray()) {
            for (int index = 0; index < node.size(); index++) {
                path.add(index);
                visit(node.get(index), path, out);
                path.removeLast();
            }
        }
    }

    private static String preview(JsonNode node) {
        // Containers are summarised (their leaves get their own rows); scalar values are shown whole.
        if (node.isObject()) return "{" + node.size() + " fields}";
        if (node.isArray()) return "[" + node.size() + " items]";
        return node.toString();
    }

    /**
     * Installs completion on a field.
     *
     * @param field   selector field
     * @param json    current sample JSON body; called on the EDT, may return {@code null}
     * @param dialect dialect to render, or {@code null} while the field is not a JSON selector
     */
    public static void install(JTextField field, Supplier<String> json, Supplier<Dialect> dialect) {
        Objects.requireNonNull(field, "field");
        DefaultListModel<String> model = new DefaultListModel<>();
        JList<String> list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFocusable(false);
        list.setCellRenderer((values, value, index, selected, focus) -> {
            WrappedText text = new WrappedText(value, 560);
            text.setOpaque(true);
            text.setBackground(selected ? values.getSelectionBackground() : values.getBackground());
            text.setForeground(selected ? values.getSelectionForeground() : values.getForeground());
            return text;
        });
        JScrollPane scroll = new JScrollPane(list);
        JPopupMenu popup = new JPopupMenu();
        popup.setFocusable(false);
        popup.add(scroll);
        boolean[] applying = {false};
        Object[] cache = {null, List.<Candidate>of()};

        Supplier<List<Candidate>> current = () -> {
            String body = json.get();
            if (!Objects.equals(body, cache[0])) {
                cache[0] = body;
                cache[1] = candidates(body);
            }
            @SuppressWarnings("unchecked") List<Candidate> result = (List<Candidate>) cache[1];
            return result;
        };
        Runnable refresh = () -> {
            Dialect active = dialect.get();
            if (active == null || !field.isShowing() || !field.isEnabled()) {
                popup.setVisible(false);
                return;
            }
            List<String> matches = filter(current.get(), active, field.getText());
            if (matches.isEmpty()) {
                popup.setVisible(false);
                return;
            }
            model.clear();
            model.addAll(matches);
            list.setSelectedIndex(0);
            list.setVisibleRowCount(Math.min(10, matches.size()));
            scroll.setPreferredSize(new Dimension(Math.max(field.getWidth(), 420),
                    list.getPreferredScrollableViewportSize().height + 4));
            popup.pack();
            if (!popup.isVisible()) popup.show(field, 0, field.getHeight());
            else popup.revalidate();
        };
        Runnable accept = () -> {
            String selected = list.getSelectedValue();
            popup.setVisible(false);
            if (selected == null) return;
            applying[0] = true;
            try {
                field.setText(pathOf(selected));
            } finally {
                applying[0] = false;
            }
        };

        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { changed(); }
            @Override public void removeUpdate(DocumentEvent event) { changed(); }
            @Override public void changedUpdate(DocumentEvent event) { }
            private void changed() {
                if (!applying[0] && field.isFocusOwner()) SwingUtilities.invokeLater(refresh);
            }
        });
        field.addFocusListener(new FocusAdapter() {
            @Override public void focusLost(FocusEvent event) { popup.setVisible(false); }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                list.setSelectedIndex(list.locationToIndex(event.getPoint()));
                accept.run();
                field.requestFocusInWindow();
            }
        });

        bind(field, KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, InputEvent.CTRL_DOWN_MASK), "jsonPathComplete",
                null, refresh);
        bind(field, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "jsonPathDown", popup,
                () -> list.setSelectedIndex(Math.min(model.size() - 1, list.getSelectedIndex() + 1)));
        bind(field, KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), "jsonPathUp", popup,
                () -> list.setSelectedIndex(Math.max(0, list.getSelectedIndex() - 1)));
        bind(field, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "jsonPathAccept", popup, accept);
        bind(field, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "jsonPathClose", popup,
                () -> popup.setVisible(false));
        list.addListSelectionListener(event -> list.ensureIndexIsVisible(list.getSelectedIndex()));
        String tip = Objects.requireNonNullElse(field.getToolTipText(), "");
        field.setToolTipText((tip.isEmpty() ? "" : tip + " ") + "Ctrl+Space lists paths from the sample JSON body.");
    }

    /** Binds a key; when {@code popup} is given the key only acts while it is open, else the old binding runs. */
    private static void bind(JTextField field, KeyStroke key, String name, JPopupMenu popup, Runnable action) {
        Object previousKey = field.getInputMap(JComponent.WHEN_FOCUSED).get(key);
        Action previous = previousKey == null ? null : field.getActionMap().get(previousKey);
        field.getInputMap(JComponent.WHEN_FOCUSED).put(key, name);
        field.getActionMap().put(name, new AbstractAction() {
            @Override
            public boolean isEnabled() {
                // Disabled lets the key reach the dialog (Escape closes, Enter hits the default button).
                return popup == null || popup.isVisible() || (previous != null && previous.isEnabled());
            }

            @Override
            public void actionPerformed(ActionEvent event) {
                if (popup == null || popup.isVisible()) action.run();
                else previous.actionPerformed(event);
            }
        });
    }
}
