package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.ui.component.UiPalette.Tone;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;

/**
 * Manual gallery of the shared UI kit, to eyeball light and dark without Burp: {@code mvn test-compile}, then run this
 * class from the IDE (or {@code java -cp target/classes:target/test-classes ...ComponentGalleryMain}). Not a test.
 */
public final class ComponentGalleryMain {
    private ComponentGalleryMain() {
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(ComponentGalleryMain::open);
    }

    private static void open() {
        JFrame frame = new JFrame("Corestra UI kit");
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        JCheckBox dark = new JCheckBox("Dark theme");
        dark.addActionListener(event -> {
            theme(dark.isSelected());
            frame.setContentPane(content(dark));
            SwingUtilities.updateComponentTreeUI(frame);
            frame.revalidate();
            frame.repaint();
        });
        theme(false);
        frame.setContentPane(content(dark));
        frame.setSize(new Dimension(1000, 720));
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    /** Rough Burp-like defaults: UiTheme.isDark reads Panel.background. */
    private static void theme(boolean dark) {
        Color panel = dark ? new Color(0x2B2B2B) : new Color(0xF0F0F0);
        Color text = dark ? new Color(0xDFE1E5) : new Color(0x1F2328);
        Color field = dark ? new Color(0x1E1F22) : Color.WHITE;
        for (String key : new String[]{"Panel.background", "CheckBox.background", "Viewport.background", "ScrollPane.background",
                "TableHeader.background", "PopupMenu.background", "MenuItem.background"}) UIManager.put(key, panel);
        for (String key : new String[]{"Label.foreground", "CheckBox.foreground", "Table.foreground", "TextArea.foreground",
                "TableHeader.foreground", "MenuItem.foreground"}) UIManager.put(key, text);
        for (String key : new String[]{"TextField.background", "Table.background", "List.background", "TextArea.background"}) {
            UIManager.put(key, field);
        }
        UIManager.put("Label.disabledForeground", dark ? new Color(0x9AA0A8) : new Color(0x646B75));
        UIManager.put("Separator.foreground", dark ? new Color(0x41444A) : new Color(0xD4D7DC));
        UIManager.put("Table.selectionBackground", UiPalette.selectionBackground());
        UIManager.put("Table.selectionForeground", text);
    }

    private static JComponent content(JCheckBox dark) {
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(dark);

        JPanel buttons = row();
        buttons.add(StyledButton.primary("▶ Run flow"));
        buttons.add(StyledButton.neutral("+ New Flow"));
        buttons.add(StyledButton.neutral("▶ Run step"));
        buttons.add(StyledButton.danger("Delete"));
        buttons.add(StyledButton.ghost("Reset"));
        buttons.add(StyledButton.icon("⋯", "More actions"));
        StyledButton disabled = StyledButton.primary("Disabled");
        disabled.setEnabled(false);
        buttons.add(disabled);
        StyledButton disabledNeutral = StyledButton.neutral("Disabled");
        disabledNeutral.setEnabled(false);
        buttons.add(disabledNeutral);

        JPanel segments = row();
        segments.add(new SegmentedControl<String>().addSegment("all", "All", null).addSegment("err", "Errors", null)
                .addSegment("warn", "Warn+", null).addSegment("info", "Info+", null));
        SegmentedControl<String> mode = new SegmentedControl<String>().addSegment("dry", "Dry run", null)
                .addSegment("live", "Live", null).addSegment("off", "Disabled", null);
        mode.setSegmentEnabled("off", false);
        segments.add(mode);

        JPanel pills = row();
        pills.add(new StatusPill("ALLOWED ✓", Tone.OK));
        pills.add(new StatusPill("BYPASS", Tone.BAD));
        pills.add(new StatusPill("CHANGED", Tone.WARN));
        pills.add(new StatusPill("RUNNING", Tone.INFO));
        pills.add(new StatusPill("SKIPPED", Tone.MUTED));

        DefaultTableModel model = new DefaultTableModel(new Object[][]{{"Login", "OK"}, {"Admin", "BAD"}, {"Export", "WARN"}},
                new Object[]{"Step", "Verdict"});
        JTable table = new JTable(model);
        table.getColumnModel().getColumn(1).setCellRenderer(StatusPill.renderer(
                value -> Tone.valueOf(String.valueOf(value)), String::valueOf));
        table.setRowHeight(26);
        RowActions actions = RowActions.on(table).add("Add rule", () -> Toast.success(table, "Added"))
                .edit(() -> Toast.info(table, "Edit")).remove(() -> model.removeRow(Math.max(0, table.getSelectedRow())))
                .install();
        JPanel tablePanel = new JPanel(new BorderLayout());
        tablePanel.add(actions.headerBar("Injection rules"), BorderLayout.NORTH);
        tablePanel.add(new JScrollPane(table), BorderLayout.CENTER);
        tablePanel.setPreferredSize(new Dimension(420, 150));

        JTable empty = new JTable(new DefaultTableModel(new Object[]{"Name", "Value"}, 0));
        JComponent emptyView = EmptyHint.wrap(empty, "No injection rules yet.",
                EmptyHint.action("+ Add rule", () -> { }), EmptyHint.action("Generate from flow", () -> { }));
        emptyView.setPreferredSize(new Dimension(420, 150));
        JPanel tables = new JPanel(new GridLayout(1, 2, 10, 0));
        tables.add(tablePanel);
        tables.add(emptyView);

        JPanel toasts = row();
        StyledButton plain = StyledButton.neutral("Toast");
        plain.addActionListener(event -> Toast.show(plain, "Plain message"));
        StyledButton ok = StyledButton.neutral("Success + Undo");
        ok.addActionListener(event -> Toast.show(ok, Tone.OK, "Copied {{auth.token}}", "Undo", () -> Toast.info(ok, "Undone")));
        StyledButton warn = StyledButton.neutral("Warn");
        warn.addActionListener(event -> Toast.warn(warn, "Proxy listener not running"));
        StyledButton error = StyledButton.neutral("Error");
        error.addActionListener(event -> Toast.error(error, "Login flow failed: status 500"));
        toasts.add(plain);
        toasts.add(ok);
        toasts.add(warn);
        toasts.add(error);

        JComponent page = Section.stack(
                Section.of("Buttons", "Primary is the one main action; others are bordered.", buttons),
                Section.of("Segmented control", "Left/Right move the selection.", segments),
                Section.of("Status pills", null, pills),
                Section.of("Record table, header bar and empty state", "Right-click or ⋯ opens the same menu.", tables),
                Section.of("Toasts", "Bottom-right of the window, up to three, hover pauses.", toasts));
        page.setBorder(BorderFactory.createEmptyBorder(0, 12, 12, 12));
        JPanel root = new JPanel(new BorderLayout());
        root.add(top, BorderLayout.NORTH);
        root.add(new JScrollPane(page), BorderLayout.CENTER);
        root.add(new JLabel(" "), BorderLayout.SOUTH);
        return root;
    }

    private static JPanel row() {
        return new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
    }
}
