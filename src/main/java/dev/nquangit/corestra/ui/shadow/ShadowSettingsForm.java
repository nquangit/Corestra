package dev.nquangit.corestra.ui.shadow;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.manual.ManualIgnoreRules;
import dev.nquangit.corestra.shadow.ShadowConfig;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.ui.manual.ManualIgnoreRulesDialog;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Shadow settings with an explicit Save: actors, tools, scope, methods (unsafe ones confirmed), skip rules, ignore
 * rules and throttle values. "On" is not here: the view's switch saves it at once.
 */
final class ShadowSettingsForm extends JPanel {
    static final List<String> TOOLS = List.of("PROXY", "REPEATER", "INTRUDER", "SCANNER", "TARGET", "EXTENSIONS");

    private final Supplier<ShadowConfig> load;
    private final Consumer<ShadowConfig> save;
    private final Supplier<Map<String, String>> actors;
    private final JPanel actorBoxes = new JPanel();
    private final Map<String, JCheckBox> actorChecks = new LinkedHashMap<>();
    private final Map<String, JCheckBox> toolChecks = new LinkedHashMap<>();
    private final Map<String, JCheckBox> methodChecks = new LinkedHashMap<>();
    private final JRadioButton burpScope = new JRadioButton("Burp's target scope");
    private final JRadioButton hostScope = new JRadioButton("These hosts:");
    private final JTextField hosts = new JTextField(30);
    private final JTextField skipExtensions = new JTextField(40);
    private final JTextField skipTypes = new JTextField(40);
    private final JLabel ignoreSummary = new JLabel();
    private final JSpinner dedupe = new JSpinner(new SpinnerNumberModel(60, 0, ShadowConfig.MAX_DEDUPE_SECONDS, 10));
    private final JSpinner queue = new JSpinner(new SpinnerNumberModel(200, 1, ShadowConfig.MAX_QUEUE, 50));
    private final JSpinner concurrency = new JSpinner(new SpinnerNumberModel(2, 1, ShadowConfig.MAX_CONCURRENCY, 1));
    private final JSpinner hostDelay = new JSpinner(new SpinnerNumberModel(250, 0, ShadowConfig.MAX_HOST_DELAY_MILLIS, 50));
    private List<ManualIgnoreRules.Rule> ignoreRules = List.of();
    private List<String> actorOrder = List.of();
    private ShadowConfig shown;

    ShadowSettingsForm(Supplier<ShadowConfig> load, Consumer<ShadowConfig> save, Supplier<Map<String, String>> actors) {
        super(new BorderLayout());
        this.load = load;
        this.save = save;
        this.actors = actors;
        ButtonGroup scope = new ButtonGroup();
        scope.add(burpScope);
        scope.add(hostScope);
        hosts.setToolTipText("Comma-separated; *.example.com also matches example.com and every subdomain");
        hostScope.addItemListener(e -> hosts.setEnabled(hostScope.isSelected()));
        for (String tool : TOOLS) toolChecks.put(tool, new JCheckBox(toolLabel(tool)));
        for (String method : ShadowConfig.ALL_METHODS) {
            JCheckBox box = new JCheckBox(method);
            if (!ShadowConfig.SAFE_METHODS.contains(method)) box.addActionListener(e -> confirmUnsafe(box, method));
            methodChecks.put(method, box);
        }
        actorBoxes.setLayout(new BoxLayout(actorBoxes, BoxLayout.Y_AXIS));

        JPanel form = new JPanel(new GridBagLayout());
        int row = 0;
        row = add(form, row, "Replay as", actorBoxes, "Each request is replayed once per ticked Auth Profile, in this order "
                + "(at most " + ShadowConfig.MAX_ACTORS + "). Anonymous profiles send it with the auth removed.");
        row = add(form, row, "Traffic from", flow(toolChecks.values()), null);
        JPanel scopeRow = flow(List.of(burpScope, hostScope));
        scopeRow.add(hosts);
        row = add(form, row, "Scope", scopeRow, null);
        row = add(form, row, "Methods", flow(methodChecks.values()), "Methods other than GET, HEAD and OPTIONS replay "
                + "requests that may change data, once per actor.");
        row = add(form, row, "Skip extensions", skipExtensions, null);
        row = add(form, row, "Skip content types", skipTypes, "Response Content-Type prefixes, comma-separated.");
        JButton editIgnore = StyledButton.neutral("Edit ignore rules…");
        editIgnore.addActionListener(e -> ManualIgnoreRulesDialog.show(this, new ShadowConfig(false, List.of(), null, null,
                        null, null, null, null, ignoreRules, 0, 0, 0, 0).comparison().rules(), new int[0],
                "Shadow · Ignore rules (project)", "Ignored fields do not count when a replay is compared with the original.")
                .ifPresent(rules -> { ignoreRules = rules; ignoreSummary.setText(ignoreText()); }));
        JPanel ignoreRow = flow(List.of(ignoreSummary, editIgnore));
        row = add(form, row, "Compare", ignoreRow, "Same as original = same status and equal body after these rules "
                + "(Manual Testing Compare format).");
        row = add(form, row, "Throttle", flow(List.of(new JLabel("Same request once per"), dedupe, new JLabel("s ·"),
                new JLabel("queue"), queue, new JLabel("·"), concurrency, new JLabel("at once ·"), hostDelay,
                new JLabel("ms between sends to a host"))), "A full queue drops new requests and counts them.");
        GridBagConstraints filler = new GridBagConstraints();
        filler.gridy = row;
        filler.weighty = 1;
        form.add(Box.createGlue(), filler);

        JButton saveButton = StyledButton.primary("Save");
        saveButton.addActionListener(e -> saveChanges());
        JButton revert = StyledButton.neutral("Revert");
        revert.addActionListener(e -> reload());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        buttons.add(saveButton);
        buttons.add(revert);
        JScrollPane scroll = new JScrollPane(form);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.CENTER);
        add(buttons, BorderLayout.SOUTH);
        reload();
    }

    /** Shows the stored settings and the current Auth Profiles (drops unsaved edits). */
    void reload() {
        shown = load.get();
        actorChecks.clear();
        actorBoxes.removeAll();
        List<String> order = new ArrayList<>(shown.actors());
        Map<String, String> names = actors.get();
        for (String id : names.keySet()) if (!order.contains(id)) order.add(id);
        List<String> present = new ArrayList<>();
        for (String id : order) {
            JCheckBox box = new JCheckBox(names.getOrDefault(id, "(deleted profile)"), shown.actors().contains(id));
            if (!names.containsKey(id) && !box.isSelected()) continue;
            actorChecks.put(id, box);
            actorBoxes.add(box);
            present.add(id);
        }
        if (present.isEmpty()) actorBoxes.add(new JLabel("No Auth Profiles yet: create them under Authentication."));
        actorOrder = present;
        toolChecks.forEach((tool, box) -> box.setSelected(shown.tools().contains(tool)));
        methodChecks.forEach((method, box) -> box.setSelected(shown.methods().contains(method)));
        (shown.scope() == ShadowConfig.Scope.HOSTS ? hostScope : burpScope).setSelected(true);
        hosts.setEnabled(hostScope.isSelected());
        hosts.setText(String.join(", ", shown.hosts()));
        skipExtensions.setText(String.join(", ", shown.skipExtensions()));
        skipTypes.setText(String.join(", ", shown.skipContentTypes()));
        ignoreRules = shown.ignoreRules();
        ignoreSummary.setText(ignoreText());
        dedupe.setValue(shown.dedupeSeconds());
        queue.setValue(shown.queueSize());
        concurrency.setValue(shown.concurrency());
        hostDelay.setValue(shown.hostDelayMillis());
        actorBoxes.revalidate();
        actorBoxes.repaint();
    }

    /** The settings as edited ("on" as stored). */
    ShadowConfig edited() {
        List<String> chosen = actorOrder.stream().filter(id -> actorChecks.get(id).isSelected()).toList();
        return new ShadowConfig(load.get().enabled(), chosen, ticked(toolChecks), hostScope.isSelected()
                ? ShadowConfig.Scope.HOSTS : ShadowConfig.Scope.BURP, split(hosts.getText()), ticked(methodChecks),
                split(skipExtensions.getText()), split(skipTypes.getText()), ignoreRules, (Integer) dedupe.getValue(),
                (Integer) queue.getValue(), (Integer) concurrency.getValue(), (Integer) hostDelay.getValue());
    }

    boolean dirty() {
        return shown != null && !edited().withEnabled(false).equals(shown.withEnabled(false));
    }

    /** Validates and saves; returns whether the settings are stored now. */
    boolean saveChanges() {
        ShadowConfig next = edited();
        if (actorChecks.values().stream().filter(JCheckBox::isSelected).count() > ShadowConfig.MAX_ACTORS) {
            MessageDialogs.showMessageDialog(this, "Tick at most " + ShadowConfig.MAX_ACTORS + " actors.", "Shadow",
                    JOptionPane.WARNING_MESSAGE);
            return false;
        }
        if (next.scope() == ShadowConfig.Scope.HOSTS && next.hosts().isEmpty()) {
            MessageDialogs.showMessageDialog(this, "Add at least one host, or use Burp's target scope.", "Shadow",
                    JOptionPane.WARNING_MESSAGE);
            return false;
        }
        save.accept(next);
        shown = next;
        CorestraLog.info(CorestraLog.Area.SHADOW, "Settings", "Shadow settings saved", CorestraLog.details(
                "Actors", next.actors().size(), "Tools", String.join(", ", next.tools()),
                "Methods", String.join(", ", next.methods()), "Scope", next.scope() == ShadowConfig.Scope.HOSTS
                        ? String.join(", ", next.hosts()) : "Burp target scope"));
        Toast.success(this, "Shadow settings saved");
        return true;
    }

    private void confirmUnsafe(JCheckBox box, String method) {
        if (!box.isSelected()) return;
        int answer = MessageDialogs.showConfirmDialog(this, "Replaying " + method + " sends every captured " + method
                + " request again, once per actor. It may create, change or delete data on the target. Replay " + method
                + " requests?", "Shadow · Replay " + method, JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) box.setSelected(false);
    }

    private String ignoreText() {
        return ignoreRules.size() + " project rule" + (ignoreRules.size() == 1 ? "" : "s") + " + built-ins (timestamps, ids, CSRF)";
    }

    private static List<String> ticked(Map<String, JCheckBox> boxes) {
        return boxes.entrySet().stream().filter(e -> e.getValue().isSelected()).map(Map.Entry::getKey).toList();
    }

    private static List<String> split(String text) {
        return Arrays.stream(text.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static String toolLabel(String tool) {
        return tool.charAt(0) + tool.substring(1).toLowerCase(java.util.Locale.ROOT);
    }

    private static JPanel flow(java.util.Collection<? extends JComponent> parts) {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        parts.forEach(panel::add);
        return panel;
    }

    private static int add(JPanel form, int row, String label, JComponent field, String note) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = row;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(8, 10, 0, 10);
        form.add(new JLabel(label), c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(4, 0, 0, 10);
        if (note == null) {
            form.add(field, c);
        } else {
            JPanel stack = new JPanel(new BorderLayout(0, 2));
            stack.add(field, BorderLayout.NORTH);
            stack.add(new WrappedText(note), BorderLayout.CENTER);
            form.add(stack, c);
        }
        return row + 1;
    }
}
