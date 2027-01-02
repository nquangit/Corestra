package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.EmptyHint;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.http.transform.QrCodes;
import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.ActionEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * TOTP credentials of an Auth Profile: key → Base32 secret or otpauth URI, stored in the
 * profile's credentials as an otpauth URI. Codes are computed only while the tab is visible,
 * on a one-second Swing timer that stops as soon as the tab or dialog is hidden.
 */
final class TotpCredentialsPanel extends JPanel {
    private static final int KEY = 0;
    private static final int SECRET = 1;
    private static final int CODE = 2;
    private static final int EMPTY_TEMPLATE = 3;

    private final DefaultTableModel tableModel;
    private final JTable table;
    private final Timer ticker = new Timer(1000, event -> tick());
    private final Map<String, String> initialValues;
    private final RowActions actions;
    private final WrappedText inspector = new WrappedText("");
    private final Supplier<Image> clipboardImage;
    private final Consumer<String> showNonTotp;
    private String importStatus;
    private boolean live;

    TotpCredentialsPanel(Map<String, String> initialValues) {
        this(initialValues, text -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(text), null));
    }

    /** {@code clipboard} receives copied codes; tests pass a sink because headless has no system clipboard. */
    TotpCredentialsPanel(Map<String, String> initialValues, Consumer<String> clipboard) {
        this(initialValues, clipboard, TotpCredentialsPanel::systemClipboardImage, null);
    }

    TotpCredentialsPanel(Map<String, String> initialValues, Consumer<String> clipboard,
                         Supplier<Image> clipboardImage, Consumer<String> showNonTotp) {
        super(new BorderLayout(6, 6));
        this.clipboardImage = Objects.requireNonNull(clipboardImage, "clipboardImage");
        this.showNonTotp = showNonTotp == null ? this::showNonTotpText : showNonTotp;
        tableModel = new DefaultTableModel(new Object[]{"Key", "Secret (Base32 or otpauth:// URI)", "Current code", "Template"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return column == KEY || column == SECRET;
            }
        };
        table = AccessTables.table(tableModel, null);
        table.removeColumn(table.getColumnModel().getColumn(EMPTY_TEMPLATE));
        // Ctrl+C copies the code computed now, Ctrl+Shift+C the placeholder; the secret is never copied.
        UndoSlot removed = new UndoSlot();
        actions = RowActions.on(table).add("Add TOTP secret", this::addRow)
                .add("Import QR image…", this::importQrFile)
                .add("Paste QR image (Ctrl+V)", this::pasteQrImage)
                .copyReported("Copy code", false, row -> {
                    CodeCopy copy = codeCopy(text(row, SECRET), System.currentTimeMillis());
                    return new RowActions.Copied(copy.code(), copy.feedback());
                })
                .copyReported("Copy placeholder", true, row -> new RowActions.Copied(
                        text(row, KEY).isBlank() ? null : "{{totp:credentials." + text(row, KEY) + "}}", null))
                .remove(() -> AccessTables.removeSelected(table, removed, "TOTP secret", KEY)).undo(removed)
                .clearAll("TOTP secrets", this::clearAllRows).clipboard(clipboard);
        actions.install();
        table.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK), "paste");
        table.getActionMap().put("paste", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                pasteQrImage();
            }
        });
        this.initialValues = initialValues == null ? Map.of() : new LinkedHashMap<>(initialValues);
        this.initialValues.forEach((key, value) -> {
            boolean empty = Totp.isEmpty(value);
            tableModel.addRow(new Object[]{key, empty ? "" : value, "", empty});
        });
        add(actions.headerBar("TOTP secrets"), BorderLayout.NORTH);
        add(EmptyHint.wrap(table, "No TOTP secrets yet.", EmptyHint.action("+ Add TOTP secret", this::addRow),
                EmptyHint.action("Import QR image…", this::importQrFile),
                EmptyHint.action("Paste QR image", this::pasteQrImage)), BorderLayout.CENTER);
        JPanel footer = new JPanel(new BorderLayout(0, 4));
        footer.add(inspector, BorderLayout.NORTH);
        footer.add(new WrappedText("Select a row: Ctrl+C copies its current code, Ctrl+Shift+C its placeholder. "
                + "⋯ > Import QR image… or Ctrl+V pastes a screenshot of a QR code as a new row (or into a selected empty row). "
                + "Use {{totp:credentials.<key>}} in auth flow templates, or the totp transform on an "
                + "inject rule that reads credentials.<key>. Codes are generated at send time; this preview "
                + "only runs while the tab is open."), BorderLayout.CENTER);
        add(footer, BorderLayout.SOUTH);
        table.getSelectionModel().addListSelectionListener(event -> updateInspector());
        tableModel.addTableModelListener(event -> updateInspector());
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                updateTimer();
            }
        });
    }

    /** Starts or stops the live preview; the timer also requires the panel to be on screen. */
    void setLive(boolean live) {
        this.live = live;
        updateTimer();
    }

    /** Secrets as canonical otpauth URIs; an invalid secret is rejected with the key, never the value. */
    Map<String, String> values() {
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            String key = text(row, KEY);
            String secret = text(row, SECRET);
            if (key.isBlank()) {
                if (!secret.isBlank()) {
                    throw new IllegalArgumentException("TOTP row " + (row + 1) + " has a secret but no key");
                }
                continue;
            }
            if (values.containsKey(key)) {
                throw new IllegalArgumentException("TOTP key '" + key + "' is defined twice");
            }
            if (secret.isBlank() && Boolean.TRUE.equals(tableModel.getValueAt(row, EMPTY_TEMPLATE))) {
                values.put(key, Totp.EMPTY_URI);
                continue;
            }
            String stored = initialValues.get(key);
            if (!secret.isBlank() && stored != null && secret.equals(stored.strip())) {
                values.put(key, stored); // untouched stored value: never block an unrelated edit
                continue;
            }
            try {
                values.put(key, Totp.canonicalUri(secret));
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("TOTP secret '" + key + "' is invalid: " + exception.getMessage(),
                        exception);
            }
        }
        return values;
    }

    /** Every key with a row, also one whose secret is missing or invalid. */
    java.util.Set<String> keys() {
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        for (int row = 0; row < tableModel.getRowCount(); row++) keys.add(text(row, KEY));
        return keys;
    }

    /** Removes the row of {@code key} while it has no secret; returns whether one went. */
    boolean removeBlank(String key) {
        AccessTables.commit(table);
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            if (text(row, KEY).equals(key) && text(row, SECRET).isBlank()) {
                tableModel.removeRow(row);
                return true;
            }
        }
        return false;
    }

    /** Takes a credential from the Credentials page, or returns the reason it must stay there. */
    String take(String key, String secret) {
        if (key.isBlank()) return "TOTP key is required";
        boolean empty = secret.isBlank();
        if (!empty) {
            try {
                Totp.parse(secret);
            } catch (IllegalArgumentException invalid) {
                return "Not a TOTP secret: " + invalid.getMessage();
            }
        }
        AccessTables.commit(table);
        int emptyRow = -1;
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            if (!text(row, KEY).equals(key)) continue;
            if (!text(row, SECRET).isBlank()) return "TOTP already has a secret for " + key;
            if (emptyRow < 0) emptyRow = row;
        }
        if (emptyRow < 0) {
            tableModel.addRow(new Object[]{key, secret, "", empty});
        } else if (empty) {
            tableModel.setValueAt(true, emptyRow, EMPTY_TEMPLATE);
        } else {
            tableModel.setValueAt(secret, emptyRow, SECRET);
        }
        return null;
    }

    /** Display text for the code column. */
    static String codeLabel(String secret, long epochMillis) {
        if (secret == null || secret.isBlank()) {
            return "";
        }
        try {
            return Totp.code(secret, epochMillis) + "  (" + Totp.secondsRemaining(secret, epochMillis) + "s)";
        } catch (IllegalArgumentException exception) {
            return "Invalid: " + exception.getMessage();
        }
    }

    /** Code to put on the clipboard (null when there is none) and the feedback shown after copying. */
    record CodeCopy(String code, String feedback) {
    }

    /** Computes the code at copy time; a code about to roll over (3 s or less) is still copied, with a warning. */
    static CodeCopy codeCopy(String secret, long epochMillis) {
        if (secret == null || secret.isBlank()) {
            return new CodeCopy(null, "No secret on this row");
        }
        try {
            String code = Totp.code(secret, epochMillis);
            int remaining = Totp.secondsRemaining(secret, epochMillis);
            return new CodeCopy(code, remaining <= 3
                    ? "Copied, but it expires in " + remaining + "s"
                    : "Copied (" + remaining + "s left)");
        } catch (IllegalArgumentException exception) {
            return new CodeCopy(null, "Cannot copy: " + exception.getMessage());
        }
    }

    static String inspect(String secretOrUri) {
        if (secretOrUri == null || secretOrUri.isBlank()) return "";
        try {
            Totp.Params params = Totp.parse(secretOrUri);
            if (!Totp.isUri(secretOrUri)) {
                return "Base32 secret: " + params.digits() + " digits, " + params.periodSeconds()
                        + "s period, " + params.algorithm();
            }
            UriDetails details = uriDetails(secretOrUri);
            return "Issuer: " + shown(details.issuer()) + " · Account: " + shown(details.account())
                    + " · " + params.digits() + " digits · " + params.periodSeconds() + "s · "
                    + params.algorithm();
        } catch (IllegalArgumentException exception) {
            return "Invalid: " + exception.getMessage();
        }
    }

    String copyStatusText() {
        return actions.lastCopyFeedback();
    }

    String inspectorText() {
        return inspector.getText();
    }

    String secretAt(int row) {
        Object value = tableModel.getValueAt(row, SECRET);
        return value == null ? "" : value.toString();
    }

    /** Applies decoded QR text to the selected row when it has no secret yet, otherwise to a new row. */
    void applyDecoded(String text) {
        applyDecoded(text, selectedRowRef());
    }

    /** Last QR import feedback, also shown as a toast. */
    String importStatusText() {
        return importStatus;
    }

    /**
     * Stores a TOTP secret (otpauth URI or bare Base32) in {@code target}, a row captured when the import started,
     * when that row has no secret yet; otherwise in a new row with a unique key (a stored secret is never replaced). Other text is shown, never stored: values() would refuse to save it.
     */
    private void applyDecoded(String text, Object target) {
        if (!validTotp(text)) {
            showNonTotp.accept(text);
            feedback("QR text is not a TOTP secret; not stored");
            return;
        }
        AccessTables.commit(table);
        int modelRow = modelRowOf(target);
        if (modelRow >= 0 && !text(modelRow, SECRET).isEmpty()) modelRow = -1; // never replace a stored secret
        if (modelRow < 0) {
            modelRow = tableModel.getRowCount();
            tableModel.addRow(new Object[]{uniqueKey(suggestedKey(text)), text, ""});
        } else {
            if (text(modelRow, KEY).isEmpty()) tableModel.setValueAt(uniqueKey(suggestedKey(text)), modelRow, KEY);
            tableModel.setValueAt(text, modelRow, SECRET);
        }
        int viewRow = table.convertRowIndexToView(modelRow);
        table.setRowSelectionInterval(viewRow, viewRow);
        feedback("QR imported");
    }

    /** The selected row's backing vector: identity survives other rows being added or removed. */
    private Object selectedRowRef() {
        int viewRow = table.getSelectedRow();
        return viewRow < 0 ? null : tableModel.getDataVector().get(table.convertRowIndexToModel(viewRow));
    }

    private int modelRowOf(Object rowRef) {
        if (rowRef == null) return -1;
        var rows = tableModel.getDataVector();
        for (int row = 0; row < rows.size(); row++) {
            if (rows.get(row) == rowRef) return row;
        }
        return -1;
    }

    private void feedback(String text) {
        importStatus = text;
        Toast.show(table, text);
    }

    private void updateTimer() {
        if (live && isShowing()) {
            tick();
            ticker.start();
        } else {
            ticker.stop();
        }
    }

    private void tick() {
        if (!live || !isShowing()) {
            ticker.stop();
            return;
        }
        long now = System.currentTimeMillis();
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            String label = codeLabel(text(row, SECRET), now);
            if (!label.equals(tableModel.getValueAt(row, CODE))) {
                tableModel.setValueAt(label, row, CODE);
            }
        }
    }

    private void updateInspector() {
        int row = table.getSelectedRow();
        inspector.setText(row < 0 ? "" : inspect(text(table.convertRowIndexToModel(row), SECRET)));
    }

    private void importQrFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("Images (png, jpg, gif, bmp)",
                "png", "jpg", "jpeg", "gif", "bmp"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path file = chooser.getSelectedFile().toPath();
        decodeAsync(() -> decodeFile(file));
    }

    /** Reads and decodes an image file; the size cap is checked before the whole file is read. */
    static String decodeFile(Path file) {
        try {
            if (Files.size(file) > QrCodes.MAX_BYTES) {
                throw new IllegalArgumentException("image exceeds " + QrCodes.MAX_BYTES + " bytes");
            }
            return QrCodes.decode(Files.readAllBytes(file), false).getFirst();
        } catch (IOException exception) {
            throw new IllegalArgumentException("could not read image file", exception);
        }
    }

    void pasteQrImage() {
        decodeAsync(() -> {
            Image image = clipboardImage.get();
            if (image == null) throw new NoClipboardImageException();
            return QrCodes.decode(buffered(image), false).getFirst();
        });
    }

    private void decodeAsync(Callable<String> decoder) {
        Object target = selectedRowRef(); // the row selected now, not when a slow decode finishes
        importStatus = null;
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return decoder.call();
            }

            @Override
            protected void done() {
                try {
                    applyDecoded(get(), target);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    feedback("QR import failed: interrupted");
                } catch (ExecutionException exception) {
                    Throwable cause = exception.getCause();
                    if (cause instanceof NoClipboardImageException) {
                        feedback("Clipboard has no image");
                    } else {
                        String message = cause == null || cause.getMessage() == null || cause.getMessage().isBlank()
                                ? "unknown error" : cause.getMessage();
                        feedback("QR import failed: " + message);
                    }
                }
            }
        }.execute();
    }

    /** Shows decoded non-TOTP text in a selectable, copyable area. */
    private void showNonTotpText(String text) {
        JTextArea decoded = new JTextArea(text == null ? "" : text, 6, 60);
        decoded.setEditable(false);
        decoded.setLineWrap(true);
        JPanel content = new JPanel(new BorderLayout(0, 6));
        content.add(new WrappedText("The QR code does not contain a TOTP secret (an otpauth://totp URI or a Base32 "
                + "secret), so it was not stored. Decoded text (select to copy); the qrDecode transform reads any "
                + "QR code in flows:"), BorderLayout.NORTH);
        content.add(new JScrollPane(decoded), BorderLayout.CENTER);
        MessageDialogs.showMessageDialog(this, content, "QR code is not a TOTP secret", JOptionPane.WARNING_MESSAGE);
    }

    private static boolean validTotp(String text) {
        if (text == null || text.isBlank()) return false;
        try {
            Totp.parse(text);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private String suggestedKey(String text) {
        String issuer = Totp.isUri(text) ? uriDetails(text).issuer() : null;
        String key = issuer == null ? "" : issuer.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
        return key.isBlank() ? "otp" : key;
    }

    private String uniqueKey(String base) {
        String candidate = base;
        for (int suffix = 2; containsKey(candidate); suffix++) candidate = base + "_" + suffix;
        return candidate;
    }

    private boolean containsKey(String key) {
        for (int row = 0; row < tableModel.getRowCount(); row++) {
            if (text(row, KEY).equals(key)) return true;
        }
        return false;
    }

    private static UriDetails uriDetails(String value) {
        URI uri = URI.create(value.strip().replace(" ", "%20"));
        String path = uri.getRawPath();
        String label = decode(path == null ? "" : path.replaceFirst("^/", ""));
        int separator = label.indexOf(':');
        String labelIssuer = separator < 0 ? null : label.substring(0, separator);
        String account = separator < 0 ? label : label.substring(separator + 1);
        String issuer = null;
        boolean queryIssuer = false;
        if (uri.getRawQuery() != null) {
            for (String pair : uri.getRawQuery().split("&")) {
                int equals = pair.indexOf('=');
                if (decode(equals < 0 ? pair : pair.substring(0, equals)).equalsIgnoreCase("issuer")) {
                    issuer = decode(equals < 0 ? "" : pair.substring(equals + 1));
                    queryIssuer = true;
                }
            }
        }
        return new UriDetails(queryIssuer ? issuer : labelIssuer, account);
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private static String shown(String value) {
        if (value == null || value.isBlank()) return "(none)";
        return value;
    }

    private static Image systemClipboardImage() {
        try {
            var clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            return clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)
                    ? (Image) clipboard.getData(DataFlavor.imageFlavor) : null;
        } catch (UnsupportedFlavorException | IOException exception) {
            return null;
        }
    }

    static BufferedImage buffered(Image image) {
        if (image instanceof BufferedImage buffered) return buffered;
        int width = image.getWidth(null);
        int height = image.getHeight(null);
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("clipboard image is not ready");
        QrCodes.checkSize(width, height); // before allocating the ARGB copy
        BufferedImage buffered = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = buffered.createGraphics();
        graphics.drawImage(image, 0, 0, null);
        graphics.dispose();
        return buffered;
    }

    private void addRow() {
        AccessTables.commit(table);
        tableModel.addRow(new Object[]{"", "", ""});
        int row = table.convertRowIndexToView(tableModel.getRowCount() - 1);
        AccessTables.editNew(table, row, KEY);
    }

    private void clearAllRows() {
        AccessTables.commit(table);
        tableModel.setRowCount(0);
    }

    private String text(int row, int column) {
        Object value = AccessTables.liveValue(table, row, column);
        return value == null ? "" : value.toString().strip();
    }

    private record UriDetails(String issuer, String account) {
    }

    private static final class NoClipboardImageException extends RuntimeException {
    }
}
