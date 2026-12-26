package dev.nquangit.corestra.ui.project;

import dev.nquangit.corestra.persistence.ProfileVariableConfig;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.ui.component.ChipField;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.SegmentedControl;
import dev.nquangit.corestra.ui.component.SwitchBox;
import dev.nquangit.corestra.ui.component.WrappedText;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.HierarchyEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** Project page "Variables": which live Burp traffic gets variables filled in. Saves at once. */
final class ProfileVariablesPage extends JPanel {
    static final String NAME = "Variables";
    private static final String REPEATER = "REPEATER";
    private static final String INTRUDER = "INTRUDER";

    private final ProjectSettingsRepository settings;
    private final Runnable saved;
    final ChipField tools = ChipField.toggle(List.of(REPEATER, INTRUDER)).labels(ChipField::titleCase);
    final JCheckBox proxy = new SwitchBox("Render variables in Proxy traffic");
    final ChipField proxyVariables = ChipField.toggle(Arrays.stream(ProfileVariableConfig.Variable.values()).map(Enum::name).toList())
            .labels(ChipField::titleCase);
    final SegmentedControl<ProfileVariableConfig.Scope> scope = new SegmentedControl<ProfileVariableConfig.Scope>()
            .addSegment(ProfileVariableConfig.Scope.BURP_TARGET_SCOPE, "Burp target scope", "Hosts in Burp's Target > Scope")
            .addSegment(ProfileVariableConfig.Scope.HOSTS, "These hosts", "Only the hosts listed below");
    final ChipField hosts = ChipField.free("Type a host, then Enter; *.example.com includes subdomains");
    private final JComponent hostsRow;
    private final JComponent limits;
    private final JComponent warning = new WrappedText("Any page or app using this proxy can ask for these values, "
            + "but only in requests to the hosts above.");
    private boolean loading;

    ProfileVariablesPage(ProjectSettingsRepository settings, Runnable saved) {
        super(new BorderLayout());
        this.settings = Objects.requireNonNull(settings, "settings");
        this.saved = Objects.requireNonNull(saved, "saved");
        hostsRow = new JPanel(new BorderLayout());
        hostsRow.add(hosts, BorderLayout.CENTER);
        limits = column(row(new JLabel("Render"), proxyVariables), new WrappedText("{{profile.alice.credentials.password}} needs both "
                + "Profile and Credentials. What is not picked is sent as written."), row(new JLabel("Only for"), scope), hostsRow, warning);
        add(Section.stack(
                Section.of("How to write one", "The value comes from that profile, whatever session the request uses.",
                        new WrappedText("{{profile.alice.auth.token}} and {{profile.alice.credentials.password}} read Auth Profile Alice, "
                                + "{{profile.alice-card.data.cardId}} Data Profile \"Alice card\", {{profile.api.session.token}} a standalone "
                                + "Session profile. Write names in lower case with - for spaces. Nothing logs in by itself; a "
                                + "missing value stops the request.")),
                Section.of("Burp tools", "Flowise and Manual Testing always fill them.",
                        row(new JLabel("Fill {{profile.*}} in requests from"), tools)),
                Section.of("Proxy", "For apps, scripts and tools that send through Burp's proxy. Off = every "
                                + "{{variable}} in Proxy traffic is sent as written. Injection rules are not affected.",
                        column(row(proxy), limits))), BorderLayout.NORTH);
        hosts.input().putClientProperty("JTextField.placeholderText", "Host, then Enter: api.example.com or *.example.com");
        tools.addChangeListener(values -> save());
        proxy.addActionListener(event -> save());
        proxyVariables.addChangeListener(values -> save());
        scope.addChangeListener(value -> save());
        hosts.addChangeListener(values -> save());
        addHierarchyListener(event -> { // the Sessions view has a switch for the same setting
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) reload();
        });
        reload();
    }

    /** Shows the stored settings. */
    void reload() {
        ProfileVariableConfig config = settings.load().profileVariables();
        loading = true;
        try {
            List<String> on = new ArrayList<>();
            if (config.repeater()) on.add(REPEATER);
            if (config.intruder()) on.add(INTRUDER);
            tools.setValues(on);
            proxy.setSelected(config.proxy());
            proxyVariables.setValues(config.proxyVariables().stream().map(Enum::name).toList());
            scope.setSelected(config.proxyScope());
            hosts.setValues(config.hosts());
        } finally {
            loading = false;
        }
        showLimits(config);
    }

    private void save() {
        if (loading) return;
        ProfileVariableConfig config = new ProfileVariableConfig(tools.getValues().contains(REPEATER),
                tools.getValues().contains(INTRUDER), proxy.isSelected(), scope.getSelected(), hosts.getValues(),
                proxyVariables.getValues().stream().map(ProfileVariableConfig.Variable::valueOf).collect(Collectors.toSet()));
        settings.save(settings.load().withProfileVariables(config));
        showLimits(config);
        saved.run();
    }

    private void showLimits(ProfileVariableConfig config) {
        limits.setVisible(config.proxy());
        hostsRow.setVisible(config.proxyScope() == ProfileVariableConfig.Scope.HOSTS);
        revalidate();
        repaint();
    }

    private static JPanel row(Component... parts) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        for (Component part : parts) row.add(part);
        return row;
    }

    private static JPanel column(JComponent... parts) {
        JPanel column = new JPanel();
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
        for (JComponent part : parts) {
            part.setAlignmentX(Component.LEFT_ALIGNMENT);
            column.add(part);
            column.add(Box.createVerticalStrut(4));
        }
        return column;
    }
}
