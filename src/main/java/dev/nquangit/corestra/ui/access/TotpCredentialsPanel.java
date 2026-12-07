package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.http.transform.Totp;
import dev.nquangit.corestra.ui.component.RowActions;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.Timer;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.HierarchyEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * TOTP credentials of an Auth Profile: key → Base32 secret or otpauth URI, stored in the
 * profile's credentials as an otpauth URI. Codes are computed only while the tab is visible,
 * on a one-second Swing timer that stops as soon as the tab or dialog is hidden.
 */
final class TotpCredentialsPanel extends JPanel {
    private static final int KEY = 0;
    private static final int SECRET = 1;
    private static final int CODE = 2;

    private final DefaultTableModel tableModel;
    private final JTable table;
    private final Timer ticker = new Timer(1000, event -> tick());
    private final Map<String, String> initialValues;
    private final Consumer<String> clipboard;
    private final JButton copyButton = StyledButton.neutral("Copy code");
    private final JLabel copyStatus = new JLabel(" ");
    private final Timer copyStatusReset = new Timer(1500, event -> copyStatus.setText(" "));
    private boolean live;

    TotpCredentialsPanel(Map<String, String> initialValues) {
        this(initialValues, text -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(text), null));
    }

    /** {@code clipboard} receives copied codes; tests pass a sink because headless has no system clipboard. */
    TotpCredentialsPanel(Map<String, String> initialValues, Consumer<String> clipboard) {
        super(new BorderLayout(6, 6));
        this.clipboard = clipboard;
        tableModel = new DefaultTableModel(new Object[]{"Key", "Secret (Base32 or otpauth:// URI)", "Current code"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return column != CODE;
            }
        };
        table = AccessTables.table(tableModel, "Right-click to add a TOTP secret");
        RowActions.on(table).add("Add TOTP secret", this::addRow).item("Copy code", this::copySelectedCode)
                .separator().remove(this::removeSelectedRow)
                .clearAll("TOTP secrets", this::clearAllRows).install();
        // Ctrl+C on a row copies its current code; JTable's default copy would put the secret on the clipboard.
        table.getActionMap().put("copy", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                copySelectedCode();
            }
        });
        table.getActionMap().put("cut", table.getActionMap().get("copy")); // Ctrl+X / Shift+Delete too
        this.initialValues = initialValues == null ? Map.of() : Map.copyOf(initialValues);
        this.initialValues.forEach((key, value) -> tableModel.addRow(new Object[]{key, value, ""}));
        copyButton.setToolTipText("Copy the selected row's current code (Ctrl+C); the secret is never copied");
        copyButton.addActionListener(event -> copySelectedCode());
        copyButton.setEnabled(false);
        table.getSelectionModel().addListSelectionListener(event -> copyButton.setEnabled(table.getSelectedRow() >= 0));
        copyStatusReset.setRepeats(false);
        JPanel copyBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        copyBar.add(copyButton);
        copyBar.add(copyStatus);
        add(copyBar, BorderLayout.NORTH);
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(new WrappedText("Use {{totp:credentials.<key>}} in auth flow templates, or the totp transform on an "
                + "inject rule that reads credentials.<key>. Codes are generated at send time; this preview "
                + "only runs while the tab is open."), BorderLayout.SOUTH);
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
            String stored = initialValues.get(key);
            if (stored != null && secret.equals(stored.strip())) {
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

    /** Copies the selected row's code, computed now (never the secret or a stale preview). */
    void copySelectedCode() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return;
        }
        CodeCopy copy = codeCopy(text(table.convertRowIndexToModel(row), SECRET), System.currentTimeMillis());
        if (copy.code() != null) {
            clipboard.accept(copy.code());
        }
        copyStatus.setText(copy.feedback());
        copyStatusReset.restart();
    }

    String copyStatusText() {
        return copyStatus.getText();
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

    private void addRow() {
        AccessTables.commit(table);
        tableModel.addRow(new Object[]{"", "", ""});
        int row = table.convertRowIndexToView(tableModel.getRowCount() - 1);
        table.setRowSelectionInterval(row, row);
        table.editCellAt(row, KEY);
    }

    private void removeSelectedRow() {
        int row = table.getSelectedRow();
        if (row >= 0) {
            AccessTables.commit(table);
            tableModel.removeRow(table.convertRowIndexToModel(row));
        }
    }

    private void clearAllRows() {
        AccessTables.commit(table);
        tableModel.setRowCount(0);
    }

    private String text(int row, int column) {
        Object value = AccessTables.liveValue(table, row, column);
        return value == null ? "" : value.toString().strip();
    }
}
