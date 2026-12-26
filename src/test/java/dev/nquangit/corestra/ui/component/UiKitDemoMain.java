package dev.nquangit.corestra.ui.component;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.List;
import java.util.function.Consumer;

/**
 * Manual check of the overlay/editor kit without Burp: {@code mvn test-compile} then run this class from the IDE
 * (test classpath). Pass {@code dark} as the first argument to try the FlatLaf-less dark fallbacks via
 * {@code Panel.background}.
 */
public final class UiKitDemoMain {
    private UiKitDemoMain() {
    }

    /** One retry-like condition row for the demo. */
    record Cond(int group, String source, String operator, String value) {
        Cond withGroup(int g) {
            return new Cond(g, source, operator, value);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            if (args.length > 0 && args[0].equals("dark")) {
                UIManager.put("Panel.background", new java.awt.Color(0x2B2D30));
                UIManager.put("Label.foreground", new java.awt.Color(0xDFE1E5));
                UIManager.put("TextField.background", new java.awt.Color(0x1E1F22));
            }
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("Drawer", drawerDemo());
            tabs.addTab("Chips & Regex", fieldsDemo());
            tabs.addTab("ConditionGroups", new JScrollPane(conditionsDemo()));
            OverlayHost host = new OverlayHost(tabs);
            host.setTabs(tabs);
            JFrame frame = new JFrame("Corestra UI kit demo");
            frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            frame.setContentPane(host);
            frame.setSize(1280, 720);
            frame.setLocationRelativeTo(null);
            UiPolish.apply(host);
            frame.setVisible(true);
        });
    }

    private static JComponent drawerDemo() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton open = StyledButton.primary("Open Corp SSO drawer");
        JLabel status = new JLabel(" ");
        open.addActionListener(e -> {
            JTextField name = new JTextField("Corp SSO", 20);
            JPanel general = form("Name", name, "Login flow", new JComboBox<>(new String[]{"SSO login", "Key exchange"}));
            JPanel injection = form("Header", new JTextField("Authorization", 20), "Value", new JTextField("Bearer {{auth.token}}", 20));
            JPanel live = form("Resend methods", ChipField.toggle(List.of("GET", "HEAD", "OPTIONS", "POST", "PUT", "PATCH", "DELETE")),
                    "Never re-login paths", new RegexField(30));
            Drawer.open(open, new Drawer.Spec("Corp SSO")
                    .header(StyledButton.neutral("▶ Test login as…"))
                    .sections(List.of(
                            new Drawer.Section("Setup", "General", null, general),
                            new Drawer.Section("Setup", "Injection", () -> "3", injection),
                            new Drawer.Section("Live traffic", "Re-login & resend", null, live)))
                    .footerText("Saved automatically · Esc to close")
                    .onCloseRequest(() -> {
                        boolean ok = !name.getText().isBlank();
                        status.setText(ok ? "Closed" : "Name is required — drawer kept open");
                        return ok;
                    }));
        });
        panel.add(open);
        panel.add(status);
        return panel;
    }

    private static JComponent fieldsDemo() {
        ChipField methods = ChipField.toggle(List.of("GET", "HEAD", "OPTIONS", "POST", "PUT", "PATCH", "DELETE"))
                .casing(ChipValues.Case.UPPER);
        methods.setValues(List.of("GET", "HEAD", "OPTIONS"));
        ChipField origins = ChipField.free("Type an origin, then Enter")
                .suggestions(() -> List.of("https://api.corp.local", "https://sso.corp.local", "https://cdn.corp.local"))
                .validator(v -> v.startsWith("https://") || v.startsWith("http://") ? null : "An origin starts with http:// or https://");
        origins.setValues(List.of("https://api.corp.local"));
        JLabel out = new JLabel(" ");
        Consumer<List<String>> show = v -> out.setText(methods.getValues() + " · " + origins.getValues());
        methods.addChangeListener(show);
        origins.addChangeListener(show);
        RegexField regex = new RegexField(40);
        regex.setText("(?i)(log|sign)[-_]?(out|off)|revoke");
        regex.setSamples(() -> List.of("/api/logout", "/api/orders/42", "/oauth/revoke", "/Sign-Off?next=/", "/api/profile"));
        JPanel tester = new JPanel(new BorderLayout());
        tester.setBorder(BorderFactory.createTitledBorder("RegexTester alone"));
        tester.add(new RegexTester(null, List.of("GET /a", "POST /b")));
        JPanel p = form("Methods", methods, "Extra origins", origins, "Paths regex", regex, "Values", out);
        JPanel all = new JPanel(new BorderLayout());
        all.add(p, BorderLayout.NORTH);
        all.add(tester, BorderLayout.CENTER);
        return all;
    }

    private static ConditionGroups<Cond> conditionsDemo() {
        ConditionGroups<Cond> editor = new ConditionGroups<Cond>(Cond::group, Cond::withGroup, (row, edited) -> {
            JPanel line = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            line.setOpaque(false);
            JComboBox<String> source = new JComboBox<>(new String[]{"Status code", "Header", "Body"});
            source.setSelectedItem(row.source());
            JComboBox<String> op = new JComboBox<>(new String[]{"equals", "is one of", "contains", "exists"});
            op.setSelectedItem(row.operator());
            JTextField value = new JTextField(row.value(), 14);
            Runnable fire = () -> edited.accept(new Cond(row.group(), (String) source.getSelectedItem(),
                    (String) op.getSelectedItem(), value.getText()));
            source.addActionListener(e -> fire.run());
            op.addActionListener(e -> fire.run());
            value.addActionListener(e -> fire.run());
            line.add(source);
            line.add(op);
            line.add(value);
            return line;
        }, () -> new Cond(1, "Status code", "equals", ""))
                .caption("Retry when any group matches · all conditions in a group must match")
                .maxGroups(20)
                .presets(List.of(new ConditionGroups.Preset<>("Rate limited (429)",
                        () -> List.of(new Cond(1, "Status code", "equals", "429")))));
        editor.setRows(List.of(new Cond(1, "Status code", "equals", "429"),
                new Cond(2, "Status code", "is one of", "502 503 504"), new Cond(2, "Header", "exists", "Retry-After"),
                new Cond(3, "Body", "contains", "rate limit")));
        editor.addChangeListener(rows -> System.out.println(rows));
        editor.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        return editor;
    }

    private static JPanel form(Object... labelsAndFields) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;
        for (int i = 0; i < labelsAndFields.length; i += 2) {
            c.gridy = i / 2;
            c.gridx = 0;
            c.weightx = 0;
            c.fill = GridBagConstraints.NONE;
            p.add(new JLabel((String) labelsAndFields[i]), c);
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            p.add((JComponent) labelsAndFields[i + 1], c);
        }
        c.gridy++;
        c.weighty = 1;
        p.add(new JPanel(), c);
        return p;
    }
}
