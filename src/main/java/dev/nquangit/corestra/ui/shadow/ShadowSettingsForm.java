package dev.nquangit.corestra.ui.shadow;

import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.manual.ManualIgnoreRules;
import dev.nquangit.corestra.shadow.ShadowConfig;
import dev.nquangit.corestra.ui.component.ActorAvatar;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.ChipValues;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.InlineMessage;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.SaveBar;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.SwitchBox;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UnsavedChanges;
import dev.nquangit.corestra.ui.component.WidthTrackingPanel;
import dev.nquangit.corestra.ui.component.WrapLayout;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.ui.manual.ManualIgnoreRulesDialog;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Shadow settings with an explicit Save: actors, tools, scope, methods (unsafe ones confirmed), skip rules, ignore
 * rules and throttle values. "On" is not here: the view's switch saves it at once.
 */
public final class ShadowSettingsForm extends JPanel {
    /** Auth Profile details needed by Shadow settings without exposing repository objects to the view. */
    public record Actor(String id, String name, String role, boolean enabled, boolean anonymous) { }

    static final List<String> TOOLS = List.of("PROXY", "REPEATER", "INTRUDER", "SCANNER", "TARGET", "EXTENSIONS");

    private final Supplier<ShadowConfig> load;
    private final Consumer<ShadowConfig> save;
    private final Supplier<List<Actor>> actors;
    private final JPanel actorBoxes = new JPanel();
    private final Map<String, JCheckBox> actorChecks = new LinkedHashMap<>();
    private final Map<String, Actor> actorDetails = new LinkedHashMap<>();
    private final ChipField toolChips = ChipField.toggle(TOOLS.stream().map(ShadowSettingsForm::toolLabel).toList());
    private final ChipField methodChips = ChipField.toggle(ShadowConfig.ALL_METHODS).casing(ChipValues.Case.UPPER);
    private final SegmentedControl<ShadowConfig.Scope> scope = new SegmentedControl<ShadowConfig.Scope>()
            .addSegment(ShadowConfig.Scope.BURP, "Burp's target scope", "Requests in Burp's target scope")
            .addSegment(ShadowConfig.Scope.HOSTS, "These hosts", "Only the hosts listed here");
    private final JLabel actorCount = new JLabel();
    private List<String> methodsBefore = List.of();
    private final ChipField hosts = ChipField.free("Type a host, then Enter; *.example.com includes subdomains");
    private final ChipField skipExtensions = ChipField.free("Type a file extension to skip, then Enter");
    private final ChipField skipTypes = ChipField.free("Type a response content type prefix to skip, then Enter");
    private final JLabel ignoreSummary = new JLabel();
    private final JSpinner dedupe = new JSpinner(new SpinnerNumberModel(60, 0, ShadowConfig.MAX_DEDUPE_SECONDS, 10));
    private final JSpinner queue = new JSpinner(new SpinnerNumberModel(200, 1, ShadowConfig.MAX_QUEUE, 50));
    private final JSpinner concurrency = new JSpinner(new SpinnerNumberModel(2, 1, ShadowConfig.MAX_CONCURRENCY, 1));
    private final JSpinner hostDelay = new JSpinner(new SpinnerNumberModel(250, 0, ShadowConfig.MAX_HOST_DELAY_MILLIS, 50));
    private List<ManualIgnoreRules.Rule> ignoreRules = List.of();
    private List<String> actorOrder = List.of();
    private ShadowConfig shown;
    private final InlineMessage errorMessage = new InlineMessage(UiPalette.Tone.BAD, "", null, null);
    private final SaveBar saveBar = new SaveBar(this, this::reload, this::saveChanges);

    ShadowSettingsForm(Supplier<ShadowConfig> load, Consumer<ShadowConfig> save, Supplier<List<Actor>> actors) {
        super(new BorderLayout());
        this.load = load;
        this.save = save;
        this.actors = actors;
        scope.addChangeListener(value -> hosts.setEnabled(value == ShadowConfig.Scope.HOSTS));
        toolChips.addChangeListener(values -> saveImmediate(null, selectedTools(), null));
        methodChips.addChangeListener(this::methodsChanged);
        actorBoxes.setLayout(new BoxLayout(actorBoxes, BoxLayout.Y_AXIS));

        JPanel form = new JPanel(new GridBagLayout());
        int row = 0;
        row = header(form, row, "Actors", "Each request is replayed once per actor switched on, in this order (at most "
                + ShadowConfig.MAX_ACTORS + "). Anonymous profiles send it with the auth removed.");
        row = add(form, row, "Replay as", actorBoxes, null);
        row = header(form, row, "Which requests", null);
        row = add(form, row, "Traffic from", toolChips, null);
        JPanel scopeRow = new JPanel(new BorderLayout(6, 0));
        scopeRow.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0)); // in line with the chip rows
        scopeRow.add(scope, BorderLayout.WEST);
        scopeRow.add(hosts, BorderLayout.CENTER);
        row = add(form, row, "Scope", scopeRow, null);
        row = add(form, row, "Methods", methodChips, "Methods other than GET, HEAD and OPTIONS replay "
                + "requests that may change data, once per actor.");
        row = add(form, row, "Skip extensions", skipExtensions, null);
        row = add(form, row, "Skip content types", skipTypes, "Response Content-Type prefixes.");
        JButton editIgnore = StyledButton.neutral("Edit ignore rules…");
        editIgnore.addActionListener(e -> ManualIgnoreRulesDialog.show(this, new ShadowConfig(false, List.of(), null, null,
                        null, null, null, null, ignoreRules, 0, 0, 0, 0).comparison().rules(), new int[0],
                "Shadow · Ignore rules (project)", "Ignored fields do not count when a replay is compared with the original.")
                .ifPresent(rules -> { ignoreRules = rules; ignoreSummary.setText(ignoreText()); }));
        JPanel ignoreRow = flow(List.of(ignoreSummary, editIgnore));
        row = header(form, row, "Compare and throttle", null);
        row = add(form, row, "Compare", ignoreRow, "Same as original = same status and equal body after these rules "
                + "(Manual Testing Compare format).");
        row = add(form, row, "Dedupe", flow(List.of(new JLabel("Same request once per"), dedupe, new JLabel("s"))), null);
        row = add(form, row, "Queue", flow(List.of(queue, new JLabel("waiting at most ·"), concurrency, new JLabel("at once ·"), hostDelay,
                new JLabel("ms between sends to a host"))), "A full queue drops new requests and counts them.");
        GridBagConstraints filler = new GridBagConstraints();
        filler.gridy = row;
        filler.weighty = 1;
        form.add(Box.createGlue(), filler);

        JPanel page = new WidthTrackingPanel(new BorderLayout());
        page.add(form, BorderLayout.CENTER);
        JScrollPane scroll = new JScrollPane(page);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.CENTER);
        errorMessage.setVisible(false);
        JPanel south = new JPanel(new BorderLayout(0, 4));
        south.add(errorMessage, BorderLayout.CENTER);
        south.add(saveBar, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);
        saveBar.refreshWhileShown(this::refreshSaveState);
        reload();
    }

    /** Shows the stored settings and the current Auth Profiles (drops unsaved edits). */
    void reload() {
        shown = load.get();
        actorChecks.clear();
        actorDetails.clear();
        actorBoxes.removeAll();
        List<String> order = new ArrayList<>(shown.actors());
        for (Actor actor : actors.get()) {
            actorDetails.put(actor.id(), actor);
            if (!order.contains(actor.id())) order.add(actor.id());
        }
        List<String> present = new ArrayList<>();
        for (String id : order) {
            SwitchBox box = new SwitchBox("", shown.actors().contains(id));
            if (!actorDetails.containsKey(id) && !box.isSelected()) continue;
            box.addActionListener(e -> actorChanged(box));
            actorChecks.put(id, box);
            present.add(id);
        }
        actorOrder = new ArrayList<>(present);
        renderActors();
        updateActorCount();
        toolChips.setValues(TOOLS.stream().filter(shown.tools()::contains).map(ShadowSettingsForm::toolLabel).toList());
        methodChips.setValues(shown.methods());
        methodsBefore = methodChips.getValues();
        scope.setSelected(shown.scope());
        hosts.setEnabled(shown.scope() == ShadowConfig.Scope.HOSTS);
        hosts.setValues(shown.hosts());
        skipExtensions.setValues(shown.skipExtensions());
        skipTypes.setValues(shown.skipContentTypes());
        ignoreRules = shown.ignoreRules();
        ignoreSummary.setText(ignoreText());
        UnsavedChanges.show(dedupe, shown.dedupeSeconds());
        UnsavedChanges.show(queue, shown.queueSize());
        UnsavedChanges.show(concurrency, shown.concurrency());
        UnsavedChanges.show(hostDelay, shown.hostDelayMillis());
        showError("");
        refreshSaveState();
        actorBoxes.revalidate();
        actorBoxes.repaint();
    }

    /** The settings as edited ("on" as stored). */
    ShadowConfig edited() {
        List<String> chosen = actorOrder.stream().filter(id -> actorChecks.get(id).isSelected()).toList();
        List<String> tools = selectedTools();
        List<String> methods = selectedMethods();
        return new ShadowConfig(load.get().enabled(), chosen, tools, scope.getSelected() == ShadowConfig.Scope.HOSTS
                ? ShadowConfig.Scope.HOSTS : ShadowConfig.Scope.BURP, hosts.getValues(), methods,
                skipExtensions.getValues(), skipTypes.getValues(), ignoreRules, (Integer) dedupe.getValue(),
                (Integer) queue.getValue(), (Integer) concurrency.getValue(), (Integer) hostDelay.getValue());
    }

    boolean dirty() {
        return shown != null && (numbers().values().stream().anyMatch(UnsavedChanges::typing)
                || !edited().withEnabled(false).equals(shown.withEnabled(false)));
    }

    private Map<String, JSpinner> numbers() {
        return Map.of("Dedupe", dedupe, "Queue, waiting", queue, "Queue, at once", concurrency, "Queue, ms between sends", hostDelay);
    }

    private void refreshSaveState() {
        if (!dirty()) saveBar.saved("Saved · actors, traffic and methods save as you switch them");
        else if (errorMessage.isVisible()) saveBar.invalid("Not saved: fix the error above");
        else saveBar.edited("Not saved: replays still use the saved settings");
    }

    /** Says what stops a save (or switching Shadow replay on) until it is put right; empty = nothing. */
    void showError(String text) {
        errorMessage.setMessage(text);
        errorMessage.setVisible(!text.isEmpty());
    }

    private boolean refuse(String why, JComponent field) {
        showError(why);
        refreshSaveState();
        field.requestFocusInWindow();
        return false;
    }

    /** Validates and saves; returns whether the settings are stored now. */
    boolean saveChanges() {
        for (Map.Entry<String, JSpinner> number : numbers().entrySet()) {
            try {
                number.getValue().commitEdit();
            } catch (java.text.ParseException invalid) {
                JTextField text = ((JSpinner.DefaultEditor) number.getValue().getEditor()).getTextField();
                SpinnerNumberModel range = (SpinnerNumberModel) number.getValue().getModel();
                return refuse(number.getKey() + ": \"" + text.getText() + "\" is not a number from " + range.getMinimum() + " to "
                        + range.getMaximum() + ".", text);
            }
        }
        ShadowConfig next = edited();
        if (actorChecks.values().stream().filter(JCheckBox::isSelected).count() > ShadowConfig.MAX_ACTORS) {
            return refuse("Switch on at most " + ShadowConfig.MAX_ACTORS + " actors.", actorBoxes);
        }
        if (next.scope() == ShadowConfig.Scope.HOSTS && next.hosts().isEmpty()) {
            return refuse("Scope: add at least one host, or use Burp's target scope.", hosts);
        }
        save.accept(next);
        shown = next;
        CorestraLog.info(CorestraLog.Area.SHADOW, "Settings", "Shadow settings saved", CorestraLog.details(
                "Actors", next.actors().size(), "Tools", String.join(", ", next.tools()),
                "Methods", String.join(", ", next.methods()), "Scope", next.scope() == ShadowConfig.Scope.HOSTS
                        ? String.join(", ", next.hosts()) : "Burp target scope"));
        showError("");
        refreshSaveState();
        return true;
    }

    private void methodsChanged(List<String> now) {
        for (String method : now) {
            if (methodsBefore.contains(method) || ShadowConfig.SAFE_METHODS.contains(method)) continue;
            if (!MessageDialogs.confirm(this, "Replaying " + method + " sends every captured " + method
                    + " request again, once per actor. It may create, change or delete data on the target. Replay " + method
                    + " requests?", "Shadow · Replay " + method, "Replay " + method, "Keep off")) {
                methodChips.setValues(methodsBefore);
                return;
            }
        }
        methodsBefore = methodChips.getValues();
        saveImmediate(null, null, selectedMethods());
    }

    /** One actor: avatar, name, role, status, order controls and switch. */
    private JPanel actorRow(String id, int index, SwitchBox box) {
        Actor actor = actorDetails.getOrDefault(id, new Actor(id, "(deleted profile)", "", true, false));
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
        String role = actor.role() == null ? "" : actor.role();
        JLabel label = new JLabel(actor.name(), actor.anonymous() ? ActorAvatar.anonymous(20)
                : ActorAvatar.person(actor.name(), role.isBlank() ? actor.name() : role, 20),
                SwingConstants.LEADING);
        label.setIconTextGap(8);
        JPanel identity = flow(List.of(label));
        if (!role.isBlank()) {
            JLabel roleLabel = new JLabel(role);
            roleLabel.setForeground(UiPalette.muted());
            identity.add(roleLabel);
        }
        if (!actor.enabled()) identity.add(new StatusPill("off", UiPalette.Tone.MUTED));
        box.setName(actor.name());
        box.getAccessibleContext().setAccessibleName("Replay as " + actor.name());
        JButton up = StyledButton.icon("↑", "Move " + actor.name() + " up");
        JButton down = StyledButton.icon("↓", "Move " + actor.name() + " down");
        up.setEnabled(index > 0);
        down.setEnabled(index + 1 < actorOrder.size());
        up.addActionListener(e -> moveActor(id, -1));
        down.addActionListener(e -> moveActor(id, 1));
        JPanel actions = flow(List.of(up, down, box));
        row.add(identity, BorderLayout.CENTER);
        row.add(actions, BorderLayout.EAST);
        row.setMaximumSize(new Dimension(420, row.getPreferredSize().height));
        row.setAlignmentX(LEFT_ALIGNMENT);
        return row;
    }

    private void actorChanged(JCheckBox box) {
        if (box.isSelected() && actorChecks.values().stream().filter(JCheckBox::isSelected).count() > ShadowConfig.MAX_ACTORS) {
            box.setSelected(false);
            Toast.info(this, "At most " + ShadowConfig.MAX_ACTORS + " actors");
            updateActorCount();
            return;
        }
        updateActorCount();
        showError("");
        renderActors(); // an Anonymous row comes and goes with its switch
        saveImmediate(selectedActors(), null, null);
    }

    private void moveActor(String id, int delta) {
        int from = actorOrder.indexOf(id);
        int to = from + delta;
        if (from < 0 || to < 0 || to >= actorOrder.size()) return;
        Collections.swap(actorOrder, from, to);
        renderActors();
        saveImmediate(selectedActors(), null, null);
    }

    private void renderActors() {
        actorBoxes.removeAll();
        List<String> anonymousOff = new ArrayList<>(); // one per Auth Provider: only the ones in use get a row
        for (int i = 0; i < actorOrder.size(); i++) {
            String id = actorOrder.get(i);
            if (actorDetails.containsKey(id) && actorDetails.get(id).anonymous() && !actorChecks.get(id).isSelected()) {
                anonymousOff.add(id);
                continue;
            }
            actorBoxes.add(actorRow(id, i, (SwitchBox) actorChecks.get(id)));
        }
        if (actorOrder.isEmpty()) actorBoxes.add(new JLabel("No Auth Profiles yet: create them under Authentication."));
        else actorBoxes.add(actorCount);
        if (!anonymousOff.isEmpty()) {
            JButton add = StyledButton.neutral("Add Anonymous ▾");
            add.setToolTipText("Also send the request with an Auth Provider's auth removed");
            add.setAlignmentX(LEFT_ALIGNMENT);
            add.addActionListener(event -> {
                JPopupMenu menu = new JPopupMenu();
                for (String id : anonymousOff) {
                    JMenuItem item = new JMenuItem(ChooserPopup.clip(actorDetails.get(id).name(), 60));
                    item.addActionListener(picked -> actorChecks.get(id).doClick());
                    menu.add(item);
                }
                menu.show(add, 0, add.getHeight());
            });
            actorBoxes.add(add);
        }
        actorBoxes.revalidate();
        actorBoxes.repaint();
    }

    private List<String> selectedActors() {
        return actorOrder.stream().filter(id -> actorChecks.get(id).isSelected()).toList();
    }

    private List<String> selectedTools() {
        return TOOLS.stream().filter(tool -> toolChips.getValues().contains(toolLabel(tool))).toList();
    }

    private List<String> selectedMethods() {
        return ShadowConfig.ALL_METHODS.stream().filter(methodChips.getValues()::contains).toList();
    }

    private void saveImmediate(List<String> actorValues, List<String> toolValues, List<String> methodValues) {
        ShadowConfig current = load.get();
        ShadowConfig next = new ShadowConfig(current.enabled(), actorValues == null ? current.actors() : actorValues,
                toolValues == null ? current.tools() : toolValues, current.scope(), current.hosts(),
                methodValues == null ? current.methods() : methodValues, current.skipExtensions(), current.skipContentTypes(),
                current.ignoreRules(), current.dedupeSeconds(), current.queueSize(), current.concurrency(), current.hostDelayMillis());
        save.accept(next);
        shown = next;
    }

    private void updateActorCount() {
        long on = actorChecks.values().stream().filter(JCheckBox::isSelected).count();
        actorCount.setText(on + " of at most " + ShadowConfig.MAX_ACTORS + " on");
        actorCount.setForeground(on > ShadowConfig.MAX_ACTORS ? UiPalette.Tone.BAD.foreground() : UiPalette.muted());
    }

    private static int header(JPanel form, int row, String title, String description) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = row;
        c.gridwidth = 2;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(row == 0 ? 6 : 14, 10, 0, 10);
        form.add(Section.header(title, description), c);
        return row + 1;
    }

    private String ignoreText() {
        return ignoreRules.size() + " project rule" + (ignoreRules.size() == 1 ? "" : "s") + " + built-ins (timestamps, ids, CSRF)";
    }

    private static String toolLabel(String tool) {
        return tool.charAt(0) + tool.substring(1).toLowerCase(java.util.Locale.ROOT);
    }

    private static JPanel flow(java.util.Collection<? extends JComponent> parts) {
        JPanel panel = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 0));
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
