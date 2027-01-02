package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.flow.control.StepActionType;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.RecordStrip;
import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.auth.AuthProfile;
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
import dev.nquangit.corestra.ui.component.HotkeyBinder;
import dev.nquangit.corestra.ui.component.IconButton;
import dev.nquangit.corestra.ui.component.InlineEditor;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.util.Duplicates;
import dev.nquangit.corestra.util.UniqueLabels;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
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
 * <h3>End of the strip</h3>
 * A "+" pseudo-tab, then the button of the flow list ({@link #chooseFlow}) as {@code JTabbedPane.trailingComponent}.
 */
public final class FlowTabsPanel extends JTabbedPane {

    /**
     * What differs between the Flowise strip and another workspace that reuses it as a flow selector (Manual
     * Testing): where groups are stored, how flows are created/copied/renamed/deleted, run locks and extra menu items.
     */
    public interface Host {
        /** The groups of this strip. */
        List<FlowGroup> groups();
        /** Stores the groups (already pruned to existing flows). */
        void saveGroups(List<FlowGroup> groups);
        /** "+" tab: create a flow (or offer a menu at {@code anchor}). */
        void add(Component anchor);
        /** "New flow…" of a menu or the flow list, where nothing else is offered. */
        default void create(Component anchor) { add(anchor); }
        /** Duplicates the flow (already added); returns the copy or null when nothing was created. */
        FlowDefinition duplicate(FlowDefinition flow);
        /** A not-yet-added copy of {@code flow} named {@code name} (Duplicate group). */
        FlowDefinition copyOf(FlowDefinition flow, String name);
        /** Deletes the flow (asks first). */
        void delete(FlowDefinition flow);
        /** Renames the flow; {@code name} is non-blank, stripped and changed. */
        void rename(FlowDefinition flow, String name);
        /** Whether a tab click may switch flow now; a refusal is reported by the host. */
        default boolean canSelect() { return true; }
        /** Whether flows may be reordered, renamed, duplicated or deleted now; a refusal is reported by the host. */
        default boolean canEdit() { return true; }
        /** Extra items of a flow tab's menu. */
        default List<MenuGroup.Entry> flowMenu(FlowDefinition flow) { return List.of(); }
        /** Extra items of a group label's menu; {@code members} in strip order. */
        default List<MenuGroup.Entry> groupMenu(FlowGroup group, List<FlowDefinition> members) { return List.of(); }
        /** Icon left of a tab's name, painted live (e.g. last-run status); null for none. */
        default Icon statusIcon(FlowDefinition flow) { return null; }
        /** Tooltip of a tab's name, computed when shown; null for none. */
        default String tooltip(FlowDefinition flow) { return null; }
    }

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
    private dev.nquangit.corestra.ui.component.ViewRail rail;
    private java.awt.Component railTab;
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
    private java.util.function.BiConsumer<FlowGroup, List<FlowDefinition>> manualGroupAction;
    private InlineEditor renameEditor;
    private final Host host;
    /** True when the strip only selects flows for a workspace shown elsewhere (no per-tab content). */
    private final boolean selectorOnly;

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
        this(controller, api, accessController, executionLog, null);
    }

    /**
     * A flow selector strip for another workspace (Manual Testing): same tabs, groups, drag and drop and rename, no
     * per-tab content; tabs scroll instead of wrapping into rows.
     */
    public FlowTabsPanel(FlowWorkspaceController controller, MontoyaApi api, Host host) {
        this(controller, api, null, new FlowExecutionLog(), Objects.requireNonNull(host, "host"));
    }

    private FlowTabsPanel(FlowWorkspaceController controller, MontoyaApi api, AccessUiController accessController,
                          FlowExecutionLog executionLog, Host host) {
        super(JTabbedPane.TOP);
        this.controller = Objects.requireNonNull(controller, "controller");
        this.api        = Objects.requireNonNull(api, "api");
        this.accessController = accessController;
        this.executionLog = Objects.requireNonNull(executionLog, "executionLog");
        this.settingsRepo = new ProjectSettingsRepository(api.persistence());
        this.selectorOnly = host != null;
        this.host = host != null ? host : new FlowiseHost();
        setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT); // one row, never wraps

        RecordStrip.style(this);
        RecordStrip.bindKeys(this, new RecordStrip.Keys() {
            @Override public void openEnd(boolean last) {
                List<FlowGroups.Entry> strip = last ? entries.reversed() : entries;
                for (FlowGroups.Entry entry : strip) if (entry instanceof FlowGroups.Tab tab) { setSelectedIndex(indexOfFlowTab(tab.flow().id())); return; }
            }
            @Override public void rename() { if (controller.activeFlow() != null) renameFlow(controller.activeFlow()); }
            @Override public void delete() { if (controller.activeFlow() != null && host.canEdit()) host.delete(controller.activeFlow()); }
            @Override public void move(int by) { moveOpenFlow(by); }
            @Override public void menu() {
                if (controller.activeFlow() == null || indexOfFlowTab(controller.activeFlow().id()) < 0) return;
                Rectangle tab = getBoundsAt(getSelectedIndex());
                tabMenu(controller.activeFlow().id()).show(FlowTabsPanel.this, tab.x, tab.y + tab.height);
            }
        });

        putClientProperty("JTabbedPane.tabsPopupPolicy", "never"); // FlatLaf's own list of hidden tabs has no groups and no filter
        JPanel end = new JPanel(new BorderLayout()) {
            @Override public Color getBackground() { return RecordStrip.tray(); }
        };
        end.add(new IconButton(IconButton.Glyph.CHEVRON_DOWN, "All flows: find one by its name or group", HotkeyAction.MANUAL_QUICK_SWITCH, this::chooseFlow), BorderLayout.EAST);
        putClientProperty("JTabbedPane.trailingComponent", end);
        if (!selectorOnly) bindFlowList(this);

        addChangeListener(onTabSelected());
        controller.addFlowChangeListener(this::refresh);
        // Tabs bake their accent colour when built: rebuild them after Burp switches light/dark.
        dev.nquangit.corestra.ui.component.ThemeChanges.onChange(this, () -> { RecordStrip.style(this); rebuildTabs(); });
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
                if (Objects.equals(tab.flow(), controller.activeFlow())) return;
                if (host.canSelect() && controller.setActiveFlow(tab.flow())) return;
                SwingUtilities.invokeLater(this::selectActiveTab); // refused (run lock): snap back
                return;
            }
            SwingUtilities.invokeLater(this::selectActiveTab); // a group label or "+" is never the open tab
        };
    }

    /** Asks the selection vetoes (unsaved rule editor) before the tab changes, so a refused change never shows. */
    @Override public void setSelectedIndex(int index) {
        if (!refreshing && index >= 0 && index < entries.size() && entries.get(index) instanceof FlowGroups.Tab tab
                && !Objects.equals(tab.flow(), controller.activeFlow()) && host.canSelect()
                && !controller.maySelect(tab.flow(), tab.flow().steps().isEmpty() ? null : tab.flow().steps().getFirst())) return;
        super.setSelectedIndex(index);
    }

    @Override public Color getBackground() { return RecordStrip.tray(); }

    private boolean open(FlowDefinition flow) { return getSelectedIndex() >= 0 && indexOfFlowTab(flow.id()) == getSelectedIndex(); }

    private void selectActiveTab() {
        FlowDefinition active = controller.activeFlow();
        int i = active == null ? -1 : indexOfFlowTab(active.id());
        if (i >= 0) setSelectedIndex(i);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Refresh
    // ─────────────────────────────────────────────────────────────────────────

    private dev.nquangit.corestra.http.answer.AnswerRules.Store answerRules;

    void setAnswerRules(dev.nquangit.corestra.http.answer.AnswerRules.Store rules) {
        answerRules = rules;
        if (workspace != null) workspace.setAnswerRules(rules);
    }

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
            boolean rebuild = getTabCount() == 0 || !shown(entries).equals(shown(layout));
            if (workspace == null && !flows.isEmpty() && !selectorOnly) {
                workspace = new FlowWorkspacePanel(controller, api, accessController, executionLog);
                workspace.bindRunKeys(this); // switching flows leaves the focus on the tabs
                if (rail != null) workspace.setViewRail(rail, railTab);
                if (people != null) workspace.setPeople(people);
                if (answerRules != null) workspace.setAnswerRules(answerRules);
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
                        addTab(label.group().name(), new JPanel(new BorderLayout()));
                        setTabComponentAt(i, buildGroupLabel(label));
                        setEnabledAt(i, false); // the arrow keys cross it
                    }
                }

                // Keep the "+" pseudo-tab after all flow tabs.
                // Using a MouseListener on the label directly because JLabel-as-tab-component intercepts
                // mouse events before they reach the JTabbedPane's own selection mechanism.
                addTab("", new JPanel(new BorderLayout())); // an empty flow layout is 10 px high
                JLabel addLabel = new JLabel(" + ");
                Font af = addLabel.getFont();
                if (af != null) addLabel.setFont(af.deriveFont(Font.BOLD));
                addLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                addLabel.setToolTipText(Tooltips.text(selectorOnly ? "New flow, copy from Flowise…" : "Add new flow"));
                addLabel.addMouseListener(new MouseAdapter() {
                    @Override public void mouseClicked(MouseEvent e) {
                        if (SwingUtilities.isLeftMouseButton(e)) host.add(addLabel);
                    }
                });
                setTabComponentAt(getTabCount() - 1, addLabel);
                setEnabledAt(getTabCount() - 1, false); // an arrow key must not open a dialog; the menu has "New flow…"
            }
            entries = layout; // also without a rebuild: a click selects the flow as it is now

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

    /** What the built tabs show of {@code layout}; menus, status and tooltips are read when they open. */
    private static List<Object> shown(List<FlowGroups.Entry> layout) {
        return layout.stream().map(entry -> entry instanceof FlowGroups.Tab tab
                ? (Object) java.util.Arrays.asList(tab.flow().id(), tab.flow().name(), tab.group()) : entry).toList();
    }

    private void rebuildTabs() {
        entries = List.of();
        refresh();
    }

    /** The flow list last shown, so that its key closes it again. */
    private javax.swing.JPopupMenu flowList;

    /** Opens the flow list with its key while {@code scope} is on screen, also right after a click on a tab title above it. */
    public void bindFlowList(JComponent scope) {
        scope.getActionMap().put("corestra.flowList", new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) { if (!ChooserPopup.close(flowList)) chooseFlow(); }
            @Override public boolean isEnabled() { return scope.isShowing(); }
        });
        HotkeyBinder.bind(scope, WHEN_IN_FOCUSED_WINDOW, HotkeyAction.MANUAL_QUICK_SWITCH, "corestra.flowList");
    }

    /** The list of all flows, also those a folded group or the width of the strip hides. */
    void chooseFlow() {
        ChooserPopup.show(this, "Open a flow", "Type a part of its name or group", flowOptions());
        flowList = ChooserPopup.keyed();
    }

    /** Flows in no group first, then each group under its heading, both in the order of the strip. */
    List<ChooserPopup.Option> flowOptions() {
        List<FlowGroup> groups = groups();
        List<List<FlowDefinition>> blocks = new ArrayList<>(List.of(new ArrayList<>()));
        List<String> headings = new ArrayList<>();
        for (FlowGroups.Entry entry : FlowGroups.layout(controller.flows(), groups.stream().map(g -> g.withCollapsed(false)).toList(), null)) {
            if (entry instanceof FlowGroups.Label label) { headings.add(label.group().name()); blocks.add(new ArrayList<>()); }
            else if (entry instanceof FlowGroups.Tab tab) (tab.group() == null ? blocks.getFirst() : blocks.getLast()).add(tab.flow());
        }
        headings = new ArrayList<>(UniqueLabels.of(headings));
        headings.addFirst(null);
        FlowDefinition active = controller.activeFlow();
        List<ChooserPopup.Option> options = new ArrayList<>();
        for (int b = 0; b < blocks.size(); b++) {
            List<String> names = UniqueLabels.of(blocks.get(b).stream().map(FlowDefinition::name).toList());
            for (int i = 0; i < names.size(); i++) {
                FlowDefinition flow = blocks.get(b).get(i);
                String size = flow.steps().size() == 1 ? "1 step" : flow.steps().size() + " steps";
                options.add(new ChooserPopup.Option(names.get(i), flow.enabled() ? size : "off · " + size, active != null && active.id().equals(flow.id()), false,
                        () -> currentFlow(flow).ifPresent(now -> { if (host.canSelect()) controller.setActiveFlow(now); })).inGroup(headings.get(b)));
            }
        }
        options.add(new ChooserPopup.Option("New flow…", "", false, true, () -> host.create(this)));
        return options;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Tab component builder
    // ─────────────────────────────────────────────────────────────────────────

    private Component buildFlowTabComponent(FlowDefinition flow, FlowGroup group) {
        final Color accent = group == null ? resolveAccent(flow) : palette()[group.color()];

        JLabel name = new JLabel(flow.name(), host.statusIcon(flow), JLabel.LEADING) {
            @Override public String getToolTipText() { return Tooltips.text(host.tooltip(flow)); } // live: run state changes
            @Override public Color getForeground() { return RecordStrip.text(open(flow)); }
        };
        name.setName("flowTabName");
        if (name.getIcon() != null) name.setIconTextGap(5);
        javax.swing.ToolTipManager.sharedInstance().registerComponent(name);
        Font base = UIManager.getFont("Label.font");
        if (base != null) name.setFont(base);

        // Only the open tab shows its ×; the others keep the room, so no tab moves when another one opens.
        JButton close = new JButton("×") {
            @Override public boolean contains(int x, int y) { return open(flow) && super.contains(x, y); }
            @Override protected void paintComponent(Graphics g) { if (open(flow)) super.paintComponent(g); }
            @Override protected void processMouseEvent(MouseEvent e) {
                if (e.getClickCount() < 2) super.processMouseEvent(e); // a double click that opened this tab must not delete it
            }
        };
        close.setOpaque(false);
        close.setContentAreaFilled(false);
        close.setBorderPainted(false);
        close.setFocusPainted(false);
        close.setFocusable(false); // Tab must not stop on every ×, where Space would delete; the tab menu deletes too
        close.setMargin(new Insets(0, 4, 0, 0));
        close.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        Font cf = close.getFont();
        if (cf != null) close.setFont(cf.deriveFont(cf.getSize2D() + 1f));
        close.setToolTipText("Delete this flow");
        close.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { close.setForeground(dev.nquangit.corestra.ui.component.UiPalette.Tone.BAD.foreground()); }
            @Override public void mouseExited(MouseEvent e)  { close.setForeground(UIManager.getColor("Label.foreground")); }
        });
        close.addActionListener(e -> { if (open(flow) && host.canEdit()) host.delete(currentFlow(flow).orElse(flow)); }); // the tab outlives edits of the flow

        boolean dot = group == null && name.getIcon() == null; // Manual Testing's icon already is a dot: the run state
        JPanel panel = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

                // The flow's own colour is a dot, its group's a line along the bottom.
                boolean open = open(flow);
                RecordStrip.paintCard(g2, getWidth(), getHeight(), open, open && FlowTabsPanel.this.isFocusOwner(), group == null ? null : accent);
                g2.setColor(accent);
                if (dot) g2.fillOval(9, getHeight() / 2 - 3, 7, 7);

                g2.dispose();
            }
        };
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.X_AXIS));
        panel.setBorder(BorderFactory.createEmptyBorder(RecordStrip.PAD, dot ? 21 : 10, RecordStrip.PAD, 9));
        panel.add(name);
        panel.add(close);

        MouseAdapter handler = buildTabHandler(() -> buildTabContextMenu(currentFlow(flow).orElse(flow), group), flow);
        installHandler(panel, handler, close);
        installDrag(panel, new FlowGroups.Tab(flow, group), close);

        return panel;
    }

    private MouseAdapter buildTabHandler(java.util.function.Supplier<JPopupMenu> menu, FlowDefinition flow) {
        return new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e) || refreshing || suppressClick) return;
                if (e.getClickCount() == 1) requestFocusInWindow(); // the arrow keys go on from the clicked tab
                // By id: a rename committed by this click rebuilds the tabs and detaches this panel.
                int i = indexOfFlowTab(flow.id());
                if (i >= 0) setSelectedIndex(i);
                if (e.getClickCount() == 2) SwingUtilities.invokeLater(() -> renameFlow(flow));
            }
            @Override public void mousePressed(MouseEvent e)  { if (e.isPopupTrigger()) menu.get().show(e.getComponent(), e.getX(), e.getY()); }
            @Override public void mouseReleased(MouseEvent e) { if (e.isPopupTrigger()) menu.get().show(e.getComponent(), e.getX(), e.getY()); }
        };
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

    /** Puts the workspace's step views on the root rail as views of root tab {@code tab} (now, or once it exists). */
    void setViewRail(dev.nquangit.corestra.ui.component.ViewRail rail, java.awt.Component tab) {
        this.rail = Objects.requireNonNull(rail, "rail");
        railTab = tab;
        if (workspace != null) workspace.setViewRail(rail, tab);
    }

    private java.util.function.Supplier<java.util.List<dev.nquangit.corestra.session.SessionHeaderChoice>> people;
    void setPeople(java.util.function.Supplier<java.util.List<dev.nquangit.corestra.session.SessionHeaderChoice>> people) { this.people = people; if (workspace != null) workspace.setPeople(people); }

    /** Installs the copy action in flow tab context menus, without a workspace toolbar. */
    public void setManualTestingAction(java.util.function.Consumer<FlowDefinition> action) {
        manualTestingAction = Objects.requireNonNull(action, "action");
    }

    /**
     * Adds "Test this flow…" to every tab menu.
     *
     * @param tests what tests and functions need a flow, by its id: named before the flow is deleted
     */
    public void setTestAction(java.util.function.Consumer<FlowDefinition> action, java.util.function.Function<String, List<String>> tests) {
        testAction = Objects.requireNonNull(action, "action");
        testsOf = Objects.requireNonNull(tests, "tests");
    }
    private java.util.function.Function<String, List<String>> testsOf = id -> List.of();
    private java.util.function.Consumer<FlowDefinition> testAction;
    /** Adds "Make a function of this flow…" to every tab menu. */
    public void setFunctionAction(java.util.function.Consumer<FlowDefinition> action) { functionAction = Objects.requireNonNull(action, "action"); }
    private java.util.function.Consumer<FlowDefinition> functionAction;

    private JPopupMenu buildTabContextMenu(FlowDefinition flow, FlowGroup group) {
        List<MenuGroup.Entry> items = new java.util.ArrayList<>();
        items.add(menuEntry(MenuGroup.EDIT, "Rename…", () -> SwingUtilities.invokeLater(() -> renameFlow(flow))));
        items.add(menuEntry(MenuGroup.CREATE, "New flow…", () -> SwingUtilities.invokeLater(() -> host.create(this))));
        items.add(menuEntry(MenuGroup.CREATE, "Duplicate", () -> duplicateFlow(flow)));
        if (testAction != null) items.add(menuEntry(MenuGroup.RUN, "Test this flow…", () -> SwingUtilities.invokeLater(() -> testAction.accept(flow))));
        if (functionAction != null) items.add(menuEntry(MenuGroup.CREATE, "Make a function of this flow…", () -> SwingUtilities.invokeLater(() -> functionAction.accept(flow))));
        items.addAll(host.flowMenu(flow));
        items.add(new MenuGroup.Entry(MenuGroup.EDIT, addToGroupMenu(flow)));
        if (group != null) {
            items.add(menuEntry(MenuGroup.EDIT, "Remove from group", () -> saveGroups(FlowGroups.unassign(groups(), flow.id()))));
        } else {
            // A grouped flow takes its group's colour.
            items.add(new MenuGroup.Entry(MenuGroup.EDIT, colorMenu(resolveColorIndex(flow),
                    i -> { saveColorIndex(flow.id(), i); rebuildTabs(); })));
        }
        if (group != null) items.add(foldEntry(group));
        items.addAll(foldAllEntries());
        items.add(menuEntry(MenuGroup.DELETE, "Delete…", () -> { if (host.canEdit()) host.delete(flow); }));
        return MenuGroup.popup(items);
    }

    private MenuGroup.Entry foldEntry(FlowGroup group) {
        return menuEntry(MenuGroup.EDIT, group.collapsed() ? "Expand group" : "Collapse group",
                () -> updateGroup(group.id(), g -> g.withCollapsed(!group.collapsed())));
    }

    /** "Collapse all groups" and "Expand all groups", each while it would change something. */
    private List<MenuGroup.Entry> foldAllEntries() {
        List<MenuGroup.Entry> items = new ArrayList<>();
        for (boolean fold : new boolean[]{true, false}) {
            if (groups().stream().anyMatch(g -> g.collapsed() != fold)) items.add(menuEntry(MenuGroup.EDIT, fold ? "Collapse all groups" : "Expand all groups",
                    () -> saveGroups(groups().stream().map(g -> g.withCollapsed(fold)).toList())));
        }
        return items;
    }

    /** The context menu of a flow's tab as it opens now; for tests. */
    JPopupMenu tabMenu(String flowId) {
        FlowGroups.Tab tab = (FlowGroups.Tab) entries.get(indexOfFlowTab(flowId));
        return buildTabContextMenu(currentFlow(tab.flow()).orElse(tab.flow()), tab.group());
    }

    /** Flowise menu items: analysis, enable toggle, copy to Manual Testing, Access Testing helpers. */
    private List<MenuGroup.Entry> flowiseMenu(FlowDefinition flow) {
        List<MenuGroup.Entry> items = new ArrayList<>();
        items.add(menuEntry(MenuGroup.SUGGEST, "Analyze & apply rules…",
                () -> currentFlow(flow).ifPresent(current -> FlowRuleAnalysisAction.run(this, controller, current))));
        MenuGroup.Entry toggle = menuEntry(MenuGroup.EDIT, flow.enabled() ? "Disable" : "Enable",
                () -> currentFlow(flow).ifPresent(current -> controller.updateFlow(new FlowDefinition(
                        current.id(), current.name(), current.description(), !current.enabled(),
                        current.steps(), current.rules(), current.aggregation(), current.triggerConfig()))));
        toggle.item().setToolTipText("Disabled flows are skipped by session handling and auto-trigger");
        items.add(toggle);
        MenuGroup.Entry mermaid = menuEntry(MenuGroup.CLIPBOARD, "Copy as Mermaid diagram", () -> currentFlow(flow).ifPresent(current -> {
            try {
                java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(FlowMermaid.of(current)), null);
            } catch (IllegalStateException busy) { // Windows: another program holds the clipboard
                dev.nquangit.corestra.ui.component.Toast.warn(this, "Not copied: another program is using the clipboard. Try again.");
                return;
            }
            dev.nquangit.corestra.ui.component.Toast.info(this, "Copied a Mermaid sequence diagram of \"" + current.name() + "\"");
        }));
        mermaid.item().setToolTipText("Text of a sequence diagram for a report: requests, status codes and the names of the values passed on, not the values. Paths are copied as captured.");
        mermaid.item().setEnabled(flow.steps().stream().anyMatch(step -> step.enabled()));
        items.add(mermaid);

        if (manualTestingAction != null) {
            items.add(menuEntry(MenuGroup.CREATE, "Copy to Manual Testing", () -> controller.flows().stream()
                    .filter(f -> f.id().equals(flow.id())).findFirst().ifPresent(manualTestingAction)));
        }

        if (accessController != null) {
            items.add(menuEntry(MenuGroup.SUGGEST, "Add Flow as Access Target", () -> addFlowAsAccessTarget(flow)));
            items.add(menuEntry(MenuGroup.SUGGEST, "Add Flow Last Step as Matrix Target", () -> addFlowLastStepAsMatrixTarget(flow)));
            items.add(menuEntry(MenuGroup.SUGGEST, "Create Templates from Flow Steps", () -> createTemplatesFromFlowSteps(flow)));
            MenuGroup.Entry createProvider = menuEntry(MenuGroup.SUGGEST, "Create Auth Provider from Flow…",
                    () -> currentFlow(flow).ifPresent(current ->
                            dev.nquangit.corestra.ui.access.AuthProviderEditor.createFromFlow(this, accessController, current)));
            createProvider.item().setToolTipText("Opens the Auth Provider editor with this flow as the login flow");
            createProvider.item().setEnabled(!accessController.isPlanRunning());
            items.add(createProvider);
        }
        return items;
    }

    /** Adds "Copy group to Manual Testing" to group label menus; receives the group and its flows in strip order. */
    public void setManualGroupAction(java.util.function.BiConsumer<FlowGroup, List<FlowDefinition>> action) {
        manualGroupAction = Objects.requireNonNull(action, "action");
    }

    /** The Flowise behaviour of the strip (groups in {@code ProjectSettings.flowGroups}). */
    private final class FlowiseHost implements Host {
        @Override public List<FlowGroup> groups() { return settingsRepo.load().flowGroups(); }
        @Override public void saveGroups(List<FlowGroup> groups) { settingsRepo.save(settingsRepo.load().withFlowGroups(groups)); }
        @Override public void add(Component anchor) { addFlow(); }
        @Override public FlowDefinition duplicate(FlowDefinition flow) {
            FlowDefinition copy = FlowTabsPanel.copyOf(flow, flow.name() + " (copy)");
            saveColorIndex(copy.id(), controller.flows().size() % ACCENT_LIGHT.length);
            controller.addFlow(copy);
            return copy;
        }
        @Override public FlowDefinition copyOf(FlowDefinition flow, String name) { return FlowTabsPanel.copyOf(flow, name); }
        @Override public void delete(FlowDefinition flow) { deleteFlow(flow); }
        @Override public void rename(FlowDefinition stale, String name) {
            currentFlow(stale).ifPresent(flow -> controller.updateFlow(new FlowDefinition(flow.id(), name, flow.description(),
                    flow.enabled(), flow.steps(), flow.rules(), flow.aggregation(), flow.triggerConfig())));
        }
        @Override public List<MenuGroup.Entry> flowMenu(FlowDefinition flow) { return flowiseMenu(flow); }
        @Override public List<MenuGroup.Entry> groupMenu(FlowGroup group, List<FlowDefinition> members) {
            if (manualGroupAction == null) return List.of();
            MenuGroup.Entry copy = menuEntry(MenuGroup.CREATE, "Copy group to Manual Testing",
                    () -> manualGroupAction.accept(group, members(group)));
            copy.item().setToolTipText("Copies every flow of the group (and the flows they trigger, once) into a new Manual Testing group");
            return List.of(copy);
        }
    }

    private static MenuGroup.Entry menuEntry(MenuGroup group, String label, Runnable action) {
        JMenuItem item = new JMenuItem(label);
        item.addActionListener(e -> action.run());
        return new MenuGroup.Entry(group, item);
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
        return host.groups();
    }

    private void saveGroups(List<FlowGroup> groups) {
        // Pruned only on explicit edits: an empty or failed flow load must never wipe stored groups.
        List<FlowGroup> pruned = FlowGroups.prune(groups, controller.flows().stream().map(FlowDefinition::id).toList());
        host.saveGroups(pruned);
        rebuildTabs();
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
            item.setToolTipText(Tooltips.text(g.name()));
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
        List<FlowGroup> groups = groups();
        return controller.flows().stream().filter(f -> FlowGroups.groupOf(groups, f.id())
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
        if (!host.canEdit()) return;
        group(groupId).ifPresent(g -> {
            List<FlowDefinition> members = members(g);
            if (members.isEmpty()) return;
            // Only the group name gets "(copy)"; labels show "Group → Flow", so copies stay distinct.
            List<FlowDefinition> copies = members.stream().map(f -> host.copyOf(f, f.name())).toList();
            controller.addFlows(copies);
            FlowGroup copy = new FlowGroup(UUID.randomUUID().toString(),
                    Duplicates.copyName(g.name(), groups().stream().map(FlowGroup::name).toList()),
                    g.color(), false, copies.stream().map(FlowDefinition::id).toList());
            List<FlowGroup> next = FlowGroups.add(groups(), copy);
            saveGroups(next); // before the order: a refused reorder must not leave the copies loose
            controller.reorderFlows(FlowGroups.moveGroup(controller.flows(), next, copy.id(),
                    new FlowGroups.Label(g, members.size()), true));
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
    public void drop(FlowGroups.Entry dragged, int index, boolean after) {
        if (!host.canEdit()) return;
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

    /** Moves the open flow one place: inside its group, or past a whole group when it is in none. Joining and leaving a group is for the mouse and the menu. */
    void moveOpenFlow(int by) {
        int from = getSelectedIndex(), to = from + by;
        if (from < 0 || from >= entries.size() || to < 0 || to >= entries.size() || !(entries.get(from) instanceof FlowGroups.Tab own)) return;
        FlowGroup next = entries.get(to) instanceof FlowGroups.Tab tab ? tab.group() : ((FlowGroups.Label) entries.get(to)).group();
        if (own.group() == null && next != null) drop(new FlowGroups.Label(next, 0), from, by < 0); // the group goes to the other side
        else if (entries.get(to) instanceof FlowGroups.Tab && (own.group() == null || own.group().id().equals(next == null ? null : next.id()))) drop(own, to, by > 0);
    }

    @Override
    public void paint(Graphics g) {
        super.paint(g);
        if (dragSource == null || dropIndex < 0 || dropIndex >= getTabCount()) return;
        Rectangle r = getBoundsAt(dropIndex);
        if (r == null) return;
        g.setColor(dev.nquangit.corestra.ui.component.UiPalette.selectionBar());
        g.fillRect((dropAfter ? r.x + r.width : r.x) - 1, r.y, 3, r.height);
    }

    /** A group label: click toggles collapse, right-click offers rename/colour/ungroup. */
    private Component buildGroupLabel(FlowGroups.Label label) {
        FlowGroup group = label.group();
        Color accent = palette()[group.color()];
        JLabel arrow = new JLabel(new dev.nquangit.corestra.ui.component.Chevron(group.collapsed(), 8));
        arrow.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 6));
        JLabel name = new JLabel(group.name());
        JLabel count = new JLabel("  " + label.size());
        Font base = UIManager.getFont("Label.font");
        if (base != null) {
            name.setFont(base.deriveFont(Font.BOLD));
            count.setFont(base);
        }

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
        panel.setToolTipText(Tooltips.text(group.name() + " (" + label.size() + " flows) - click to "
                + (group.collapsed() ? "expand" : "collapse")));

        MouseAdapter handler = new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && !refreshing && !suppressClick)
                    updateGroup(group.id(), g -> g.withCollapsed(!g.collapsed()));
            }
            @Override public void mousePressed(MouseEvent e)  { if (e.isPopupTrigger()) buildGroupMenu(group, name).show(e.getComponent(), e.getX(), e.getY()); }
            @Override public void mouseReleased(MouseEvent e) { if (e.isPopupTrigger()) buildGroupMenu(group, name).show(e.getComponent(), e.getX(), e.getY()); }
        };
        installHandler(panel, handler, null);
        installDrag(panel, label, null);
        return panel;
    }

    private JPopupMenu buildGroupMenu(FlowGroup group, JLabel name) {
        MenuGroup.Entry duplicate = menuEntry(MenuGroup.CREATE, "Duplicate group", () -> duplicateGroup(group.id()));
        duplicate.item().setToolTipText("Copies every flow of the group into a new group placed after it");
        MenuGroup.Entry ungroup = menuEntry(MenuGroup.DELETE, "Ungroup",
                () -> saveGroups(FlowGroups.ungroup(groups(), group.id())));
        ungroup.item().setToolTipText("Keeps the flows, removes only the group");
        List<MenuGroup.Entry> groupItems = new ArrayList<>(List.of(
                menuEntry(MenuGroup.CREATE, "Add flow…", () -> SwingUtilities.invokeLater(() -> chooseFlowForGroup(group))),
                duplicate,
                menuEntry(MenuGroup.EDIT, "Rename…", () -> SwingUtilities.invokeLater(() -> {
                    if (renameEditor != null) renameEditor.commit();
                    renameEditor = InlineEditor.start(name, value -> updateGroup(group.id(), g -> g.withName(value)));
                })),
                foldEntry(group),
                new MenuGroup.Entry(MenuGroup.EDIT, colorMenu(group.color(), i -> updateGroup(group.id(), g -> g.withColor(i)))),
                ungroup));
        groupItems.addAll(foldAllEntries());
        groupItems.addAll(host.groupMenu(group, members(group)));
        return MenuGroup.popup(groupItems);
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
        if (!host.canEdit()) return;
        int idx = indexOfFlowTab(stale.id());
        if (idx < 0 || !(getTabComponentAt(idx) instanceof Container tab) || tab.getComponentCount() == 0
                || !(tab.getComponent(0) instanceof JLabel label)) return;
        renameEditor = InlineEditor.start(label, name -> host.rename(stale, name));
    }

    private void duplicateFlow(FlowDefinition flow) {
        if (!host.canEdit()) return;
        FlowDefinition copy = host.duplicate(flow);
        if (copy == null) return;
        FlowGroups.groupOf(groups(), flow.id()).ifPresent(g -> saveGroups(FlowGroups.assign(groups(), copy.id(), g.id())));
        controller.setActiveFlow(copy);
    }

    private static FlowDefinition copyOf(FlowDefinition flow, String name) {
        return new FlowDefinition(UUID.randomUUID().toString(), name, flow.description(), flow.enabled(),
                flow.steps(), flow.rules(), AggregationPlan.disabled(), FlowTriggerConfig.none());
    }

    private void deleteFlow(FlowDefinition flow) {
        List<String> users = usersOf(flow.id());
        String message = "Delete flow \"" + flow.name() + "\" and its " + flow.steps().size()
                + (flow.steps().size() == 1 ? " step?" : " steps?") + (users.isEmpty() ? "" : "\n\nStops working without it:\n• " + String.join("\n• ", users));
        if (MessageDialogs.confirm(this, message, "Delete flow", "Delete flow", "Keep")) controller.removeFlow(flow);
    }

    /** What runs this flow by id: other flows, functions, scenario tests, Auth Providers, standalone Session profiles, Matrix setup and teardown. Access targets keep their own copy; what is off is left out. */
    public List<String> usersOf(String flowId) {
        List<String> users = new ArrayList<>();
        for (FlowDefinition other : controller.flows()) {
            if (other.id().equals(flowId)) continue;
            boolean runs = java.util.stream.Stream.concat(other.rules().sharedConditionActionRules().stream(),
                            other.steps().stream().flatMap(step -> step.conditionActionRules().stream()))
                    .filter(rule -> rule.enabled()).flatMap(rule -> rule.actions().stream())
                    .anyMatch(action -> action.enabled() && action.type() == StepActionType.TRIGGER_FLOW && flowId.equals(action.parameters().get("flowId")));
            if (runs) users.add("Flow \"" + other.name() + "\"");
        }
        users.addAll(testsOf.apply(flowId));
        if (accessController == null) return users;
        for (AuthProvider provider : accessController.authProviders()) {
            if (!provider.enabled()) continue;
            List<String> jobs = new ArrayList<>();
            if (flowId.equals(provider.loginFlowId())) jobs.add("login");
            if (flowId.equals(provider.refreshFlowId())) jobs.add("refresh");
            if (flowId.equals(provider.validateFlowId())) jobs.add("validate");
            if (flowId.equals(provider.keepAlive().flowId())) jobs.add("keep-alive");
            if (!jobs.isEmpty()) users.add("Auth Provider \"" + provider.name() + "\" (" + String.join(", ", jobs) + ")");
        }
        users.addAll(accessController.sessionFlowUsers(flowId));
        List<String> rows = accessController.testCases().stream().filter(row -> row.enabled()
                        && (row.setup().mode() == dev.nquangit.corestra.access.matrix.SetupMode.RUN_SETUP_FLOW && flowId.equals(row.setup().setupFlowId())
                        || row.teardown().mode() != dev.nquangit.corestra.access.teardown.TeardownMode.NONE && flowId.equals(row.teardown().teardownFlowId())))
                .map(row -> row.name()).toList();
        if (!rows.isEmpty()) users.add((rows.size() == 1 ? "1 Matrix row" : rows.size() + " Matrix rows") + " (setup or teardown): "
                + String.join(", ", rows.subList(0, Math.min(3, rows.size()))) + (rows.size() > 3 ? ", …" : ""));
        return users;
    }

    private void addFlowAsAccessTarget(FlowDefinition flow) {
        try {
            AccessFlowTarget target = accessController.createFlowTargetFromFlow(flow, "", List.of());
            Toast.success(this, "Created Access flow target \"" + target.name() + "\" (off): Access Testing > Flow Targets");
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(),
                    "Flow Target", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void addFlowLastStepAsMatrixTarget(FlowDefinition flow) {
        MatrixTargetPanel form = new MatrixTargetPanel(accessController);
        if (!dev.nquangit.corestra.ui.component.FormDialogs.showForm(this,
                dev.nquangit.corestra.ui.component.FormDialogs.pickOnly(form), "Add Flow Last Step as Matrix Target")) {
            return;
        }
        try {
            AccessFlowTarget target = accessController.createFlowTargetFromFlow(flow, "", List.of());
            accessController.addFlowTargetAsMatrixTarget(
                    target,
                    form.authProfileId(),
                    form.dataProfileId(),
                    form.expected());
            Toast.success(this, "Created Matrix row for \"" + target.name() + "\" (off): Access Testing > Matrix");
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(),
                    "Matrix Target", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void createTemplatesFromFlowSteps(FlowDefinition flow) {
        try {
            List<?> saved = accessController.createTemplatesFromFlowSteps(flow);
            Toast.success(this, "Created or reused " + saved.size() + " Access Templates (new ones are off): Access Testing > Templates");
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
            for (AuthProfile profile : AuthProfile.anonymousLast(accessController.activeAuthProfiles())) {
                auth.addItem(new ComboItem(profile.id(), profile.label()));
            }
            data.addItem(new ComboItem("", ""));
            for (DataProfile profile : accessController.dataProfiles()) {
                data.addItem(new ComboItem(profile.id(), accessController.label(profile)));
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
