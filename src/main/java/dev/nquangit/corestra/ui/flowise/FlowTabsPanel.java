package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.flow.AccessFlowTarget;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowGroup;
import dev.nquangit.corestra.flow.FlowGroups;
import dev.nquangit.corestra.flow.FlowRuleSet;
import dev.nquangit.corestra.flow.FlowTriggerConfig;
import dev.nquangit.corestra.flow.execution.FlowExecutionLog;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.InlineEditor;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.util.Duplicates;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.ChangeListener;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A {@link JTabbedPane} whose flow tabs are rendered as distinct coloured boxes.
 *
 * <h3>Layout</h3>
 * {@code JTabbedPane.tabInsets} is set to a small value so each custom tab
 * component is positioned with a visible gap from its neighbours — the
 * "divided boxes" effect.  FlatLaf still handles all layout arithmetic; we
 * only supply the visual content via {@code setTabComponentAt}.
 *
 * <h3>Painting</h3>
 * Each tab panel's {@code paintComponent} draws a rounded-rect fill (subtle
 * accent tint) plus a 1–1.5 px accent border.  It never touches child
 * component state, so there are no repaints or layout cycles beyond a normal
 * repaint.
 *
 * <h3>+ button</h3>
 * Uses {@code JTabbedPane.trailingComponent} — no pseudo-tab needed.
 */
public final class FlowTabsPanel extends JTabbedPane {

    private static final Color[] ACCENT_LIGHT = {
            new Color(0x6366F1), new Color(0x0EA5E9), new Color(0x10B981),
            new Color(0xF59E0B), new Color(0xF43F5E), new Color(0x8B5CF6),
            new Color(0xF97316), new Color(0x14B8A6),
    };
    private static final Color[] ACCENT_DARK = {
            new Color(0x818CF8), new Color(0x38BDF8), new Color(0x34D399),
            new Color(0xFBBF24), new Color(0xFB7185), new Color(0xA78BFA),
            new Color(0xFB923C), new Color(0x2DD4BF),
    };
    private static final String[] COLOR_NAMES = {
            "Indigo", "Sky", "Emerald", "Amber", "Rose", "Violet", "Orange", "Teal",
    };
    private static final String PREF_PREFIX = "corestra.flow.color.";

    private final FlowWorkspaceController controller;
    private final MontoyaApi api;
    private final AccessUiController accessController;
    private final FlowExecutionLog executionLog;
    // One native editor workspace serves all tabs. Deleted flows cannot retain hidden panels.
    private final Map<String, JPanel> panelCache = new LinkedHashMap<>();
    private FlowWorkspacePanel workspace;
    private final Map<String, FlowWorkspacePanel.ViewState> viewStates = new LinkedHashMap<>();
    private String workspaceFlowId;
    // What the tab strip shows, by tab index; the "+" pseudo-tab follows the last entry.
    private List<FlowGroups.Entry> entries = List.of();
    // Drag state: the dragged tab or group label, and the tab index/side it would drop on.
    private FlowGroups.Entry dragSource;
    private int dropIndex = -1;
    private boolean dropAfter;
    private boolean suppressClick;
    private final ProjectSettingsRepository settingsRepo;
    private boolean refreshing = false;
    private java.util.function.Consumer<FlowDefinition> manualTestingAction;
    private InlineEditor renameEditor;

    public FlowTabsPanel(FlowWorkspaceController controller, MontoyaApi api) {
        this(controller, api, null, new FlowExecutionLog());
    }

    /**
     * Creates a flow tab panel with optional Access Testing workflow actions.
     *
     * @param controller flow workspace controller
     * @param api Montoya API used by per-flow request viewers
     * @param accessController optional Access Testing controller
     */
    public FlowTabsPanel(
            FlowWorkspaceController controller,
            MontoyaApi api,
            AccessUiController accessController) {
        this(controller, api, accessController, new FlowExecutionLog());
    }

    /** Creates flow tabs with a shared execution timeline. */
    public FlowTabsPanel(
            FlowWorkspaceController controller,
            MontoyaApi api,
            AccessUiController accessController,
            FlowExecutionLog executionLog) {
        super(JTabbedPane.TOP);
        this.controller = Objects.requireNonNull(controller, "controller");
        this.api        = Objects.requireNonNull(api, "api");
        this.accessController = accessController;
        this.executionLog = Objects.requireNonNull(executionLog, "executionLog");
        this.settingsRepo = new ProjectSettingsRepository(api.persistence());

        // Small insets → visible gap between adjacent coloured boxes.
        putClientProperty("JTabbedPane.tabInsets", new Insets(3, 4, 3, 4));

        // Suppress FlatLaf's selection underline for this pane only.
        putClientProperty("JTabbedPane.tabType", "underline");
        putClientProperty("JTabbedPane.underlineColor",         new Color(0, 0, 0, 0));
        putClientProperty("JTabbedPane.selectedUnderlineColor", new Color(0, 0, 0, 0));
        putClientProperty("JTabbedPane.underlineHeight", 0);

        addChangeListener(onTabSelected());
        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Tab selection
    // ─────────────────────────────────────────────────────────────────────────

    private ChangeListener onTabSelected() {
        return e -> {
            if (refreshing) return;
            int idx = getSelectedIndex();
            if (idx < 0) return;
            if (idx < entries.size() && entries.get(idx) instanceof FlowGroups.Tab tab) {
                if (!Objects.equals(tab.flow(), controller.activeFlow())) controller.setActiveFlow(tab.flow());
                return;
            }
            // Group label or "+" pseudo-tab (keyboard selection): return to the active flow.
            boolean plus = idx == entries.size();
            SwingUtilities.invokeLater(() -> {
                selectActiveTab();
                if (plus) addFlow();
            });
        };
    }

    private void selectActiveTab() {
        FlowDefinition active = controller.activeFlow();
        int i = active == null ? -1 : indexOfFlowTab(active.id());
        if (i >= 0) setSelectedIndex(i);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Refresh
    // ─────────────────────────────────────────────────────────────────────────

    private void refresh() {
        if (refreshing) return;
        refreshing = true;
        try {
            List<FlowDefinition> flows = controller.flows();
            FlowDefinition active = controller.activeFlow();
            if (active == null && !flows.isEmpty()) {
                active = flows.getFirst();
                controller.setActiveFlow(active);
            }
            List<FlowGroups.Entry> layout = FlowGroups.layout(flows, groups(), active == null ? null : active.id());
            boolean rebuild = getTabCount() == 0 || !entries.equals(layout);
            if (workspace == null && !flows.isEmpty()) {
                workspace = new FlowWorkspacePanel(controller, api, accessController, executionLog);
            }
            if (rebuild) {
                for (FlowDefinition flow : flows) {
                    panelCache.computeIfAbsent(flow.id(), id -> new JPanel(new BorderLayout()));
                }
                panelCache.keySet().retainAll(flows.stream().map(FlowDefinition::id).toList());
                removeAll();
                for (int i = 0; i < layout.size(); i++) {
                    if (layout.get(i) instanceof FlowGroups.Tab tab) {
                        addTab(tab.flow().name(), panelCache.get(tab.flow().id()));
                        setTabComponentAt(i, buildFlowTabComponent(tab.flow(), tab.group()));
                    } else if (layout.get(i) instanceof FlowGroups.Label label) {
                        addTab(label.group().name(), new JPanel());
                        setTabComponentAt(i, buildGroupLabel(label));
                    }
                }

                // Keep the "+" pseudo-tab after all flow tabs.
                // Using a MouseListener on the label directly because JLabel-as-tab-component intercepts
                // mouse events before they reach the JTabbedPane's own selection mechanism.
                addTab("", new JPanel());
                JLabel addLabel = new JLabel(" + ");
                Font af = addLabel.getFont();
                if (af != null) addLabel.setFont(af.deriveFont(Font.BOLD));
                addLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                addLabel.setToolTipText("Add new flow");
                addLabel.addMouseListener(new MouseAdapter() {
                    @Override public void mouseClicked(MouseEvent e) {
                        if (SwingUtilities.isLeftMouseButton(e)) addFlow();
                    }
                });
                setTabComponentAt(getTabCount() - 1, addLabel);
                entries = layout;
            }

            JPanel target = active == null ? null : panelCache.get(active.id());
            if (workspace != null && workspace.getParent() != target) {
                Container previous = workspace.getParent();
                if (workspaceFlowId != null) viewStates.put(workspaceFlowId, workspace.viewState());
                if (previous != null) previous.remove(workspace);
                workspaceFlowId = active == null ? null : active.id();
                if (target != null) {
                    target.add(workspace, BorderLayout.CENTER);
                    workspace.restoreViewState(viewStates.get(workspaceFlowId));
                }
            }
            if (active != null) {
                int idx = indexOfFlowTab(active.id());
                if (idx >= 0) setSelectedIndex(idx);
            }
            viewStates.keySet().retainAll(panelCache.keySet());
            revalidate();
            repaint();
        } finally {
            refreshing = false;
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Tab component builder
    // ─────────────────────────────────────────────────────────────────────────

    private Component buildFlowTabComponent(FlowDefinition flow, FlowGroup group) {
        final Color accent = group == null ? resolveAccent(flow) : palette()[group.color()];

        JLabel name = new JLabel(flow.name());
        Font base = UIManager.getFont("Label.font");
        if (base != null) name.setFont(base);

        JButton close = new JButton("×");
        close.setOpaque(false);
        close.setContentAreaFilled(false);
        close.setBorderPainted(false);
        close.setFocusPainted(false);
        close.setMargin(new Insets(0, 4, 0, 0));
        close.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        Font cf = close.getFont();
        if (cf != null) close.setFont(cf.deriveFont(cf.getSize2D() + 1f));
        close.setToolTipText("Delete this flow");
        close.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { close.setForeground(new Color(0xEF4444)); }
            @Override public void mouseExited(MouseEvent e)  { close.setForeground(UIManager.getColor("Label.foreground")); }
        });
        close.addActionListener(e -> deleteFlow(flow));

        // paintComponent paints background + border only — never touches child state.
        JPanel panel = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

                boolean sel = isSelectedTabComponent(this);
                int r = accent.getRed(), gr = accent.getGreen(), b = accent.getBlue();

                // Background tint: stronger on active tab.
                g2.setColor(new Color(r, gr, b, sel ? 40 : 18));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8);

                // Border: solid on active, lighter on inactive.
                g2.setColor(new Color(r, gr, b, sel ? 210 : 110));
                g2.setStroke(new BasicStroke(sel ? 1.5f : 1f));
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);

                g2.dispose();
            }
        };
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.X_AXIS));
        panel.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 6));
        panel.add(name);
        panel.add(close);

        JPopupMenu menu = buildTabContextMenu(flow, group);
        MouseAdapter handler = buildTabHandler(panel, menu, flow);
        installHandler(panel, handler, close);
        installDrag(panel, new FlowGroups.Tab(flow, group), close);

        return panel;
    }

    private MouseAdapter buildTabHandler(JPanel panel, JPopupMenu menu, FlowDefinition flow) {
        return new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e) || refreshing || suppressClick) return;
                // By id: a rename committed by this click rebuilds the tabs and detaches this panel.
                int i = indexOfFlowTab(flow.id());
                if (i >= 0) setSelectedIndex(i);
                if (e.getClickCount() == 2) SwingUtilities.invokeLater(() -> renameFlow(flow));
            }
            @Override public void mousePressed(MouseEvent e)  { if (e.isPopupTrigger()) menu.show(e.getComponent(), e.getX(), e.getY()); }
            @Override public void mouseReleased(MouseEvent e) { if (e.isPopupTrigger()) menu.show(e.getComponent(), e.getX(), e.getY()); }
        };
    }

    private boolean isSelectedTabComponent(Component comp) {
        int sel = getSelectedIndex();
        return sel >= 0 && sel < getTabCount() && getTabComponentAt(sel) == comp;
    }

    private static void installHandler(Component root, MouseAdapter h, Component excluded) {
        if (root == excluded) return;
        root.addMouseListener(h);
        if (root instanceof Container c) {
            for (Component child : c.getComponents()) installHandler(child, h, excluded);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Context menu
    // ─────────────────────────────────────────────────────────────────────────

    /** Installs the copy action in flow tab context menus, without a workspace toolbar. */
    public void setManualTestingAction(java.util.function.Consumer<FlowDefinition> action) {
        manualTestingAction = Objects.requireNonNull(action, "action");
        entries = List.of(); refresh();
    }

    private JPopupMenu buildTabContextMenu(FlowDefinition flow, FlowGroup group) {
        JPopupMenu menu = new JPopupMenu();

        JMenuItem rename = new JMenuItem("Rename…");
        rename.addActionListener(e -> SwingUtilities.invokeLater(() -> renameFlow(flow)));
        menu.add(rename);

        JMenuItem duplicate = new JMenuItem("Duplicate");
        duplicate.addActionListener(e -> duplicateFlow(flow));
        menu.add(duplicate);

        JMenuItem analyze = new JMenuItem("Analyze & apply rules…");
        analyze.addActionListener(e -> currentFlow(flow).ifPresent(current -> FlowRuleAnalysisAction.run(this, controller, current)));
        menu.add(analyze);

        JMenuItem toggle = new JMenuItem(flow.enabled() ? "Disable" : "Enable");
        toggle.setToolTipText("Disabled flows are skipped by session handling and auto-trigger");
        toggle.addActionListener(e -> currentFlow(flow).ifPresent(current -> controller.updateFlow(new FlowDefinition(
                current.id(), current.name(), current.description(), !current.enabled(),
                current.steps(), current.rules(), current.aggregation(), current.triggerConfig()))));
        menu.add(toggle);

        if (manualTestingAction != null) {
            JMenuItem manual = new JMenuItem("Copy to Manual Testing");
            manual.addActionListener(e -> controller.flows().stream().filter(f -> f.id().equals(flow.id())).findFirst().ifPresent(manualTestingAction));
            menu.add(manual);
        }

        if (accessController != null) {
            menu.addSeparator();
            JMenuItem addFlowTarget = new JMenuItem("Add Flow as Access Target");
            addFlowTarget.addActionListener(e -> addFlowAsAccessTarget(flow));
            menu.add(addFlowTarget);

            JMenuItem addMatrixTarget = new JMenuItem("Add Flow Last Step as Matrix Target");
            addMatrixTarget.addActionListener(e -> addFlowLastStepAsMatrixTarget(flow));
            menu.add(addMatrixTarget);

            JMenuItem createTemplates = new JMenuItem("Create Templates from Flow Steps");
            createTemplates.addActionListener(e -> createTemplatesFromFlowSteps(flow));
            menu.add(createTemplates);

            JMenuItem createProvider = new JMenuItem("Create Auth Provider from Flow…");
            createProvider.setToolTipText("Opens the Auth Provider editor with this flow as the login flow");
            createProvider.addActionListener(e -> currentFlow(flow).ifPresent(current ->
                    dev.nquangit.corestra.ui.access.AuthProviderEditor.createFromFlow(this, accessController, current)));
            createProvider.setEnabled(!accessController.isPlanRunning());
            menu.add(createProvider);
        }

        menu.addSeparator();
        menu.add(addToGroupMenu(flow));
        if (group != null) {
            JMenuItem remove = new JMenuItem("Remove from group");
            remove.addActionListener(e -> saveGroups(FlowGroups.unassign(groups(), flow.id())));
            menu.add(remove);
        } else {
            // A grouped flow takes its group's colour.
            menu.add(colorMenu(resolveColorIndex(flow), i -> { saveColorIndex(flow.id(), i); entries = List.of(); refresh(); }));
        }

        menu.addSeparator();
        JMenuItem delete = new JMenuItem("Delete…");
        delete.addActionListener(e -> deleteFlow(flow));
        menu.add(delete);

        return menu;
    }

    private static JMenu colorMenu(int current, java.util.function.IntConsumer onPick) {
        JMenu colorMenu = new JMenu("Change Color");
        ButtonGroup buttons = new ButtonGroup();
        for (int i = 0; i < COLOR_NAMES.length; i++) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(COLOR_NAMES[i]);
            item.setIcon(colorSwatch(ACCENT_LIGHT[i]));
            item.setSelected(i == current);
            final int colorIdx = i;
            item.addActionListener(e -> onPick.accept(colorIdx));
            buttons.add(item);
            colorMenu.add(item);
        }
        return colorMenu;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Flow groups (Burp Repeater style; stored in ProjectSettings.flowGroups)
    // ─────────────────────────────────────────────────────────────────────────

    private List<FlowGroup> groups() {
        return settingsRepo.load().flowGroups();
    }

    private void saveGroups(List<FlowGroup> groups) {
        // Pruned only on explicit edits: an empty or failed flow load must never wipe stored groups.
        List<FlowGroup> pruned = FlowGroups.prune(groups, controller.flows().stream().map(FlowDefinition::id).toList());
        settingsRepo.save(settingsRepo.load().withFlowGroups(pruned));
        entries = List.of();
        refresh();
    }

    private JMenu addToGroupMenu(FlowDefinition flow) {
        JMenu menu = new JMenu("Add to group");
        JMenuItem create = new JMenuItem("New group…");
        create.addActionListener(e -> SwingUtilities.invokeLater(() -> newGroup(flow)));
        menu.add(create);
        List<FlowGroup> others = groups().stream().filter(g -> !g.contains(flow.id())).toList();
        if (!others.isEmpty()) menu.addSeparator();
        for (FlowGroup g : others) {
            JMenuItem item = new JMenuItem(ChooserPopup.clip(g.name(), 60), colorSwatch(ACCENT_LIGHT[g.color()]));
            item.setToolTipText(g.name());
            item.addActionListener(e -> addToGroup(flow.id(), g.id()));
            menu.add(item);
        }
        return menu;
    }

    private void newGroup(FlowDefinition flow) {
        String name = MessageDialogs.showInputDialog(this, "Group name:", "New Group", JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.isBlank()) return;
        List<FlowGroup> groups = groups();
        saveGroups(FlowGroups.add(groups, new FlowGroup(UUID.randomUUID().toString(), name,
                groups.size() % FlowGroup.COLORS, false, List.of(flow.id()))));
    }

    private void updateGroup(String groupId, java.util.function.UnaryOperator<FlowGroup> change) {
        List<FlowGroup> groups = groups();
        groups.stream().filter(g -> g.id().equals(groupId)).findFirst()
                .ifPresent(g -> saveGroups(FlowGroups.replace(groups, change.apply(g))));
    }

    private java.util.Optional<FlowGroup> group(String groupId) {
        return groups().stream().filter(g -> g.id().equals(groupId)).findFirst();
    }

    private List<FlowDefinition> members(FlowGroup group) {
        return controller.flows().stream().filter(f -> FlowGroups.groupOf(groups(), f.id())
                .map(g -> g.id().equals(group.id())).orElse(false)).toList();
    }

    /** Moves the flow to the end of the group (out of any other group). */
    void addToGroup(String flowId, String groupId) {
        group(groupId).ifPresent(g -> {
            List<FlowDefinition> members = members(g);
            if (members.isEmpty()) { saveGroups(FlowGroups.assign(groups(), flowId, groupId)); return; }
            FlowGroups.Move move = FlowGroups.moveFlow(controller.flows(), groups(), flowId,
                    new FlowGroups.Tab(members.getLast(), g), true);
            controller.reorderFlows(move.flowOrder());
            saveGroups(move.groups());
        });
    }

    private void chooseFlowForGroup(FlowGroup group) {
        List<FlowGroup> groups = groups();
        List<ChooserPopup.Option> options = new ArrayList<>();
        for (FlowDefinition f : controller.flows()) {
            java.util.Optional<FlowGroup> in = FlowGroups.groupOf(groups, f.id());
            if (in.map(g -> g.id().equals(group.id())).orElse(false)) continue;
            options.add(new ChooserPopup.Option(f.name(), in.map(g -> "in " + g.name()).orElse(""), false, false,
                    () -> addToGroup(f.id(), group.id())));
        }
        String title = "Add flow to " + ChooserPopup.clip(group.name(), 40);
        if (options.isEmpty()) {
            MessageDialogs.showMessageDialog(this, "Every flow is already in this group.", title, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (ChooserPopup.show(this, title, "Pick a flow · type to search", options)) return;
        Object picked = MessageDialogs.showInputDialog(this, "Flow", title, JOptionPane.PLAIN_MESSAGE, null,
                options.stream().map(ChooserPopup.Option::label).toArray(), options.getFirst().label());
        options.stream().filter(o -> o.label().equals(picked)).findFirst().ifPresent(o -> o.onPick().run());
    }

    /** Copies every flow of the group into a new group placed right after it. */
    void duplicateGroup(String groupId) {
        group(groupId).ifPresent(g -> {
            List<FlowDefinition> members = members(g);
            if (members.isEmpty()) return;
            List<String> names = new ArrayList<>(controller.flows().stream().map(FlowDefinition::name).toList());
            List<String> copyIds = new ArrayList<>();
            for (FlowDefinition f : members) {
                FlowDefinition copy = copyOf(f, Duplicates.copyName(f.name(), names));
                names.add(copy.name());
                controller.addFlow(copy);
                copyIds.add(copy.id());
            }
            FlowGroup copy = new FlowGroup(UUID.randomUUID().toString(),
                    Duplicates.copyName(g.name(), groups().stream().map(FlowGroup::name).toList()),
                    g.color(), false, copyIds);
            List<FlowGroup> next = FlowGroups.add(groups(), copy);
            controller.reorderFlows(FlowGroups.moveGroup(controller.flows(), next, copy.id(),
                    new FlowGroups.Label(g, members.size()), true));
            saveGroups(next);
        });
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Drag and drop (flow tabs and group labels)
    // ─────────────────────────────────────────────────────────────────────────

    private void installDrag(Component root, FlowGroups.Entry source, Component excluded) {
        MouseAdapter drag = new MouseAdapter() {
            private Point start;
            @Override public void mousePressed(MouseEvent e) {
                suppressClick = false;
                start = SwingUtilities.isLeftMouseButton(e) ? e.getPoint() : null;
            }
            @Override public void mouseDragged(MouseEvent e) {
                if (start == null || refreshing) return;
                if (dragSource == null && start.distance(e.getPoint()) < 6) return;
                dragSource = source;
                updateDrop(SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), FlowTabsPanel.this));
            }
            @Override public void mouseReleased(MouseEvent e) {
                start = null;
                if (dragSource == null) return;
                updateDrop(SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), FlowTabsPanel.this));
                FlowGroups.Entry dragged = dragSource;
                int index = dropIndex;
                boolean after = dropAfter;
                dragSource = null;
                dropIndex = -1;
                suppressClick = true;
                repaint();
                if (index >= 0) drop(dragged, index, after);
            }
        };
        addDragListener(root, drag, excluded);
    }

    private static void addDragListener(Component root, MouseAdapter h, Component excluded) {
        if (root == excluded) return;
        root.addMouseListener(h);
        root.addMouseMotionListener(h);
        if (root instanceof Container c) {
            for (Component child : c.getComponents()) addDragListener(child, h, excluded);
        }
    }

    private void updateDrop(Point p) {
        dropIndex = indexAtLocation(p.x, p.y);
        dropAfter = dropIndex >= 0 && p.x > getBoundsAt(dropIndex).getCenterX();
        repaint();
    }

    /** Applies a drop on tab {@code index} (the "+" tab = end of the strip). */
    void drop(FlowGroups.Entry dragged, int index, boolean after) {
        FlowGroups.Entry target = index < entries.size() ? entries.get(index) : null;
        List<FlowGroup> groups = groups();
        if (dragged instanceof FlowGroups.Tab tab) {
            FlowGroups.Move move = FlowGroups.moveFlow(controller.flows(), groups, tab.flow().id(), target, after);
            controller.reorderFlows(move.flowOrder());
            if (!move.groups().equals(groups)) saveGroups(move.groups());
        } else if (dragged instanceof FlowGroups.Label label) {
            controller.reorderFlows(FlowGroups.moveGroup(controller.flows(), groups, label.group().id(), target, after));
        }
    }

    @Override
    public void paint(Graphics g) {
        super.paint(g);
        if (dragSource == null || dropIndex < 0 || dropIndex >= getTabCount()) return;
        Rectangle r = getBoundsAt(dropIndex);
        if (r == null) return;
        g.setColor(UiTheme.pick(new Color(0x3B82F6), new Color(0x60A5FA)));
        g.fillRect((dropAfter ? r.x + r.width : r.x) - 1, r.y, 3, r.height);
    }

    /** A group label: click toggles collapse, right-click offers rename/colour/ungroup. */
    private Component buildGroupLabel(FlowGroups.Label label) {
        FlowGroup group = label.group();
        Color accent = palette()[group.color()];
        JLabel arrow = new JLabel(group.collapsed() ? "▸ " : "▾ ");
        JLabel name = new JLabel(group.name());
        JLabel count = new JLabel("  " + label.size());
        Font base = UIManager.getFont("Label.font");
        if (base != null) {
            name.setFont(base.deriveFont(Font.BOLD));
            arrow.setFont(base);
            count.setFont(base);
        }
        count.setForeground(UIManager.getColor("Label.disabledForeground"));

        JPanel panel = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 90));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
                g2.setColor(accent);
                g2.setStroke(new BasicStroke(1.5f));
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, getHeight(), getHeight());
                g2.dispose();
            }
        };
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.X_AXIS));
        panel.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 10));
        panel.add(arrow);
        panel.add(name);
        panel.add(count);
        panel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        panel.setToolTipText(group.name() + " (" + label.size() + " flows) - click to "
                + (group.collapsed() ? "expand" : "collapse"));

        JPopupMenu menu = new JPopupMenu();
        JMenuItem addFlow = new JMenuItem("Add flow…");
        addFlow.addActionListener(e -> SwingUtilities.invokeLater(() -> chooseFlowForGroup(group)));
        menu.add(addFlow);
        JMenuItem duplicate = new JMenuItem("Duplicate group");
        duplicate.setToolTipText("Copies every flow of the group into a new group placed after it");
        duplicate.addActionListener(e -> duplicateGroup(group.id()));
        menu.add(duplicate);
        menu.addSeparator();
        JMenuItem rename = new JMenuItem("Rename…");
        rename.addActionListener(e -> SwingUtilities.invokeLater(() -> {
            if (renameEditor != null) renameEditor.commit();
            renameEditor = InlineEditor.start(name, value -> updateGroup(group.id(), g -> g.withName(value)));
        }));
        menu.add(rename);
        JMenuItem toggle = new JMenuItem(group.collapsed() ? "Expand" : "Collapse");
        toggle.addActionListener(e -> updateGroup(group.id(), g -> g.withCollapsed(!g.collapsed())));
        menu.add(toggle);
        menu.add(colorMenu(group.color(), i -> updateGroup(group.id(), g -> g.withColor(i))));
        menu.addSeparator();
        JMenuItem ungroup = new JMenuItem("Ungroup");
        ungroup.setToolTipText("Keeps the flows, removes only the group");
        ungroup.addActionListener(e -> saveGroups(FlowGroups.ungroup(groups(), group.id())));
        menu.add(ungroup);

        MouseAdapter handler = new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && !refreshing && !suppressClick)
                    updateGroup(group.id(), g -> g.withCollapsed(!g.collapsed()));
            }
            @Override public void mousePressed(MouseEvent e)  { if (e.isPopupTrigger()) menu.show(e.getComponent(), e.getX(), e.getY()); }
            @Override public void mouseReleased(MouseEvent e) { if (e.isPopupTrigger()) menu.show(e.getComponent(), e.getX(), e.getY()); }
        };
        installHandler(panel, handler, null);
        installDrag(panel, label, null);
        return panel;
    }

    private static Color[] palette() {
        return UiTheme.isDark() ? ACCENT_DARK : ACCENT_LIGHT;
    }

    private java.util.Optional<FlowDefinition> currentFlow(FlowDefinition flow) {
        return controller.flows().stream().filter(f -> f.id().equals(flow.id())).findFirst();
    }

    private static Icon colorSwatch(Color color) {
        return new Icon() {
            @Override public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(color);
                g2.fillRoundRect(x + 1, y + 1, 13, 13, 4, 4);
                g2.dispose();
            }
            @Override public int getIconWidth()  { return 16; }
            @Override public int getIconHeight() { return 16; }
        };
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Colour persistence
    // ─────────────────────────────────────────────────────────────────────────

    private int loadColorIndex(String flowId) {
        try {
            String val = api.persistence().preferences().getString(PREF_PREFIX + flowId);
            if (val == null) return -1;
            int idx = Integer.parseInt(val.trim());
            return (idx >= 0 && idx < ACCENT_LIGHT.length) ? idx : -1;
        } catch (Exception ignored) { return -1; }
    }

    private void saveColorIndex(String flowId, int index) {
        api.persistence().preferences().setString(PREF_PREFIX + flowId, String.valueOf(index));
    }

    private int resolveColorIndex(FlowDefinition flow) {
        int stored = loadColorIndex(flow.id());
        return stored >= 0 ? stored : Math.abs(flow.id().hashCode()) % ACCENT_LIGHT.length;
    }

    private Color resolveAccent(FlowDefinition flow) {
        int idx = resolveColorIndex(flow);
        return palette()[idx];
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Flow actions
    // ─────────────────────────────────────────────────────────────────────────

    void addFlow() {
        String name = MessageDialogs.showInputDialog(this, "Flow name:", "New Flow", JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.isBlank()) return;
        FlowDefinition flow = new FlowDefinition(
                UUID.randomUUID().toString(), name.strip(), "", true,
                List.of(), FlowRuleSet.empty(), AggregationPlan.disabled(), FlowTriggerConfig.none());
        saveColorIndex(flow.id(), controller.flows().size() % ACCENT_LIGHT.length);
        controller.addFlow(flow);
        controller.setActiveFlow(flow);
    }

    /** Edits the tab title in place (Burp Repeater style); an in-progress edit commits if the tabs are rebuilt. */
    void renameFlow(FlowDefinition stale) {
        if (renameEditor != null) renameEditor.commit();
        int idx = indexOfFlowTab(stale.id());
        if (idx < 0 || !(getTabComponentAt(idx) instanceof Container tab) || tab.getComponentCount() == 0
                || !(tab.getComponent(0) instanceof JLabel label)) return;
        renameEditor = InlineEditor.start(label, name -> currentFlow(stale).ifPresent(flow -> controller.updateFlow(
                new FlowDefinition(flow.id(), name, flow.description(), flow.enabled(),
                        flow.steps(), flow.rules(), flow.aggregation(), flow.triggerConfig()))));
    }

    private void duplicateFlow(FlowDefinition flow) {
        FlowDefinition copy = copyOf(flow, flow.name() + " (copy)");
        saveColorIndex(copy.id(), controller.flows().size() % ACCENT_LIGHT.length);
        controller.addFlow(copy);
        FlowGroups.groupOf(groups(), flow.id()).ifPresent(g -> saveGroups(FlowGroups.assign(groups(), copy.id(), g.id())));
        controller.setActiveFlow(copy);
    }

    private static FlowDefinition copyOf(FlowDefinition flow, String name) {
        return new FlowDefinition(UUID.randomUUID().toString(), name, flow.description(), flow.enabled(),
                flow.steps(), flow.rules(), AggregationPlan.disabled(), FlowTriggerConfig.none());
    }

    private void deleteFlow(FlowDefinition flow) {
        int confirm = MessageDialogs.showConfirmDialog(
                this, "Delete flow \"" + flow.name() + "\"?", "Delete Flow",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (confirm == JOptionPane.YES_OPTION) controller.removeFlow(flow);
    }

    private void addFlowAsAccessTarget(FlowDefinition flow) {
        int confirm = MessageDialogs.showConfirmDialog(
                this,
                "Create a disabled Access flow target from \"" + flow.name() + "\"?\nNo HTTP request will be sent.",
                "Add Flow as Access Target",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE);
        if (confirm != JOptionPane.OK_OPTION) {
            return;
        }
        try {
            AccessFlowTarget target = accessController.createFlowTargetFromFlow(flow, "", List.of());
            MessageDialogs.showMessageDialog(
                    this,
                    "Created disabled Access flow target:\n" + target.name(),
                    "Flow Target Created",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(),
                    "Flow Target", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void addFlowLastStepAsMatrixTarget(FlowDefinition flow) {
        MatrixTargetPanel form = new MatrixTargetPanel(accessController);
        if (!dev.nquangit.corestra.ui.component.FormDialogs.showForm(this, form, "Add Flow Last Step as Matrix Target")) {
            return;
        }
        try {
            AccessFlowTarget target = accessController.createFlowTargetFromFlow(flow, "", List.of());
            accessController.addFlowTargetAsMatrixTarget(
                    target,
                    form.authProfileId(),
                    form.dataProfileId(),
                    form.expected());
            MessageDialogs.showMessageDialog(
                    this,
                    "Created disabled Matrix row from flow target:\n" + target.name(),
                    "Matrix Target Created",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(),
                    "Matrix Target", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void createTemplatesFromFlowSteps(FlowDefinition flow) {
        int confirm = MessageDialogs.showConfirmDialog(
                this,
                "Create disabled Access Templates from enabled steps in \"" + flow.name() + "\"?\nNo HTTP request will be sent.",
                "Create Templates from Flow Steps",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE);
        if (confirm != JOptionPane.OK_OPTION) {
            return;
        }
        try {
            List<?> saved = accessController.createTemplatesFromFlowSteps(flow);
            MessageDialogs.showMessageDialog(
                    this,
                    "Created or reused " + saved.size() + " Access Templates.",
                    "Templates Created",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(),
                    "Create Templates", JOptionPane.ERROR_MESSAGE);
        }
    }

    private int indexOfFlowTab(String flowId) {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i) instanceof FlowGroups.Tab tab && tab.flow().id().equals(flowId)) return i;
        }
        return -1;
    }

    private static final class MatrixTargetPanel extends JPanel {
        private final javax.swing.JComboBox<ComboItem> auth = new javax.swing.JComboBox<>();
        private final javax.swing.JComboBox<ComboItem> data = new javax.swing.JComboBox<>();
        private final javax.swing.JComboBox<ExpectedResult> expected = new javax.swing.JComboBox<>(ExpectedResult.values());

        private MatrixTargetPanel(AccessUiController accessController) {
            setLayout(new java.awt.GridLayout(0, 2, 6, 6));
            for (AuthProfile profile : accessController.authProfiles()) {
                auth.addItem(new ComboItem(profile.id(), profile.name()));
            }
            data.addItem(new ComboItem("", ""));
            for (DataProfile profile : accessController.dataProfiles()) {
                data.addItem(new ComboItem(profile.id(), profile.name()));
            }
            expected.setSelectedItem(ExpectedResult.REVIEW);
            add(new JLabel("Target Auth"));
            add(auth);
            add(new JLabel("Data Profile"));
            add(data);
            add(new JLabel("Expected"));
            add(expected);
        }

        private String authProfileId() {
            ComboItem item = (ComboItem) auth.getSelectedItem();
            return item == null ? "" : item.id();
        }

        private String dataProfileId() {
            ComboItem item = (ComboItem) data.getSelectedItem();
            return item == null ? "" : item.id();
        }

        private ExpectedResult expected() {
            return (ExpectedResult) expected.getSelectedItem();
        }
    }

    private record ComboItem(String id, String label) {
        @Override
        public String toString() {
            return label == null || label.isBlank() ? id : label;
        }
    }
}
