package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.util.Groups;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.diagnostics.CorestraLog;
import dev.nquangit.corestra.diagnostics.LogTrace;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.ui.component.CheckList;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.Section;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.variable.RenderMode;

import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Component;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * "Test this request as other actors…": one go from a Burp request (context menu) or an Access template (palette) to
 * OWNER_VS_OTHERS rows run for the chosen actors, with the results in a drawer. Reuses the matrix generator and the
 * single-row runner (the same as Run Selected); nothing is sent before the user confirms the actors.
 */
public final class ActorTestShortcut {
    /** Menu and palette label. */
    public static final String TITLE = "Test this request as other actors…";

    private final AccessUiController controller;
    private final AccessTestingPanel panel;
    private final Runnable showAccess;

    /**
     * @param panel Access Testing panel (drawer anchor, "Open in Results")
     * @param showAccess brings Corestra's Access Testing tab on screen
     */
    public ActorTestShortcut(AccessUiController controller, AccessTestingPanel panel, Runnable showAccess) {
        this.controller = Objects.requireNonNull(controller, "controller");
        this.panel = Objects.requireNonNull(panel, "panel");
        this.showAccess = Objects.requireNonNull(showAccess, "showAccess");
    }

    /** From Burp's context menu: each captured request becomes (or reuses) a template. */
    public void testCaptured(List<StoredRequestTemplate> requests, Component anchor) {
        if (requests.isEmpty()) return;
        Optional<AuthProfile> owner = requests.stream().map(controller::capturingActor).flatMap(Optional::stream).findFirst();
        List<Target> targets = requests.stream().map(request -> new Target(request, "",
                request.method() + " " + request.pathAndQuery())).toList();
        start(targets, owner.orElse(null), anchor);
    }

    /** From the palette: an existing Access template. */
    public void testTemplate(String templateId, Component anchor) {
        controller.templates().stream().filter(template -> template.id().equals(templateId)).findFirst()
                .ifPresent(template -> start(List.of(new Target(null, template.id(), template.name())), null, anchor));
    }

    /**
     * Selects, in every tabbed pane above {@code component} (Burp's suite tabs included), the tab holding it, so a
     * drawer opened from Burp's context menu is on screen. Best effort: does nothing when Burp lays tabs out otherwise.
     */
    public static void bringToFront(Component component) {
        for (Component child = component; child != null && child.getParent() != null; child = child.getParent()) {
            if (child.getParent() instanceof javax.swing.JTabbedPane tabs && tabs.indexOfComponent(child) >= 0) {
                tabs.setSelectedComponent(child);
            }
        }
        java.awt.Window window = javax.swing.SwingUtilities.getWindowAncestor(component); // detached, it may be behind Burp
        if (window != null && window.isShowing() && !window.isActive()) window.toFront();
    }

    private record Target(StoredRequestTemplate captured, String templateId, String label) {
    }

    private void start(List<Target> targets, AuthProfile detectedOwner, Component anchor) {
        String busy = panel.matrix().busy();
        if (!busy.isEmpty()) { // a dialog: from Burp's own tabs a toast in Corestra would not be seen
            MessageDialogs.showMessageDialog(anchor, busy, TITLE, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        List<AuthProfile> profiles = controller.activeAuthProfiles().stream().filter(AuthProfile::enabled).toList();
        List<AuthProfile> owners = profiles.stream().filter(profile -> !profile.anonymous()).toList();
        if (owners.size() < 1 || profiles.size() < 2) {
            MessageDialogs.showMessageDialog(anchor, "Needs at least two enabled Auth Profiles (Authentication > Auth"
                    + " Profiles): the actor who owns the request and someone to test it as.", TITLE,
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JComboBox<String> owner = new JComboBox<>();
        owner.addItem("Choose who owns the request…");
        owners.forEach(profile -> owner.addItem(profile.label()));
        if (detectedOwner != null) owner.setSelectedIndex(owners.indexOf(detectedOwner) + 1);
        CheckList<AuthProfile> ticked = new CheckList<>(owners, owners,
                profile -> Groups.below(profile.label(), profile.group()) + (profile.role().isBlank() ? "" : "  (" + profile.role() + ")"), AuthProfile::group, changed -> { });
        JPanel actors = new JPanel(new BorderLayout(0, 6));
        actors.add(ticked, BorderLayout.CENTER);
        // One Anonymous row for all providers: it follows the owner's provider until the user picks another.
        List<AuthProfile> anonymous = profiles.stream().filter(AuthProfile::anonymous).toList();
        JCheckBox anonymousBox = new JCheckBox("Anonymous, without the auth of", true);
        JComboBox<String> anonymousProvider = new JComboBox<>();
        anonymous.forEach(profile -> anonymousProvider.addItem(controller.authProvider(profile.anonymousOf())
                .map(AuthProvider::name).orElse(profile.name())));
        Runnable followOwner = () -> {
            if (owner.getSelectedIndex() < 1) return;
            String provider = owners.get(owner.getSelectedIndex() - 1).providerId();
            for (int i = 0; i < anonymous.size(); i++) {
                if (anonymous.get(i).anonymousOf().equals(provider)) anonymousProvider.setSelectedIndex(i);
            }
        };
        owner.addActionListener(event -> followOwner.run());
        followOwner.run();
        if (!anonymous.isEmpty()) {
            JPanel row = new JPanel(new BorderLayout(6, 0));
            row.add(anonymousBox, BorderLayout.WEST);
            row.add(anonymousProvider, BorderLayout.CENTER);
            actors.add(row, BorderLayout.SOUTH);
        }
        JPanel form = new JPanel(new BorderLayout(0, 8));
        JPanel top = new JPanel(new BorderLayout(0, 8));
        top.add(new WrappedText((targets.size() == 1 ? targets.getFirst().label() : targets.size() + " requests")
                + ". The owner's run is the ALLOW baseline; every other actor is expected DENY (admins and other roles:"
                + " Review). Ids in the request become data.* values of the owner."),
                BorderLayout.NORTH);
        JPanel ownerRow = new JPanel(new BorderLayout(6, 0));
        ownerRow.add(new JLabel(detectedOwner == null ? "Owner (not named by X-Corestra-User)" : "Owner"), BorderLayout.WEST);
        ownerRow.add(owner, BorderLayout.CENTER);
        top.add(ownerRow, BorderLayout.SOUTH);
        form.add(top, BorderLayout.NORTH);
        form.add(Section.of("Test as", null, actors), BorderLayout.CENTER);
        String[] options = {"Send requests", "Cancel"};
        while (true) {
            if (MessageDialogs.showOptionDialog(anchor, form, TITLE, JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE,
                    null, options, options[0]) != 0) return;
            int ownerIndex = owner.getSelectedIndex() - 1;
            AuthProfile chosenOwner = ownerIndex < 0 ? null : owners.get(ownerIndex);
            List<String> others = new java.util.ArrayList<>(ticked.ticked().stream()
                    .filter(profile -> !profile.equals(chosenOwner)).map(AuthProfile::id).toList());
            if (!anonymous.isEmpty() && anonymousBox.isSelected()) {
                others.add(anonymous.get(anonymousProvider.getSelectedIndex()).id());
            }
            if (chosenOwner == null || others.isEmpty()) {
                MessageDialogs.showMessageDialog(anchor, chosenOwner == null ? "Choose the actor who owns the request."
                        : "Tick at least one actor other than the owner.", TITLE, JOptionPane.WARNING_MESSAGE);
                continue;
            }
            run(targets, chosenOwner, others);
            return;
        }
    }

    private void run(List<Target> targets, AuthProfile owner, List<String> others) {
        ActorTestResultsView view = new ActorTestResultsView(controller, resultId -> {
            panel.showResult(resultId);
        });
        showAccess.run();
        String busy = panel.matrix().claim("\"Test as other actors\" is running.");
        if (!busy.isEmpty()) {
            MessageDialogs.showMessageDialog(panel, busy, TITLE, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        SwingUtilities.invokeLater(() -> {
            Drawer.Handle handle = Drawer.open(panel, new Drawer.Spec("Test as other actors · " + owner.name() + "'s request")
                    .body(view).key("access.actorTest").width(0.6, 520, 1100).footerText("Double-click a row to open it in Results"));
            view.setOnOpen(handle::close);
        });
        new SwingWorker<Void, Runnable>() {
            @Override
            protected Void doInBackground() {
                try (LogTrace.Scope trace = LogTrace.openIfAbsent(LogTrace.ACCESS)) {
                    for (Target target : targets) {
                        AccessUiController.ActorTestPlan plan;
                        try {
                            plan = controller.prepareActorTest(target.captured(), target.templateId(), owner.id(), others);
                        } catch (RuntimeException failure) {
                            publish(() -> view.problem(target.label() + ": " + failure.getMessage()));
                            CorestraLog.warn(CorestraLog.Area.ACCESS, TITLE, "Not tested: " + target.label(),
                                    CorestraLog.describe(failure));
                            continue;
                        }
                        CorestraLog.info(CorestraLog.Area.ACCESS, TITLE, "Testing " + plan.template().name() + " as "
                                + plan.rows().size() + " actor(s)", String.join("\n", plan.notes()));
                        publish(() -> view.addPlan(plan));
                        Map<String, AccessTestResult> ran = new java.util.LinkedHashMap<>();
                        for (AccessTestCase row : plan.rows()) {
                            AccessTestResult result;
                            try {
                                result = controller.runTestCase(row.id(), Map.of(), Map.of(), Map.of(), RenderMode.STRICT);
                            } catch (RuntimeException failure) {
                                publish(() -> view.problem(row.name() + ": " + failure.getMessage()));
                                continue;
                            }
                            ran.put(row.id(), result);
                            publish(() -> view.update(row, result));
                        }
                        // As a plan run does: a denial only counts while the owner baseline got through.
                        controller.reconcileBaselines(ran).forEach((rowId, adjusted) -> plan.rows().stream()
                                .filter(row -> row.id().equals(rowId)).findFirst()
                                .ifPresent(row -> publish(() -> view.update(row, adjusted))));
                    }
                }
                return null;
            }

            @Override
            protected void process(List<Runnable> updates) {
                updates.forEach(Runnable::run);
                panel.resultsChanged(); // stepper badges follow each stored result, not the 2 s tick
            }

            @Override
            protected void done() {
                panel.matrix().release();
                view.finished();
                panel.refreshUi();
                try {
                    get();
                } catch (Exception failure) {
                    view.problem("Stopped: " + failure.getMessage());
                }
                Toast.show(panel, view.summary());
            }
        }.execute();
    }
}
