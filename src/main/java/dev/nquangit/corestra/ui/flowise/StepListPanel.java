package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.ThemeBorder;
import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.ui.component.EnumLabels;
import dev.nquangit.corestra.ui.component.FilterField;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.dependency.SetupSuggestionResult;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.variable.RenderMode;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.FlowStepEffective;
import dev.nquangit.corestra.flow.OrganizerLogMode;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.flow.TargetRule;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.flow.execution.ExecutionResult;
import dev.nquangit.corestra.flow.execution.StepExecutionRecord;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.InlineEditor;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.PathText;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UiTheme;
import dev.nquangit.corestra.ui.component.UndoSlot;
import dev.nquangit.corestra.manual.ManualRunProgress;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.SwingConstants;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.JTextArea;
import javax.swing.UIManager;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Displays the ordered list of {@link FlowStep} instances for the active flow.
 *
 * <p>Each step is a plain {@link JPanel} row — no {@code JList} renderer pipeline.
 * Drag-and-drop reordering is implemented via mouse listeners and a painted drop
 * indicator line.
 */
public final class StepListPanel extends JPanel {

    private final FlowWorkspaceController controller;
    private final AccessUiController accessController;
    private final Presentation presentation;
    private Set<String> edited = Set.of(), renderedEdited = Set.of();
    private final JPanel listContainer;
    private final JPanel settingsRow;
    private final JLabel settingsLabel = new JLabel("\u2699 Flow settings");
    private final JLabel settingsBadge = new JLabel();
    private final JButton addFooter = dev.nquangit.corestra.ui.component.StyledButton.ghost("+ Add step");

    private FlowDefinition renderedFlow; // null = rebuild every row
    private boolean renderedDark;
    private Color renderedBackground;
    private boolean executionProgressEnabled;
    private String executionFlowId;
    private String followedStepId; // the running step the list last scrolled to
    private Map<String, ManualRunProgress.Status> executionStatuses = Map.of(), renderedStatuses = Map.of();
    // Manual actor lanes: one status per lane per step, drawn as pills in the lane color. Empty = single-run mode.
    private Map<String, List<ManualRunProgress.Status>> laneStatuses = Map.of(), renderedLaneStatuses = Map.of();
    private List<Color> laneColors = List.of();
    private List<String> laneNames = List.of();
    private int focusLane;
    // Last rendered selection; only refresh() updates it from the controller.
    private String  selectedStepId  = null;
    private String  draggedStepId   = null;
    private int     dropTargetIndex = -1;
    private int     dropIndicatorY  = -1;
    // Name label of each rendered row, so Rename can edit it in place.
    private final Map<String, JLabel> nameLabels = new java.util.HashMap<>();
    private InlineEditor renameEditor;
    private boolean breakpointGutterEnabled;
    private Predicate<String> isBreakpoint = ignored -> false;
    private Consumer<String> breakpointToggle = ignored -> { };
    // Run in progress: rows still select (to view a request) but nothing that edits the list works.
    private boolean locked;
    private Consumer<FlowStep> conditionHintAction = ignored -> { };
    private ExecutionResult renderedResult;
    final UndoSlot undo = new UndoSlot();
    // Filtered-out rows are only invisible, so component index == step index stays true.
    private final FilterField filter;
    private final JPanel filterBar = new JPanel(new BorderLayout(0, 2));
    private final JButton noMatch = dev.nquangit.corestra.ui.component.StyledButton.ghost("");
    private String filteredFlowId;
    // Which step gives which value to the selected one (Flowise rows only; null in Manual Testing).
    private final ValueLinks links;
    private Map<String, String> renderedTags = Map.of();

    /** Chooses roomier Flowise rows or the existing compact manual-testing layout. */
    public enum Presentation { COMPACT, FLOWISE }

    public StepListPanel(FlowWorkspaceController controller) {
        this(controller, null);
    }

    /**
     * Creates a step list with optional Access Testing workflow actions.
     *
     * @param controller flow workspace controller
     * @param accessController optional Access Testing controller
     */
    public StepListPanel(FlowWorkspaceController controller, AccessUiController accessController) {
        this(controller, accessController, Presentation.COMPACT);
    }

    /** Creates a request list with an explicit workspace presentation, without changing request data. */
    public StepListPanel(FlowWorkspaceController controller, AccessUiController accessController, Presentation presentation) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller, "controller");
        this.accessController = accessController;
        this.presentation = Objects.requireNonNull(presentation, "presentation");
        setMinimumSize(new java.awt.Dimension(160, 0));
        setPreferredSize(new java.awt.Dimension(presentation == Presentation.FLOWISE ? FlowWorkspacePanel.LEFT_COLUMN_WIDTH : 260, 300));

        listContainer = new RowsPanel() {
            @Override
            protected void paintChildren(Graphics g) {
                super.paintChildren(g);
                // Draw drag-drop indicator line while dragging.
                if (draggedStepId != null && dropIndicatorY >= 0) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(UiPalette.selectionBar());
                    g2.setStroke(new BasicStroke(2f));
                    g2.drawLine(8, dropIndicatorY, getWidth() - 8, dropIndicatorY);
                    // Arrow nubs on each end
                    g2.fillOval(4, dropIndicatorY - 3, 6, 6);
                    g2.fillOval(getWidth() - 10, dropIndicatorY - 3, 6, 6);
                    g2.dispose();
                }
            }
        };
        listContainer.setLayout(new BoxLayout(listContainer, BoxLayout.Y_AXIS));
        listContainer.setOpaque(true);
        listContainer.setFocusable(true);
        transfer = new RuleTransfer(controller);
        installRuleKeys();

        JScrollPane scroll = new JScrollPane(listContainer);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setOpaque(true);

        add(scroll, BorderLayout.CENTER);
        links = presentation == Presentation.FLOWISE ? new ValueLinks(listContainer, this::goTo, this::refresh) : null;
        if (links != null) {
            scroll.setRowHeaderView(links.lanes);
            scroll.getRowHeader().setOpaque(true);
            scroll.getViewport().addChangeListener(event -> links.lanes.repaint());
        }
        // Pinned above the steps but outside listContainer, so component index == step index stays true
        // and the row can never be dragged, dropped on or deleted.
        settingsRow = buildSettingsRow();
        addFooter.setName("addStepFooter");
        addFooter.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        addFooter.setToolTipText("Add a request to this flow");
        addFooter.addActionListener(e -> addFooterPressed());
        addFooter.setVisible(false);
        filter = new FilterField("Filter steps by name, method, path or host", this, text -> showMatching());
        filter.setName("stepFilter");
        noMatch.setName("stepFilterNoMatch");
        noMatch.addActionListener(e -> filter.setText(""));
        filterBar.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        filterBar.add(filter, BorderLayout.CENTER);
        filterBar.add(noMatch, BorderLayout.SOUTH);
        filterBar.setVisible(false);
        JPanel top = new JPanel(new BorderLayout());
        top.add(settingsRow, BorderLayout.NORTH);
        top.add(filterBar, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);
        // Rows bake theme colours when built: rebuild them after Burp switches light/dark.
        dev.nquangit.corestra.ui.component.ThemeChanges.onChange(this, this::rebuildRows);
        if (presentation == Presentation.FLOWISE) addHeaderControl(addFooter);
        else {
            JPanel footer = new JPanel(new BorderLayout());
            footer.setBorder(BorderFactory.createCompoundBorder(
                    ThemeBorder.hairline(1, 0, 0, 0), BorderFactory.createEmptyBorder(2, 4, 2, 4)));
            footer.add(addFooter, BorderLayout.WEST);
            add(footer, BorderLayout.SOUTH);
        }
        // Rows have their own listeners, so only presses on the empty area reach these components.
        MouseAdapter emptyArea = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { maybeShow(e); }
            @Override public void mouseReleased(MouseEvent e) { maybeShow(e); }
            private void maybeShow(MouseEvent e) {
                if (!e.isPopupTrigger() || !isEnabled() || locked) return;
                JPopupMenu menu = emptyAreaMenu();
                if (menu.getComponentCount() > 0) menu.show(e.getComponent(), e.getX(), e.getY());
            }
        };
        listContainer.addMouseListener(emptyArea);
        scroll.getViewport().addMouseListener(emptyArea);

        controller.addFlowChangeListener(this::refresh);
        refresh();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Refresh
    // ─────────────────────────────────────────────────────────────────────────

    /** Applies transient progress to this workspace only; no controller updates or persistence writes occur. Call on the EDT. */
    public void setExecutionStatuses(String flowId, Map<String, ManualRunProgress.Status> statuses) {
        setStatuses(flowId, statuses, Map.of(), List.of());
    }

    /** Marks the requests that differ from the version they count from (Manual Testing). Call on the EDT. */
    public void setEditedSteps(Set<String> stepIds) {
        if (edited.equals(stepIds)) return;
        edited = Set.copyOf(stepIds);
        refresh();
    }

    /** Run when the "⑂ If" badge of a Flowise row is clicked (after selecting that step), e.g. to show the If/Then tab. */
    public void setConditionHintAction(Consumer<FlowStep> action) {
        conditionHintAction = Objects.requireNonNull(action, "action");
    }

    /** Locks reorder, enable toggles, remove, rename, breakpoints and the context menus; selection keeps working. Call on the EDT. */
    public void setLocked(boolean value) {
        if (locked == value) return;
        locked = value;
        refreshAddFooter();
        renderedFlow = null;
        refresh();
    }

    /** Enables the optional breakpoint gutter and context actions; disabled by default. Call on the EDT. */
    public void setBreakpointGutter(boolean enabled, Predicate<String> isBreakpoint, Consumer<String> toggle) {
        breakpointGutterEnabled = enabled;
        this.isBreakpoint = enabled ? Objects.requireNonNull(isBreakpoint, "isBreakpoint") : ignored -> false;
        breakpointToggle = enabled ? Objects.requireNonNull(toggle, "toggle") : ignored -> { };
        renderedFlow = null;
        refresh();
    }

    /**
     * Multi-actor variant: one status per lane (in lane order) per step, drawn as one pill per lane in {@code laneColors}
     * labelled by {@code laneNames}. The number's colour, state label and HTTP badge follow lane {@code focusLane} (the actor
     * being viewed), never another actor's result. Call on the EDT.
     */
    public void setLaneExecutionStatuses(String flowId, Map<String, List<ManualRunProgress.Status>> statuses, List<Color> laneColors,
                                         List<String> laneNames, int focusLane) {
        if (!this.laneNames.equals(laneNames) || this.focusLane != focusLane) {
            this.laneNames = List.copyOf(laneNames); this.focusLane = focusLane; renderedFlow = null;
        }
        Map<String, ManualRunProgress.Status> summary = new java.util.HashMap<>();
        Map<String, List<ManualRunProgress.Status>> copy = new java.util.HashMap<>();
        statuses.forEach((id, list) -> { if (!list.isEmpty()) {
            summary.put(id, list.get(Math.min(Math.max(focusLane, 0), list.size() - 1))); copy.put(id, List.copyOf(list)); } });
        setStatuses(flowId, summary, Map.copyOf(copy), List.copyOf(laneColors));
    }

    private void setStatuses(String flowId, Map<String, ManualRunProgress.Status> statuses,
                             Map<String, List<ManualRunProgress.Status>> lanes, List<Color> colors) {
        Map<String, ManualRunProgress.Status> previous = executionStatuses;
        if (!Objects.equals(flowId, executionFlowId)
                || statuses.values().stream().allMatch(s -> s.state() == ManualRunProgress.State.NOT_RUN || s.state() == ManualRunProgress.State.SKIPPED)) {
            followedStepId = null; // a new run: follow it from its first step
        }
        boolean follow = followedOnScreen();
        boolean first = !executionProgressEnabled; executionProgressEnabled = true; executionFlowId = flowId;
        executionStatuses = Map.copyOf(statuses); laneStatuses = lanes; laneColors = colors; if (first) renderedFlow = null;
        refresh();
        var active = controller.activeFlow();
        if (active == null || !active.id().equals(flowId)) return;
        for (int i = 0; i < active.steps().size(); i++) {
            var s = executionStatuses.get(active.steps().get(i).id());
            if (s != null && s.state() == ManualRunProgress.State.RUNNING && !s.equals(previous.get(active.steps().get(i).id()))) {
                followedStepId = active.steps().get(i).id();
                JPanel row = (JPanel) listContainer.getComponent(i);
                if (follow && row.isVisible()) {
                    listContainer.validate(); // the row was just replaced: without a layout it sits at 0,0 and the list jumps to the top
                    row.scrollRectToVisible(new Rectangle(0, 0, row.getWidth(), row.getHeight()));
                }
                break;
            }
        }
    }

    /** Whether the running step last followed is still in view; once the user scrolled away the list stays where they put it. */
    private boolean followedOnScreen() {
        var active = controller.activeFlow();
        if (followedStepId == null || active == null) return true;
        listContainer.validate(); // its row was just replaced by "completed": without a layout it would seem scrolled away
        for (int i = 0; i < active.steps().size() && i < listContainer.getComponentCount(); i++) {
            if (active.steps().get(i).id().equals(followedStepId)) {
                return listContainer.getVisibleRect().intersects(listContainer.getComponent(i).getBounds());
            }
        }
        return true;
    }

    /** Rebuilds every row (theme change); call on the EDT. */
    void rebuildRows() {
        renderedFlow = null;
        refresh();
    }

    /** The rows follow the viewport width, so the end of a row is never under the vertical scroll bar. */
    private static class RowsPanel extends JPanel implements javax.swing.Scrollable {
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(java.awt.Rectangle visible, int orientation, int direction) { return 16; }
        @Override public int getScrollableBlockIncrement(java.awt.Rectangle visible, int orientation, int direction) {
            return orientation == javax.swing.SwingConstants.VERTICAL ? visible.height : visible.width;
        }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() {
            return getParent() instanceof javax.swing.JViewport viewport && viewport.getHeight() > getPreferredSize().height;
        }
    }

    private void refresh() {
        if (draggedStepId != null) return; // don't interrupt an active drag
        FlowDefinition active = controller.activeFlow();
        List<FlowStep> steps = (active == null) ? List.of() : active.steps();
        FlowStep controllerSelection = controller.selectedStep();
        String previousSelection = selectedStepId;
        selectedStepId = controllerSelection != null
                && steps.stream().anyMatch(step -> step.id().equals(controllerSelection.id()))
                ? controllerSelection.id()
                : null;

        boolean dark = UiTheme.isDark();

        Color listBg = UIManager.getColor("List.background");
        if (listBg == null) listBg = dark ? new Color(0x1A2030) : new Color(0xF8FAFC);
        refreshSettingsRow(active, dark, listBg);
        // Flowise rows show the last run's codes and durations: a new result of this flow rebuilds them.
        ExecutionResult result = controller.lastExecutionResult();
        if (presentation == Presentation.FLOWISE && result != renderedResult) {
            if (result != null && active != null && result.flowId().equals(active.id())) renderedFlow = null;
            renderedResult = result;
        }
        Map<String, String> tags = links == null ? Map.of() : links.update(active, selectedStepId);
        Map<String, String> tagsBefore = renderedTags;
        renderedTags = tags;
        if (sameRows(renderedFlow, active) && dark == renderedDark && Objects.equals(listBg, renderedBackground)) {
            boolean selectionChanged = !Objects.equals(previousSelection, selectedStepId);
            boolean replaced = false;
            for (int i = 0; i < steps.size(); i++) {
                String id = steps.get(i).id();
                if ((selectionChanged && (id.equals(previousSelection) || id.equals(selectedStepId)))
                        || !Objects.equals(renderedStatuses.get(id), executionStatuses.get(id))
                        || !Objects.equals(renderedLaneStatuses.get(id), laneStatuses.get(id))
                        || !Objects.equals(tagsBefore.get(id), tags.get(id))
                        || renderedEdited.contains(id) != edited.contains(id)
                        || rowChanged(renderedFlow, active, i)) {
                    replaceRow(i, buildRow(steps.get(i), i, dark, listBg));
                    replaced = true;
                }
            }
            renderedFlow = active;
            renderedStatuses = executionStatuses; renderedLaneStatuses = laneStatuses; renderedEdited = edited;
            if (!replaced) return;
            showMatching();
            listContainer.revalidate();
            listContainer.repaint();
            return;
        }
        renderedFlow = active;
        renderedDark = dark;
        renderedBackground = listBg;
        renderedStatuses = executionStatuses; renderedLaneStatuses = laneStatuses; renderedEdited = edited;
        listContainer.removeAll(); // an in-progress rename commits when its row is removed
        nameLabels.clear();
        listContainer.setBackground(listBg);

        for (int i = 0; i < steps.size(); i++) {
            listContainer.add(buildRow(steps.get(i), i, dark, listBg));
        }
        listContainer.add(Box.createVerticalGlue());
        showMatching();
        listContainer.revalidate();
        listContainer.repaint();
    }

    /** Hides the rows the filter leaves out; the selected step always shows, because Run step and Run from here act on it. */
    private void showMatching() {
        FlowDefinition flow = renderedFlow;
        List<FlowStep> steps = flow == null ? List.of() : flow.steps();
        boolean offered = steps.size() >= FilterField.FROM, sameFlow = flow != null && flow.id().equals(filteredFlowId);
        filteredFlowId = flow == null ? null : flow.id();
        if (filtering() && !(offered && sameFlow)) { // rows never stay hidden without the field that hides them
            filter.setText(""); // comes back here
            return;
        }
        filterBar.setVisible(offered);
        String[] words = filter.filter().split("\\s+");
        int matching = 0;
        for (int i = 0; i < steps.size(); i++) {
            FlowStep step = steps.get(i);
            boolean matches = !filtering() || matches(step, words);
            if (matches) matching++;
            boolean shown = matches || step.id().equals(selectedStepId);
            Component row = listContainer.getComponent(i);
            if (row.isVisible() != shown) row.setVisible(shown);
        }
        filter.setCount(matching, steps.size());
        noMatch.setText("No step matches · Show all"); // the selected one may still show
        noMatch.setVisible(matching == 0 && offered);
    }

    /** Selects step {@code index} and scrolls to it. */
    private void goTo(int index) {
        FlowDefinition active = controller.activeFlow();
        if (active == null || index >= active.steps().size() || !controller.setSelectedStep(active.steps().get(index))) return;
        JPanel row = (JPanel) listContainer.getComponent(index);
        SwingUtilities.invokeLater(() -> row.scrollRectToVisible(new Rectangle(0, 0, 1, row.getHeight()))); // after the filter showed it
    }

    private boolean filtering() { return !filter.filter().isEmpty(); }

    private static boolean matches(FlowStep step, String[] words) {
        String text = (step.name() + " " + methodOf(step.requestTemplate()) + " " + endpointSummary(step.requestTemplate())).toLowerCase(java.util.Locale.ROOT);
        return java.util.Arrays.stream(words).allMatch(text::contains);
    }

    /** Host (and port) of step {@code i} when it differs from the step before it, else empty: one flow mostly talks to one host. */
    private static String newHost(FlowDefinition flow, int i) {
        String host = authority(flow.steps().get(i).requestTemplate());
        return i > 0 && host.equals(authority(flow.steps().get(i - 1).requestTemplate())) ? "" : host;
    }

    private static String authority(StoredRequestTemplate template) {
        String all = endpointSummary(template);
        return template == null ? "" : all.substring(0, all.length() - Objects.toString(template.pathAndQuery(), "").length());
    }

    /** Whether {@code now} is the flow already on screen with the same steps in the same order. */
    private static boolean sameRows(FlowDefinition shown, FlowDefinition now) {
        return shown != null && now != null && shown.id().equals(now.id())
                && shown.steps().stream().map(FlowStep::id).toList().equals(now.steps().stream().map(FlowStep::id).toList());
    }

    /** Whether row {@code i} shows something else now: its step, or a flow setting named in its tooltip. */
    private static boolean rowChanged(FlowDefinition shown, FlowDefinition now, int i) {
        FlowStep before = shown.steps().get(i), after = now.steps().get(i);
        if (!before.equals(after) || !Objects.equals(before.lastResponseRaw(), after.lastResponseRaw())) return true; // not in equals
        if (!newHost(shown, i).equals(newHost(now, i))) return true;
        return !shown.rules().equals(now.rules())
                && (OrganizerLogMode.effective(shown, before) != OrganizerLogMode.effective(now, after)
                || !Objects.equals(FlowStepEffective.of(shown, before).targetRule(), FlowStepEffective.of(now, after).targetRule()));
    }

    private void replaceRow(int i, JPanel row) {
        listContainer.remove(i);
        listContainer.add(row, i);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Row builder
    // ─────────────────────────────────────────────────────────────────────────

    /** Adds {@code control} at the right end of the pinned Flow settings row (e.g. the sidebar collapse button). */
    public void addHeaderControl(JComponent control) {
        JPanel east = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0));
        east.setOpaque(false);
        east.add(settingsBadge);
        east.add(control);
        settingsRow.add(east, BorderLayout.EAST);
    }

    private JPanel buildSettingsRow() {
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setName("flowSettingsRow");
        row.setOpaque(true);
        settingsLabel.setFont(settingsLabel.getFont().deriveFont(presentation == Presentation.FLOWISE ? Font.PLAIN : Font.BOLD));
        settingsBadge.setOpaque(true);
        settingsBadge.setBorder(BorderFactory.createEmptyBorder(1, 6, 1, 6));
        row.add(settingsLabel, BorderLayout.CENTER);
        row.add(settingsBadge, BorderLayout.EAST);
        row.setToolTipText("Header & rules applied to every step, and default variables of each run");
        row.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && controller.activeFlow() != null) controller.showFlowSettings(true);
            }
        });
        return row;
    }

    private void refreshSettingsRow(FlowDefinition active, boolean dark, Color listBg) {
        settingsRow.setVisible(active != null);
        if (active == null) return;
        boolean selected = controller.flowSettingsShown();
        boolean roomy = presentation == Presentation.FLOWISE;
        settingsRow.setBackground(selected ? UiPalette.selectionBackground() : listBg);
        settingsRow.setBorder(BorderFactory.createCompoundBorder(
                new ThemeBorder(0, selected ? 4 : 0, 2, 0, selected ? UiPalette::selectionBar : UiPalette::hairline),
                BorderFactory.createEmptyBorder(roomy ? 2 : 6, (roomy ? 10 : 8) - (selected ? 4 : 0), roomy ? 2 : 6, roomy ? 2 : 7)));
        int count = active.rules().activeCount();
        settingsBadge.setText(Integer.toString(count));
        settingsBadge.setVisible(count > 0);
        settingsBadge.setToolTipText(Tooltips.text(count + " enabled shared rule(s) and default variable(s)"));
        settingsBadge.setBackground(UiPalette.Tone.MUTED.background()); // a count, not a state
        settingsBadge.setForeground(UiPalette.Tone.MUTED.foreground());
        settingsRow.revalidate();
        settingsRow.repaint();
    }

    private JPanel buildRow(FlowStep step, int index, boolean dark, Color listBg) {
        if (presentation == Presentation.FLOWISE) return buildLineRow(step, index, dark, listBg);
        boolean selected = step.id().equals(selectedStepId);

        Font base = UIManager.getFont("Label.font");
        ManualRunProgress.Status progress = progressOf(step);
        StepRow row = new StepRow(selected, marker(index, progress, null, base), 8);
        row.setBackground(listBg);
        if (progress != null) {
            row.putClientProperty("executionState", progress.state());
            row.setToolTipText(Tooltips.text(progressTooltip(progress)));
        }
        if (selected) row.setBackground(UiPalette.selectionBackground());
        int height = Math.max(44, row.getFontMetrics(base == null ? row.getFont() : base).getHeight() * 2 + 12);
        row.setMinimumSize(new java.awt.Dimension(0, height));
        row.setPreferredSize(new java.awt.Dimension(260, height));
        row.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, height));

        JCheckBox enableBox = enableBox(step);

        // ── Method badge ──────────────────────────────────────────────────────
        StoredRequestTemplate tmpl = step.requestTemplate();
        String method = methodOf(tmpl);
        String endpoint = endpointOf(tmpl);
        String tooltip = rowTooltip(step, method, endpoint, progress, null);
        row.setToolTipText(Tooltips.text(tooltip));
        JLabel badge = buildMethodBadge(method.length() > 10 ? method.substring(0, 9) + "…" : method, dark, base);
        badge.setToolTipText(Tooltips.text(method + " " + endpoint));

        // ── Text block ────────────────────────────────────────────────────────
        JLabel nameLabel = nameLabel(step, selected, dark, base, 0);
        nameLabel.setToolTipText(Tooltips.text(tooltip));
        JPanel textBlock = new JPanel(new BorderLayout(0, 1));
        textBlock.setOpaque(false);
        textBlock.setMinimumSize(new java.awt.Dimension(0, 0));
        if (progress == null) {
            textBlock.add(nameLabel, BorderLayout.NORTH);
        } else {
            JPanel title = new JPanel(new BorderLayout(6, 0));
            title.setOpaque(false);
            title.setMinimumSize(new java.awt.Dimension(0, nameLabel.getPreferredSize().height));
            title.add(nameLabel, BorderLayout.CENTER);
            title.add(buildHttpStatusBadge(progress, dark, base), BorderLayout.EAST);
            textBlock.add(title, BorderLayout.NORTH);
        }
        JPanel metadata = new JPanel(new BorderLayout(5, 0)); metadata.setOpaque(false);
        JPanel dotsLine = null;
        metadata.add(badge, BorderLayout.WEST);
        List<String> rules = new ArrayList<>();
        if (edited.contains(step.id())) rules.add("edited");
        if (!StepPerson.of(step).isEmpty()) rules.add("as " + ChooserPopup.clip(StepPerson.of(step), 16));
        if (!step.extractRules().isEmpty()) rules.add("E" + step.extractRules().size());
        if (!step.injectRules().isEmpty()) rules.add("I" + step.injectRules().size());
        if (!step.conditionActionRules().isEmpty()) rules.add("C" + step.conditionActionRules().size());
        JLabel counts = new JLabel(String.join(" · ", rules));
        counts.setForeground(selected
                ? (dark ? new Color(0xC2D9F5) : new Color(0x35557A))
                : (dark ? new Color(0xA6B0BD) : new Color(0x697586)));
        if (base != null) counts.setFont(base.deriveFont(base.getSize2D() - 1f));
        counts.setToolTipText(Tooltips.text((edited.contains(step.id()) ? "Edited since its version · " : "") + "Extract: " + step.extractRules().size() + " · Inject: " + step.injectRules().size() + " · Conditions/actions: " + step.conditionActionRules().size()));
        metadata.add(counts, BorderLayout.CENTER);
        if (progress != null) {
            JLabel state = new JLabel(progress.state().label() + (progress.attempt() > 1 ? " #" + progress.attempt() : ""));
            // On the selection the word alone tells the state: status colours are not readable there.
            state.setForeground(selected ? (dark ? new Color(0xC2D9F5) : new Color(0x35557A)) : switch (progress.state()) {
                case RUNNING, CHECK -> UiPalette.Tone.WARN.foreground();
                case COMPLETED -> UiPalette.Tone.OK.foreground();
                case FAILED -> UiPalette.Tone.BAD.foreground();
                default -> UiPalette.muted();
            });
            if (base != null) state.setFont(base.deriveFont(base.getSize2D() - 1f));
            state.setToolTipText(Tooltips.text(progressTooltip(progress)));
            state.setHorizontalAlignment(JLabel.RIGHT);
            state.setPreferredSize(new java.awt.Dimension(state.getFontMetrics(state.getFont()).stringWidth("Running #10") + 3, state.getPreferredSize().height));
            List<ManualRunProgress.Status> lanes = controller.activeFlow() != null && Objects.equals(executionFlowId, controller.activeFlow().id())
                    ? laneStatuses.get(step.id()) : null;
            metadata.add(state, BorderLayout.EAST);
            if (lanes != null) {
                row.putClientProperty("laneExecutionStates", lanes.stream().map(ManualRunProgress.Status::state).toList());
                // Own line under the metadata so many actors never push the method/rules/state out of the row.
                if (lanes.size() > 1) {
                    // BorderLayout: the pills get the row width and drop actor names when they would not fit.
                    dotsLine = new JPanel(new BorderLayout());
                    dotsLine.setName("laneDotsLine"); dotsLine.setOpaque(false);
                    dotsLine.add(lanePills(lanes, laneColors, laneNames, focusLane, dark, base), BorderLayout.CENTER);
                }
            }
        }
        if (dotsLine == null) textBlock.add(metadata, BorderLayout.SOUTH);
        else {
            JPanel south = new JPanel(new BorderLayout(0, 2)); south.setOpaque(false);
            south.add(metadata, BorderLayout.NORTH); south.add(dotsLine, BorderLayout.SOUTH);
            textBlock.add(south, BorderLayout.SOUTH);
            int taller = height + dotsLine.getPreferredSize().height + 2;
            row.setMinimumSize(new java.awt.Dimension(0, taller));
            row.setPreferredSize(new java.awt.Dimension(row.getPreferredSize().width, taller));
            row.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, taller));
        }

        JButton more = moreButton(step);
        // Right side: the row menu; metadata stays under the request name.
        JPanel eastPanel = new JPanel();
        eastPanel.setLayout(new BoxLayout(eastPanel, BoxLayout.X_AXIS));
        eastPanel.setOpaque(false);
        eastPanel.setAlignmentY(Component.CENTER_ALIGNMENT);
        eastPanel.add(more);

        // Align request controls with the name; the row and its text already support dragging.
        JPanel leftPanel = new JPanel(new BorderLayout());
        leftPanel.setOpaque(false);
        JButton breakpoint = breakpointGutterEnabled ? breakpointButton(step) : null;
        if (breakpoint == null) leftPanel.add(enableBox, BorderLayout.NORTH);
        else {
            JPanel leftControls = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
            leftControls.setOpaque(false);
            leftControls.add(breakpoint);
            leftControls.add(enableBox);
            leftPanel.add(leftControls, BorderLayout.NORTH);
        }

        row.add(textBlock,  BorderLayout.CENTER);
        row.add(eastPanel,  BorderLayout.EAST);
        row.finish(leftPanel);

        // ── Interaction: click to select + drag to reorder + right-click menu ─
        // enableBox and more are excluded: each handles its own events via its own listener.
        Set<Component> excluded = new java.util.HashSet<>(Set.of(enableBox, more));
        if (breakpoint != null) excluded.add(breakpoint);
        attachRowListeners(row, step, index, excluded);
        return row;
    }

    /**
     * Flowise row, 44 px, two lines: number | name · host (only where it changes) · last status (code · ms) | switch
     * over method · path · E/I/If/⚡ badges | "⋯". Notes and rule counts are in the tooltip.
     */
    private JPanel buildLineRow(FlowStep step, int index, boolean dark, Color listBg) {
        boolean selected = step.id().equals(selectedStepId);
        Font base = UIManager.getFont("Label.font");
        ManualRunProgress.Status progress = progressOf(step);
        StepExecutionRecord record = lastRecord(step);
        StepRow row = new StepRow(selected, marker(index, progress, record, base), 6);
        row.setBackground(selected ? UiPalette.selectionBackground() : listBg);
        row.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 6));
        if (progress != null) row.putClientProperty("executionState", progress.state());

        StoredRequestTemplate tmpl = step.requestTemplate();
        String method = methodOf(tmpl);
        String tooltip = rowTooltip(step, method, endpointSummary(tmpl), progress, record);
        row.setToolTipText(Tooltips.text(tooltip));

        JCheckBox enableBox = enableBox(step);
        JButton breakpoint = breakpointGutterEnabled ? breakpointButton(step) : null;

        // Line 1: name · host · status.
        JLabel nameLabel = nameLabel(step, selected, dark, base, 0);
        nameLabel.setToolTipText(Tooltips.text(tooltip));
        JPanel title = new JPanel(new BorderLayout(6, 0));
        title.setOpaque(false);
        title.setMinimumSize(new java.awt.Dimension(0, nameLabel.getPreferredSize().height));
        title.add(new NameLine(nameLabel, newHost(controller.activeFlow(), index), tooltip, selected, base), BorderLayout.CENTER);
        JLabel status = lineStatusBadge(step, progress, record, dark, base);
        if (status != null) title.add(status, BorderLayout.EAST);

        // Line 2: method (fixed width) · path · badges.
        JLabel badge = buildMethodBadge(method.length() > 7 ? method.substring(0, 6) + "…" : method, dark, base);
        badge.setName("flowiseMethodBadge");
        Dimension pill = badge.getPreferredSize();
        pill.width = Math.max(pill.width, buildMethodBadge("DELETE", dark, base).getPreferredSize().width);
        badge.setPreferredSize(pill);
        badge.setMinimumSize(pill);
        badge.setMaximumSize(pill);
        badge.setToolTipText(Tooltips.text(method + " " + endpointOf(tmpl)));
        if (selected && !method.equals("DELETE")) badge.setForeground(UiPalette.text());
        JLabel endpointLabel = new MiddleCut(tmpl == null ? "" : Objects.toString(tmpl.pathAndQuery(), ""));
        endpointLabel.setName("flowiseEndpoint");
        endpointLabel.setToolTipText(Tooltips.text(method + " " + endpointOf(tmpl)));
        endpointLabel.setMinimumSize(new java.awt.Dimension(0, 0));
        endpointLabel.setForeground(selected ? UiPalette.text() : UiPalette.muted());
        if (base != null) endpointLabel.setFont(base.deriveFont(base.getSize2D() - 1f));
        JPanel badges = new JPanel();
        badges.setLayout(new BoxLayout(badges, BoxLayout.X_AXIS));
        badges.setOpaque(false);
        if (!StepPerson.of(step).isEmpty()) addBadge(badges, smallBadge("as " + ChooserPopup.clip(StepPerson.of(step), 16), "Sent as " + StepPerson.of(step), UiPalette.Tone.MUTED, base));
        String tag = renderedTags.get(step.id());
        if (tag != null) { // what this step gives to, or takes from, the selected one says more here than its rule counts
            JLabel value = new JLabel(tag);
            value.setName("stepValueTag");
            value.setForeground(links.colour(step.id()));
            if (base != null) value.setFont(base.deriveFont(base.getSize2D() - 1f));
            value.setToolTipText(Tooltips.text(links.tooltip(step.id())));
            value.setMaximumSize(value.getPreferredSize());
            addBadge(badges, value);
        }
        if (tag == null && !step.extractRules().isEmpty()) addBadge(badges, smallBadge("E" + step.extractRules().size(), "Extract rules: " + step.extractRules().size(), UiPalette.Tone.MUTED, base));
        if (tag == null && !step.injectRules().isEmpty()) addBadge(badges, smallBadge("I" + step.injectRules().size(), "Inject rules: " + step.injectRules().size(), UiPalette.Tone.MUTED, base));
        JLabel ifBadge = null;
        String hint = ConditionActionText.stepHint(step.conditionActionRules());
        if (!hint.isEmpty()) {
            ifBadge = smallBadge("If", hint + " · click to open If/Then", UiPalette.Tone.MUTED, base);
            ifBadge.setName("stepIfThenBadge");
            ifBadge.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            ifBadge.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    if (!SwingUtilities.isLeftMouseButton(e)) return;
                    if (controller.setSelectedStep(latest(step))) conditionHintAction.accept(latest(step));
                }
            });
            addBadge(badges, ifBadge);
        }
        if (step.triggerRule().enabled()) addBadge(badges, smallBadge("⚡", "Auto trigger enabled", UiPalette.Tone.MUTED, base));
        // The status already says that the session was lost.
        List<String> notes = record == null ? List.of() : record.skippedRules().stream().filter(note -> !note.startsWith(dev.nquangit.corestra.http.answer.AnswerGuess.HAD_SESSION)).toList();
        if (!notes.isEmpty()) {
            int skipped = notes.size();
            boolean rulesOnly = notes.stream().noneMatch(note -> dev.nquangit.corestra.integration.TransportOptions.aboutPerson(note)
                    || note.startsWith(dev.nquangit.corestra.http.answer.AnswerGuess.LOST_NOTE));
            JLabel notApplied = smallBadge(skipped + (rulesOnly ? " not applied" : " to check"), (rulesOnly ? skipped + (skipped == 1 ? " rule" : " rules")
                    + " did not apply in the last run:\n" : "To check in the last run:\n") + String.join("\n", notes), UiPalette.Tone.WARN, base);
            notApplied.setName("stepSkippedRulesBadge");
            addBadge(badges, notApplied);
        }
        JPanel endpointLine = new JPanel(new BorderLayout(5, 0));
        endpointLine.setOpaque(false);
        endpointLine.setMinimumSize(new java.awt.Dimension(0, 0));
        endpointLine.add(badge, BorderLayout.WEST);
        endpointLine.add(endpointLabel, BorderLayout.CENTER);
        endpointLine.add(badges, BorderLayout.EAST);

        JPanel textBlock = new JPanel(new BorderLayout(0, 1));
        textBlock.setOpaque(false);
        textBlock.setMinimumSize(new java.awt.Dimension(0, 0));
        textBlock.add(title, BorderLayout.NORTH);
        textBlock.add(endpointLine, BorderLayout.CENTER);

        JButton more = moreButton(step);
        JPanel right = new JPanel(new BorderLayout());
        right.setOpaque(false);
        right.add(enableBox, BorderLayout.NORTH);
        right.add(more, BorderLayout.SOUTH);

        row.add(textBlock, BorderLayout.CENTER);
        row.add(right, BorderLayout.EAST);
        row.finish(breakpoint);
        java.awt.Insets in = row.getInsets();
        int height = Math.max(44, textBlock.getPreferredSize().height + in.top + in.bottom);
        row.setMinimumSize(new java.awt.Dimension(0, height));
        row.setPreferredSize(new java.awt.Dimension(FlowWorkspacePanel.LEFT_COLUMN_WIDTH, height));
        row.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, height));

        Set<Component> excluded = new java.util.HashSet<>(Set.of(enableBox, more));
        if (breakpoint != null) excluded.add(breakpoint);
        if (ifBadge != null) excluded.add(ifBadge);
        attachRowListeners(row, step, index, excluded);
        return row;
    }

    /** Code (or ✗ / … / ■) of the live run, else of the last run of this flow (+ duration), else of the stored response. */
    private static JLabel lineStatusBadge(FlowStep step, ManualRunProgress.Status progress, StepExecutionRecord record,
                                          boolean dark, Font base) {
        boolean live = progress != null && progress.state() != ManualRunProgress.State.NOT_RUN
                && progress.state() != ManualRunProgress.State.SKIPPED;
        ManualRunProgress.Status shown;
        String lost = live || record == null || !record.success() ? null : dev.nquangit.corestra.http.answer.AnswerGuess.sessionLost(
                dev.nquangit.corestra.http.answer.AnswerRules.NONE, List.of(record)).get(step.id());
        if (live) shown = progress;
        else if (lost != null) shown = new ManualRunProgress.Status(ManualRunProgress.State.CHECK, 0, record.responseStatusCode(), lost);
        else if (record != null) shown = new ManualRunProgress.Status(record.success() ? ManualRunProgress.State.COMPLETED
                : ManualRunProgress.State.FAILED, 0, record.responseStatusCode(), record.errorMessage());
        else {
            int code = lastStatusCode(step.lastResponseRaw());
            if (code == 0) return null;
            shown = new ManualRunProgress.Status(ManualRunProgress.State.COMPLETED, 0, code, "");
        }
        boolean timed = record != null && shown.state() != ManualRunProgress.State.RUNNING;
        String text = (shown.statusCode() > 0 && shown.state() != ManualRunProgress.State.RUNNING ? shown.state() == ManualRunProgress.State.CHECK
                ? shown.statusCode() + " " + dev.nquangit.corestra.http.answer.AnswerGuess.brief(shown.detail()) : pillText(shown) : shown.state().label()) + (timed ? " · " + duration(record) : "");
        JLabel label = buildHttpStatusBadge(shown, dark, base);
        label.setText(text);
        if (shown.state() == ManualRunProgress.State.FAILED && shown.statusCode() == 0) {
            label.setForeground(UiPalette.Tone.BAD.foreground());
            label.setBackground(UiPalette.Tone.BAD.background());
        }
        if (shown.state() == ManualRunProgress.State.RUNNING) {
            label.setForeground(UiPalette.Tone.WARN.foreground());
            label.setBackground(UiPalette.Tone.WARN.background());
        }
        if (base != null) label.setFont(base.deriveFont(Font.PLAIN, base.getSize2D() - 1f));
        if (!live && record == null) { // saved with the request: not a result of a run here
            label.setForeground(UiPalette.Tone.MUTED.foreground());
            label.setBackground(UiPalette.Tone.MUTED.background());
        }
        label.setPreferredSize(null);
        label.setMaximumSize(label.getPreferredSize());
        label.setToolTipText(Tooltips.text(!live && record == null ? "Saved response, not run yet: HTTP " + shown.statusCode() : progressTooltip(shown)
                + (timed ? " · " + duration(record) : "")));
        return label;
    }

    private static String duration(StepExecutionRecord record) {
        return Math.max(0, record.completedAtEpochMillis() - record.startedAtEpochMillis()) + " ms";
    }

    private static JLabel smallBadge(String text, String tooltip, UiPalette.Tone tone, Font base) {
        JLabel label = buildRuleBadge("M", tooltip, 0, false, base);
        label.setText(text);
        label.setToolTipText(Tooltips.text(tooltip));
        label.setBackground(tone.background());
        label.setForeground(tone.foreground());
        label.setName("flowiseRuleBadge");
        label.setMaximumSize(label.getPreferredSize());
        return label;
    }

    /** The last result's record of {@code step} when that result belongs to the shown flow. */
    private StepExecutionRecord lastRecord(FlowStep step) {
        ExecutionResult result = controller.lastExecutionResult();
        FlowDefinition active = controller.activeFlow();
        if (result == null || active == null || !result.flowId().equals(active.id())) return null;
        return result.stepRecords().stream().filter(r -> r.stepId().equals(step.id())).reduce((a, b) -> b).orElse(null);
    }

    private ManualRunProgress.Status progressOf(FlowStep step) {
        if (!executionProgressEnabled) return null;
        return controller.activeFlow() != null && Objects.equals(executionFlowId, controller.activeFlow().id())
                ? executionStatuses.getOrDefault(step.id(), ManualRunProgress.Status.initial(step.enabled()))
                : ManualRunProgress.Status.initial(step.enabled());
    }

    /** One step row: hover tint, the line joining the numbered markers into a timeline, and the selection frame. */
    static final class StepRow extends JPanel {
        private final boolean selected;
        private final StepMarker marker;
        private final MouseAdapter hoverListener = new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { setHover(true); }
            @Override public void mouseExited(MouseEvent e) {
                // Moving between children leaves one and enters the next: only leaving the row ends the hover.
                if (!contains(SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), StepRow.this))) setHover(false);
            }
        };
        private boolean hover;

        StepRow(boolean selected, StepMarker marker, int gap) {
            super(new BorderLayout(gap, 0));
            this.selected = selected;
            this.marker = marker;
            setOpaque(true);
            setBorder(BorderFactory.createEmptyBorder(6, 10, 7, 7));
        }

        /** Puts the marker left of {@code controls} (null = none); call once every child is in the row. */
        void finish(JComponent controls) {
            JPanel west = new JPanel(new BorderLayout(6, 0));
            west.setOpaque(false);
            west.add(marker, BorderLayout.WEST);
            if (controls != null) west.add(controls, BorderLayout.CENTER);
            add(west, BorderLayout.WEST);
            installOnTree(this, hoverListener, Set.of());
        }

        /** Whether the "⋯" is painted: only on the row the pointer is on, and on the selected one. */
        boolean showsMore() { return hover || selected; }

        private void setHover(boolean value) {
            if (hover == value) return;
            hover = value;
            repaint();
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            if (hover && !selected) {
                g.setColor(UiPalette.shade(getBackground(), 0.05f));
                g.fillRect(0, 0, getWidth(), getHeight());
            }
            Point centre = SwingUtilities.convertPoint(marker, marker.getWidth() / 2, marker.getHeight() / 2, this);
            g.setColor(UiPalette.line());
            if (!marker.first) g.fillRect(centre.x - 1, 0, 2, centre.y);
            if (!marker.last) g.fillRect(centre.x - 1, centre.y, 2, getHeight() - centre.y);
            if (selected) {
                // Keep selection visible when the editor owns focus and across progress updates.
                g.setColor(UiPalette.selectionBar());
                g.fillRect(0, 0, 4, getHeight());
            }
            g.dispose();
        }
    }

    /** Step number in a disc coloured by the step's last result ({@code null} tone = no result yet). */
    static final class StepMarker extends JLabel {
        private static final int SIZE = 20;
        final UiPalette.Tone tone;
        private final boolean first, last;

        StepMarker(int index, int count, UiPalette.Tone tone, Font base) {
            super(Integer.toString(index + 1), SwingConstants.CENTER);
            this.tone = tone;
            first = index == 0;
            last = index == count - 1;
            setName("stepPosition");
            // Not UiPalette.muted(): that is too dim on the dark selected row.
            setForeground((tone == null ? UiPalette.Tone.MUTED : tone).foreground());
            if (base != null) setFont(base.deriveFont(Font.BOLD, base.getSize2D() - 2f));
            int height = Math.max(SIZE, getFontMetrics(getFont()).getHeight() + 2);
            setPreferredSize(new Dimension(Math.max(height, getFontMetrics(getFont()).stringWidth(getText()) + 10), height));
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int height = getPreferredSize().height, y = (getHeight() - height) / 2;
            g.setColor(tone == null ? UiPalette.surface() : tone.background());
            g.fillRoundRect(0, y, getWidth() - 1, height - 1, height, height);
            g.setColor(tone == null ? UiPalette.line() : tone.foreground());
            g.drawRoundRect(0, y, getWidth() - 1, height - 1, height, height);
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    /** Colour of the step's number: the live run, else its last run in this flow; {@code null} before any run. */
    private static UiPalette.Tone markerTone(ManualRunProgress.Status progress, StepExecutionRecord record) {
        if (progress != null) {
            switch (progress.state()) {
                case RUNNING -> { return UiPalette.Tone.WARN; }
                case COMPLETED -> { return statusTone(progress.statusCode()); }
                case CHECK -> { return checkTone(progress.statusCode()); }
                case FAILED -> { return UiPalette.Tone.BAD; }
                case STOPPED -> { return UiPalette.Tone.MUTED; }
                default -> { }
            }
        }
        if (record == null) return null;
        return record.success() ? statusTone(record.responseStatusCode()) : UiPalette.Tone.BAD;
    }

    private StepMarker marker(int index, ManualRunProgress.Status progress, StepExecutionRecord record, Font base) {
        return new StepMarker(index, controller.activeFlow().steps().size(), markerTone(progress, record), base);
    }

    private JCheckBox enableBox(FlowStep step) {
        JCheckBox enableBox = new dev.nquangit.corestra.ui.component.SwitchBox();
        enableBox.setSelected(step.enabled());
        enableBox.setOpaque(false);
        enableBox.setFocusable(false); // the list is one Tab stop: Space toggles the selected step
        enableBox.setToolTipText(Tooltips.text(step.enabled() ? "Step enabled — click to disable" : "Step disabled — click to enable"));
        enableBox.setEnabled(!locked);
        enableBox.addActionListener(e -> {
            try { toggleStepEnabled(step, enableBox.isSelected()); }
            finally { enableBox.setSelected(latest(step).enabled()); } // a refused save keeps this row: show the stored value
        });
        return enableBox;
    }

    private JLabel nameLabel(FlowStep step, boolean selected, boolean dark, Font base, float grow) {
        Color nameFg = step.enabled()
                ? (dark ? new Color(0xCDD5E0) : new Color(0x1E293B))
                : (dark ? new Color(0x64748B) : new Color(0x8491A2));
        if (selected) nameFg = dark ? new Color(0xF1F7FF) : new Color(0x123B68);
        boolean flowise = presentation == Presentation.FLOWISE;
        if (flowise) nameFg = step.enabled() || selected ? UiPalette.text() : UiPalette.muted();
        JLabel nameLabel = new JLabel(step.name());
        nameLabel.setForeground(nameFg);
        if (base != null) nameLabel.setFont(base.deriveFont(selected && !flowise ? Font.BOLD : Font.PLAIN, base.getSize2D() + grow));
        nameLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        nameLabels.put(step.id(), nameLabel);
        nameLabel.setMinimumSize(new java.awt.Dimension(0, nameLabel.getPreferredSize().height));
        return nameLabel;
    }

    /** The row menu for the mouse: takes its room on every row, painted on the hovered and the selected one, so nothing moves. */
    private JButton moreButton(FlowStep step) {
        // Excluded from the row's selection/drag listener.
        JButton more = new JButton() {
            @Override protected void paintComponent(Graphics graphics) {
                if (!isEnabled() || !(SwingUtilities.getAncestorOfClass(StepRow.class, this) instanceof StepRow row) || !row.showsMore()) return;
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (getModel().isRollover()) {
                    g.setColor(UiPalette.shade(row.getBackground(), 0.1f));
                    g.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8);
                }
                g.setColor(UiPalette.text());
                for (int i = -1; i <= 1; i++) g.fill(new java.awt.geom.Ellipse2D.Double(getWidth() / 2.0 + i * 5 - 1.25, getHeight() / 2.0 - 1.25, 2.5, 2.5));
                g.dispose();
            }
        };
        more.setName("stepMore");
        more.setToolTipText("Step actions (Shift+F10)");
        more.getAccessibleContext().setAccessibleName("Step actions");
        more.setFocusable(false); // Shift+F10 is the keyboard's way in
        more.setBorderPainted(false);
        more.setContentAreaFilled(false);
        more.setOpaque(false);
        more.setEnabled(!locked);
        Dimension size = new Dimension(28, 18);
        more.setPreferredSize(size);
        more.setMinimumSize(size);
        more.setMaximumSize(size);
        more.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        more.addActionListener(e -> openMenu(latest(step), SwingUtilities.convertPoint(more, 0, more.getHeight(), listContainer)));
        return more;
    }

    /** A path or host on one line; too long, it is cut in the middle, because the end tells two requests apart. */
    private static final class MiddleCut extends JLabel {
        MiddleCut(String text) { super(text); }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setFont(getFont());
            g.setColor(getForeground());
            FontMetrics metrics = g.getFontMetrics();
            javax.swing.plaf.basic.BasicGraphicsUtils.drawString(this, g, PathText.middle(metrics, getText(), getWidth()), 0,
                    (getHeight() - metrics.getHeight()) / 2 + metrics.getAscent());
            g.dispose();
        }
    }

    /** Step name, then the muted host in the room that is left. The name label is child 0 (inline rename). */
    private static final class NameLine extends JPanel {
        private final JLabel host;

        NameLine(JLabel name, String text, String tooltip, boolean selected, Font base) {
            super(null);
            setOpaque(false);
            host = new MiddleCut(text);
            host.setName("flowiseHost");
            host.setForeground(selected ? UiPalette.text() : UiPalette.muted());
            host.setToolTipText(Tooltips.text(tooltip));
            if (base != null) host.setFont(base.deriveFont(base.getSize2D() - 1f));
            add(name);
            add(host);
        }

        @Override public void doLayout() {
            Component name = getComponent(0);
            int wanted = host.getText().isEmpty() ? 0 : Math.min(host.getPreferredSize().width, 110) + 8; // another host is a fact: it keeps some room beside a long name
            int width = Math.min(name.getPreferredSize().width, Math.max(0, getWidth() - wanted));
            name.setBounds(0, 0, width, getHeight());
            host.setBounds(width + 8, 0, Math.max(0, getWidth() - width - 8), getHeight());
        }

        @Override public Dimension getPreferredSize() {
            Dimension name = getComponent(0).getPreferredSize();
            return new Dimension(name.width + 8 + host.getPreferredSize().width, name.height);
        }

        @Override public Dimension getMinimumSize() { return new Dimension(0, getPreferredSize().height); }
    }

    private static String methodOf(StoredRequestTemplate tmpl) {
        return tmpl != null && tmpl.method() != null ? tmpl.method().toUpperCase() : "GET";
    }

    private static String endpointOf(StoredRequestTemplate tmpl) {
        return tmpl == null ? "" : tmpl.scheme() + "://" + tmpl.host() + ":" + tmpl.port() + tmpl.pathAndQuery();
    }

    /** One line: name · request · run state · send mode · target · rule counts · notes. */
    private String rowTooltip(FlowStep step, String method, String endpoint, ManualRunProgress.Status progress,
                              StepExecutionRecord record) {
        FlowDefinition active = controller.activeFlow();
        TargetRule target = active == null ? null : FlowStepEffective.of(active, step).targetRule();
        if (target != null && !target.enabled()) target = null; // a disabled own rule with no flow match
        List<String> parts = new ArrayList<>();
        parts.add(step.name());
        parts.add(method + " " + endpoint);
        if (progress != null && progress.state() != ManualRunProgress.State.NOT_RUN) parts.add(progressTooltip(progress));
        else if (record != null) parts.add("Last run: " + (record.success() ? "OK" : "failed")
                + (record.responseStatusCode() > 0 ? " · HTTP " + record.responseStatusCode() : "") + " · " + duration(record));
        if (!StepPerson.of(step).isEmpty()) parts.add("Sent as " + StepPerson.of(step));
        if (step.sendModeOverride() != null) parts.add("Send via " + RequestSendModeControl.label(step.sendModeOverride()));
        String organizer = OrganizerLogControl.marker(active, step);
        if (organizer != null) parts.add(OrganizerLogControl.markerTooltip(active, step));
        if (target != null) parts.add(targetTooltip(step, target));
        if (presentation == Presentation.FLOWISE) {
            parts.add("Extract " + step.extractRules().size() + " · Inject " + step.injectRules().size()
                    + " · If/Then " + step.conditionActionRules().size());
            String notes = Objects.requireNonNullElse(step.notes(), "").strip();
            if (!notes.isEmpty()) parts.add("Notes: " + ChooserPopup.clip(notes.replaceAll("\\s*\\R\\s*", " ⏎ "), 200));
        }
        return String.join(" · ", parts);
    }

    private JButton breakpointButton(FlowStep step) {
        boolean active = isBreakpoint.test(step.id());
        Color on = UiPalette.Tone.BAD.foreground();
        Color off = UiPalette.muted();
        JButton button = new JButton() {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int size = 7, x = (getWidth() - size) / 2, y = (getHeight() - size) / 2;
                g.setColor(active ? on : off);
                if (active) g.fillOval(x, y, size, size); else g.drawOval(x, y, size, size);
                g.dispose();
            }
        };
        button.setName("stepBreakpointGutter");
        button.setFocusable(false); // the list is one Tab stop: F9 does it
        button.putClientProperty("breakpointActive", active);
        button.setToolTipText("Pause before this request");
        button.getAccessibleContext().setAccessibleName("Pause before this request");
        button.setPreferredSize(new java.awt.Dimension(16, 16));
        button.setMinimumSize(button.getPreferredSize());
        button.setMaximumSize(button.getPreferredSize());
        button.setBorderPainted(false);
        button.setContentAreaFilled(false);
        button.setOpaque(false);
        button.setMargin(new java.awt.Insets(0, 0, 0, 0));
        button.setEnabled(!locked);
        button.addActionListener(event -> toggleBreakpoint(step.id()));
        return button;
    }

    private void toggleBreakpoint(String stepId) {
        breakpointToggle.accept(stepId);
        renderedFlow = null;
        refresh();
    }

    private void clearBreakpoints() {
        FlowDefinition active = controller.activeFlow();
        if (active != null) active.steps().stream().map(FlowStep::id).filter(isBreakpoint).toList().forEach(breakpointToggle);
        renderedFlow = null;
        refresh();
    }

    /**
     * One pill per lane: lane-colour dot, actor name and the HTTP status, or ✗ / … / — without one. The focused (viewed)
     * actor's pill is tinted and outlined thicker. Actors of one name also show their company, cut as far as needed. Pills wrap onto a second line when there are more than 3 actors; when
     * they still do not fit, names are dropped, then trailing pills fold into a "+N" pill. Tooltip = the pill under the mouse.
     */
    static JComponent lanePills(List<ManualRunProgress.Status> statuses, List<Color> colors, List<String> names, int focus, boolean dark, Font base) {
        Font font = base == null ? new Font(Font.DIALOG, Font.BOLD, 11) : base.deriveFont(Font.BOLD, base.getSize2D() - 1.5f);
        int lines = statuses.size() > 3 ? 2 : 1;
        JComponent pills = new JComponent() {
            private static final int GAP = 4, VGAP = 2, DOT = 8, PAD = 5;
            String fullName(int i) { return i < names.size() ? names.get(i) : "Actor " + (i + 1); }
            /** What the pills may say, longest first; the last one is without a company. */
            final List<List<String>> labels = pillNames(java.util.stream.IntStream.range(0, statuses.size()).mapToObj(this::fullName).toList());
            int lineHeight(FontMetrics fm) { return fm.getHeight() + 2; }
            int width(FontMetrics fm, int i, List<String> shown) {
                return PAD + DOT + 3 + (shown == null ? 0 : fm.stringWidth(shown.get(i) + " ")) + fm.stringWidth(pillText(statuses.get(i))) + PAD;
            }
            int plusWidth(FontMetrics fm, int hidden) { return PAD + fm.stringWidth("+" + hidden) + PAD; }
            /** Pill boxes (null = folded into "+N"; the extra last entry is the "+N" box or null) and the names that fit (null = none). */
            record Layout(List<Rectangle> boxes, List<String> shown) { }
            Layout layout(FontMetrics fm) {
                for (List<String> shown : labels) {
                    List<Rectangle> named = place(fm, shown, 0);
                    if (named.getLast() == null) return new Layout(named, shown);
                }
                List<Rectangle> compact = place(fm, null, 0);
                return new Layout(compact.getLast() == null ? compact : place(fm, null, plusWidth(fm, statuses.size()) + GAP), null);
            }
            List<Rectangle> place(FontMetrics fm, List<String> shown, int reserve) {
                List<Rectangle> out = new ArrayList<>(); int x = 0, line = 0, h = lineHeight(fm), hidden = 0;
                for (int i = 0; i < statuses.size(); i++) {
                    int w = width(fm, i, shown), limit = getWidth() - (line == lines - 1 ? reserve : 0);
                    if (hidden == 0 && x > 0 && x + w > limit && line < lines - 1) { line++; x = 0; limit = getWidth() - (line == lines - 1 ? reserve : 0); }
                    if (hidden > 0 || x + w > limit) { hidden++; out.add(null); continue; }
                    out.add(new Rectangle(x, line * (h + VGAP), w, h)); x += w + GAP;
                }
                out.add(hidden == 0 ? null : new Rectangle(x, line * (h + VGAP), plusWidth(fm, hidden), h));
                return out;
            }
            @Override public Dimension getPreferredSize() {
                FontMetrics fm = getFontMetrics(font); int widest = 0;
                for (int i = 0; i < statuses.size(); i++) widest = Math.max(widest, width(fm, i, null));
                return new Dimension(widest, lines * lineHeight(fm) + (lines - 1) * VGAP);
            }
            @Override public String getToolTipText(MouseEvent e) {
                var boxes = layout(getFontMetrics(font)).boxes();
                for (int i = 0; i < statuses.size(); i++)
                    if (boxes.get(i) != null && boxes.get(i).contains(e.getPoint())) return Tooltips.text(fullName(i) + ": " + progressTooltip(statuses.get(i)));
                var plus = boxes.getLast();
                if (plus != null && plus.contains(e.getPoint())) {
                    List<String> tips = new ArrayList<>();
                    for (int i = 0; i < statuses.size(); i++) if (boxes.get(i) == null) tips.add(fullName(i) + ": " + progressTooltip(statuses.get(i)));
                    return Tooltips.text(String.join(" | ", tips));
                }
                return getToolTipText();
            }
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                UiTheme.smoothText(g2);
                g2.setFont(font); FontMetrics fm = g2.getFontMetrics();
                var layout = layout(fm); var boxes = layout.boxes(); var shown = layout.shown();
                Color ink = dark ? new Color(0xE1E8F0) : new Color(0x34435B);
                for (int i = 0; i < statuses.size(); i++) {
                    Rectangle r = boxes.get(i); if (r == null) continue;
                    Color lane = colors.isEmpty() ? Color.GRAY : colors.get(i % colors.size());
                    boolean focused = i == focus;
                    g2.setColor(focused ? new Color(lane.getRed(), lane.getGreen(), lane.getBlue(), 60) : (dark ? new Color(0x1E2430) : Color.WHITE));
                    g2.fillRoundRect(r.x, r.y, r.width, r.height, r.height, r.height);
                    g2.setColor(lane); g2.setStroke(new BasicStroke(focused ? 2f : 1f));
                    g2.drawRoundRect(r.x, r.y, r.width - 1, r.height - 1, r.height, r.height);
                    g2.fillOval(r.x + PAD, r.y + (r.height - DOT) / 2, DOT, DOT);
                    int tx = r.x + PAD + DOT + 3, ty = r.y + (r.height - fm.getHeight()) / 2 + fm.getAscent();
                    if (shown != null) { g2.setColor(ink); g2.drawString(shown.get(i) + " ", tx, ty); tx += fm.stringWidth(shown.get(i) + " "); }
                    g2.setColor(pillColor(statuses.get(i), dark)); g2.drawString(pillText(statuses.get(i)), tx, ty);
                }
                Rectangle plus = boxes.getLast();
                if (plus != null) {
                    long hidden = boxes.subList(0, statuses.size()).stream().filter(java.util.Objects::isNull).count();
                    g2.setColor(dark ? new Color(0x6F7782) : new Color(0xB8C0CC)); g2.setStroke(new BasicStroke(1f));
                    g2.drawRoundRect(plus.x, plus.y, plus.width - 1, plus.height - 1, plus.height, plus.height);
                    g2.setColor(ink); g2.drawString("+" + hidden, plus.x + PAD, plus.y + (plus.height - fm.getHeight()) / 2 + fm.getAscent());
                }
                g2.dispose();
            }
        };
        pills.setName("laneStatusDots");
        List<String> tips = new ArrayList<>();
        for (int i = 0; i < statuses.size(); i++) tips.add((i < names.size() ? names.get(i) : "Actor " + (i + 1)) + ": " + progressTooltip(statuses.get(i)));
        pills.setToolTipText(Tooltips.text(String.join(" | ", tips)));
        return pills;
    }

    /**
     * Names for the pills, longest first: an actor whose name another one has also shows its company ("maker GLOBEX Ltd"), cut
     * shorter from one entry to the next but never until two companies read the same: those that begin alike lose the words
     * they share ("maker …ABC" for "Công ty TNHH ABC"). Then only the company when all have one name; then the
     * first letters of both ("ma ACM", "ch GLO": two makers and two checkers in a narrow column). The last entry has no company.
     */
    static List<List<String>> pillNames(List<String> names) {
        List<String> people = new ArrayList<>(), companies = new ArrayList<>();
        for (String name : names) {
            String[] parts = name.split(" · ", 2);
            people.add(cut(parts[0], 10)); companies.add(parts.length > 1 ? parts[1] : "");
        }
        for (int i = 0; i < people.size(); i++) if (java.util.Collections.frequency(people, people.get(i)) < 2) companies.set(i, ""); // its name says enough
        List<String> ends = withoutSharedWords(companies);
        long different = withCompanies(people, companies, true, Integer.MAX_VALUE).stream().distinct().count();
        List<List<String>> out = new ArrayList<>();
        boolean oneName = people.stream().distinct().count() == 1; // else "ACME" beside "checker" would hide that the checker is of ACME too
        for (boolean person : oneName ? new boolean[]{true, false} : new boolean[]{true}) for (int max = 24; max >= 3; max--) {
            List<String> labels = withCompanies(people, companies, person, max);
            if (labels.stream().distinct().count() < different) labels = withCompanies(people, ends, person, max);
            if (labels.stream().distinct().count() < different) break;
            if (out.isEmpty() || !out.getLast().equals(labels)) out.add(labels);
        }
        if (companies.stream().anyMatch(company -> !company.isEmpty())) for (int letters = 3; letters >= 1; letters--) {
            List<String> labels = firstLetters(people, companies, letters);
            if (labels.stream().distinct().count() < different) labels = firstLetters(people, ends, letters);
            if (labels.stream().distinct().count() < different) break;
            out.add(labels);
        }
        if (out.isEmpty() || !out.getLast().equals(people)) out.add(List.copyOf(people));
        return out;
    }

    private static List<String> withCompanies(List<String> people, List<String> companies, boolean person, int max) {
        return java.util.stream.IntStream.range(0, people.size())
                .mapToObj(i -> companies.get(i).isEmpty() ? people.get(i) : (person ? people.get(i) + " " : "") + cut(companies.get(i), max)).toList();
    }

    private static List<String> firstLetters(List<String> people, List<String> companies, int letters) {
        return java.util.stream.IntStream.range(0, people.size()).mapToObj(i -> companies.get(i).isEmpty() ? (letters == 3 ? people.get(i) : first(people.get(i), 3))
                : first(people.get(i), letters) + " " + first(companies.get(i), letters + 1)).toList();
    }

    private static String first(String text, int letters) {
        String whole = text.replace("…", "");
        return whole.substring(0, Math.min(letters, whole.length())).strip();
    }

    /** "…ABC" and "…XYZ" for companies that all begin with the same words (blank ones stay blank). */
    private static List<String> withoutSharedWords(List<String> companies) {
        List<String> given = companies.stream().filter(company -> !company.isEmpty()).distinct().toList();
        if (given.size() < 2) return companies;
        int shared = 0;
        for (int space = given.getFirst().indexOf(' '); space >= 0; space = given.getFirst().indexOf(' ', space + 1)) {
            String start = given.getFirst().substring(0, space + 1);
            if (!given.stream().allMatch(company -> company.startsWith(start))) break;
            shared = space + 1;
        }
        int from = shared;
        return from == 0 ? companies : companies.stream().map(company -> company.isEmpty() ? "" : "…" + company.substring(from)).toList();
    }

    private static String cut(String text, int max) { return text.length() > max ? text.substring(0, max - 1).strip() + "…" : text; }

    static String pillText(ManualRunProgress.Status status) {
        if (status.statusCode() > 0 && status.state() != ManualRunProgress.State.RUNNING) return status.statusCode() + (status.state() == ManualRunProgress.State.CHECK ? " !" : "");
        return switch (status.state()) {
            case FAILED -> "✗";
            case RUNNING -> "…";
            case STOPPED -> "■";
            default -> "—";
        };
    }

    private static Color pillColor(ManualRunProgress.Status status, boolean dark) {
        int group = status.statusCode() / 100;
        if (status.state() == ManualRunProgress.State.FAILED) return UiPalette.Tone.BAD.foreground();
        if (status.state() == ManualRunProgress.State.RUNNING) return UiPalette.Tone.WARN.foreground();
        if (status.state() == ManualRunProgress.State.CHECK) return checkTone(status.statusCode()).foreground();
        if (status.state() != ManualRunProgress.State.COMPLETED) return UiPalette.Tone.MUTED.foreground();
        return group >= 2 ? statusTone(status.statusCode()).foreground() : (dark ? new Color(0xE1E8F0) : new Color(0x34435B));
    }

    private static String progressTooltip(ManualRunProgress.Status status) {
        return status.state().label() + (status.attempt() == 0 ? "" : " · attempt " + status.attempt())
                + (status.statusCode() == 0 ? "" : " · HTTP " + status.statusCode())
                + (status.detail() == null || status.detail().isBlank() ? "" : " · " + status.detail());
    }

    private static JLabel buildHttpStatusBadge(ManualRunProgress.Status status, boolean dark, Font base) {
        boolean finished = status.state() == ManualRunProgress.State.COMPLETED
                || status.state() == ManualRunProgress.State.CHECK || status.state() == ManualRunProgress.State.FAILED || status.state() == ManualRunProgress.State.STOPPED;
        String text = status.statusCode() > 0 ? Integer.toString(status.statusCode()) : finished ? "—" : "";
        JLabel badge = new JLabel(text, JLabel.CENTER) {
            @Override protected void paintComponent(Graphics g) {
                if (!getText().isEmpty()) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(getBackground());
                    g2.fillRoundRect(0, 0, getWidth(), getHeight(), 6, 6);
                    g2.dispose();
                }
                super.paintComponent(g);
            }
        };
        badge.setName("requestHttpStatus");
        badge.setOpaque(false);
        UiPalette.Tone tone = status.state() == ManualRunProgress.State.CHECK ? checkTone(status.statusCode()) : statusTone(status.statusCode());
        badge.setForeground(tone.foreground());
        badge.setBackground(tone.background());
        if (base != null) badge.setFont(base.deriveFont(Font.BOLD, base.getSize2D() - 1f));
        badge.setBorder(BorderFactory.createEmptyBorder(0, 5, 0, 5));
        // Reserve the same width before/after execution; response changes must not resize the sidebar.
        badge.setPreferredSize(new java.awt.Dimension(badge.getFontMetrics(badge.getFont()).stringWidth("999") + 10,
                badge.getFontMetrics(badge.getFont()).getHeight()));
        badge.setToolTipText(Tooltips.text(status.statusCode() > 0 ? progressTooltip(status)
                : finished ? "No HTTP response · " + progressTooltip(status) : progressTooltip(status)));
        return badge;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Step mutations
    // ─────────────────────────────────────────────────────────────────────────

    /** {@code named} lists the people a step can be sent as; {@code before} saves what is typed for the step, false = leave it alone. */
    public void setPeople(java.util.function.Supplier<List<dev.nquangit.corestra.session.SessionHeaderChoice>> named, java.util.function.Predicate<FlowStep> before) { people = named; beforePerson = before; }
    private java.util.function.Supplier<List<dev.nquangit.corestra.session.SessionHeaderChoice>> people;
    private java.util.function.Predicate<FlowStep> beforePerson = step -> true;

    private void sendAs(FlowStep step, String person) {
        if (locked || !isEnabled() || !beforePerson.test(step)) return;
        FlowDefinition active = controller.activeFlow();
        if (active == null) return;
        controller.updateFlow(new FlowDefinition(active.id(), active.name(), active.description(), active.enabled(),
                active.steps().stream().map(each -> each.id().equals(step.id()) ? StepPerson.as(each, person) : each).toList(),
                active.rules(), active.aggregation(), active.triggerConfig()));
    }

    private void toggleStepEnabled(FlowStep step, boolean enabled) {
        FlowDefinition active = controller.activeFlow();
        if (active == null) return;
        List<FlowStep> steps = new ArrayList<>(active.steps());
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).id().equals(step.id())) {
                FlowStep s = steps.get(i);
                steps.set(i, s.withEnabled(enabled));
                break;
            }
        }
        controller.updateFlow(new FlowDefinition(active.id(), active.name(),
                active.description(), active.enabled(), steps, active.rules(),
                active.aggregation(), active.triggerConfig()));
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Drag-and-drop mouse handling
    // ─────────────────────────────────────────────────────────────────────────

    private void attachRowListeners(JPanel row, FlowStep step, int rowIndex, Set<Component> excluded) {
        MouseAdapter ma = new MouseAdapter() {
            private boolean dragging = false, refusedDrag;

            private void showPopup(MouseEvent event) {
                dragging = false;
                draggedStepId = null;
                dropTargetIndex = -1;
                dropIndicatorY = -1;
                openMenu(step, SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), listContainer));
            }

            @Override public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showPopup(e);
                    return;
                }
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                listContainer.requestFocusInWindow(); // rule copy/paste keys work while the list has focus
                dragging = refusedDrag = false;
                // Do NOT select or refresh here — that would destroy this row panel
                // mid-operation and break coordinate conversion during drag.
            }

            @Override public void mouseDragged(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e) || locked) return;
                if (filtering()) {
                    if (!refusedDrag) Toast.info(StepListPanel.this, "Clear the filter to move steps: hidden steps may sit between the ones shown");
                    refusedDrag = true;
                    return;
                }
                if (!dragging) {
                    dragging = true;
                    draggedStepId = step.id();
                }
                Point p = SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), listContainer);
                updateDropTarget(p.y);
                listContainer.repaint();
            }

            @Override public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showPopup(e);
                    return;
                }
                if (dragging) {
                    if (draggedStepId != null && dropTargetIndex >= 0) {
                        // Capture and clear drag state BEFORE commitDrop so that
                        // the refresh() triggered inside doesn't see draggedStepId != null
                        // and bail out early.
                        String fromId = draggedStepId;
                        int    toIdx  = dropTargetIndex;
                        draggedStepId   = null;
                        dropTargetIndex = -1;
                        dropIndicatorY  = -1;
                        commitDrop(fromId, toIdx);
                        return;
                    }
                } else if (SwingUtilities.isLeftMouseButton(e)) {
                    // Plain click (no drag) selects; a double-click renames.
                    // Latest version: a rename committed by this click may have replaced the captured step.
                    controller.setSelectedStep(latest(step));
                    if (e.getClickCount() == 2 && !locked) SwingUtilities.invokeLater(() -> renameStep(step));
                }
                dragging        = false;
                draggedStepId   = null;
                dropTargetIndex = -1;
                dropIndicatorY  = -1;
                listContainer.repaint();
            }
        };

        // Install on the row and all its children. Components in `excluded` handle their own
        // events (enableBox via ActionListener, "⋯" via its own).
        installOnTree(row, ma, excluded);
    }

    private static void installOnTree(Component c, MouseAdapter ma, Set<Component> excluded) {
        if (excluded.contains(c)) return;
        c.addMouseListener(ma);
        c.addMouseMotionListener(ma);
        if (c instanceof java.awt.Container ct) {
            for (Component child : ct.getComponents()) installOnTree(child, ma, excluded);
        }
    }

    /** Selects {@code step} and opens its menu at {@code at} of the list; the same menu for right click, "⋯" and Shift+F10. */
    private void openMenu(FlowStep step, Point at) {
        controller.setSelectedStep(step);
        if (locked) return;
        // Selection can replace the clicked row; anchor the menu to the stable container.
        // Built on open: flow settings (and the step) may have changed since the row was made.
        rowMenu(step).show(listContainer, at.x, at.y);
    }

    private void updateDropTarget(int mouseY) {
        Component[] children = listContainer.getComponents();
        for (int i = 0; i < children.length; i++) {
            Component c = children[i];
            if (!(c instanceof JPanel)) continue;  // skip the vertical glue filler
            Rectangle b = c.getBounds();
            if (mouseY <= b.y + b.height / 2) {
                dropTargetIndex = i;
                dropIndicatorY  = b.y;
                return;
            }
        }
        // After last row
        for (int i = children.length - 1; i >= 0; i--) {
            Component c = children[i];
            if (c instanceof JPanel && c.getHeight() > 0) {
                dropTargetIndex = i + 1;
                dropIndicatorY  = c.getBounds().y + c.getHeight();
                return;
            }
        }
    }

    private void commitDrop(String fromStepId, int rawToIndex) {
        FlowDefinition active = controller.activeFlow();
        if (active == null) return;

        List<FlowStep> steps = new ArrayList<>(active.steps());
        int fromIndex = -1;
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).id().equals(fromStepId)) { fromIndex = i; break; }
        }
        if (fromIndex < 0) return;

        int toIndex = rawToIndex;
        if (toIndex > fromIndex) toIndex--;   // compensate for the removal
        toIndex = Math.max(0, Math.min(toIndex, steps.size() - 1));
        if (fromIndex == toIndex) return;

        FlowStep moved = steps.remove(fromIndex);
        steps.add(toIndex, moved);

        // drag state already cleared before this call — refresh() triggered by
        // updateFlow will not be blocked by the draggedStepId guard.
        controller.updateFlow(new FlowDefinition(
                active.id(), active.name(), active.description(), active.enabled(),
                steps, active.rules(), active.aggregation(), active.triggerConfig()));
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Context menu
    // ─────────────────────────────────────────────────────────────────────────

    JPopupMenu rowMenu(FlowStep step) {
        List<MenuGroup.Entry> entries = new ArrayList<>();
        entries.addAll(addEntries());
        JMenuItem duplicateItem = entry(MenuGroup.CREATE, "Duplicate", null, () -> duplicateStep(step)).item();
        duplicateItem.setToolTipText("Adds a copy below this step; it starts disabled only when this step has an enabled auto-trigger");
        entries.add(new MenuGroup.Entry(MenuGroup.CREATE, duplicateItem));
        entries.add(entry(MenuGroup.EDIT, "Rename…", null, () -> SwingUtilities.invokeLater(() -> renameStep(step))));
        entries.add(entry(MenuGroup.EDIT, step.enabled() ? "Disable" : "Enable", null, () -> toggleStepEnabled(step, !step.enabled())));
        entries.add(new MenuGroup.Entry(MenuGroup.EDIT, RequestSendModeControl.menu(controller, step)));
        if (people != null) entries.add(new MenuGroup.Entry(MenuGroup.EDIT, StepPerson.menu(latest(step), people.get(), person -> sendAs(step, person))));
        entries.add(new MenuGroup.Entry(MenuGroup.EDIT, OrganizerLogControl.menu(controller, latest(step))));
        entries.addAll(flowSettingsEntries(step));
        if (!Objects.requireNonNullElse(step.notes(), "").isBlank()) {
            JMenuItem clearNote = entry(MenuGroup.DELETE, "Clear note", null, () -> clearNote(step)).item();
            clearNote.setToolTipText(Tooltips.text(ChooserPopup.clip(step.notes().replaceAll("\\s*\\R\\s*", " ⏎ "), 120)));
            entries.add(new MenuGroup.Entry(MenuGroup.DELETE, clearNote));
        }
        entries.add(entry(MenuGroup.CLIPBOARD, "Copy all rules of step", dev.nquangit.corestra.actions.HotkeyAction.COPY_RULES, () -> copyStepRules(latest(step))));
        entries.add(entry(MenuGroup.CLIPBOARD, "Paste rules", dev.nquangit.corestra.actions.HotkeyAction.PASTE_RULES, () -> pasteStepRules(step.id())));
        if (breakpointGutterEnabled) {
            entries.add(entry(MenuGroup.RUN, "Toggle breakpoint", null, () -> toggleBreakpoint(step.id())));
            JMenuItem clearItem = entry(MenuGroup.DELETE, "Clear all breakpoints", null, this::clearBreakpoints).item();
            FlowDefinition active = controller.activeFlow();
            clearItem.setEnabled(active != null && active.steps().stream().map(FlowStep::id).anyMatch(isBreakpoint));
            entries.add(new MenuGroup.Entry(MenuGroup.DELETE, clearItem));
        }
        if (accessController != null) {
            entries.add(entry(MenuGroup.SUGGEST, "Convert Step to Access Template", null, () -> convertToAccessTemplate(step)));
            entries.add(entry(MenuGroup.SUGGEST, "Add Step as Matrix Target", null, () -> addAsMatrixTarget(step)));
            entries.add(entry(MenuGroup.SUGGEST, "Suggest Setup from This Step", null, () -> suggestSetupFromStep(step)));
        }
        for (var extra : rowActions) {
            entries.add(entry(extra.group(), extra.label(), null, () -> extra.action().accept(latest(step))));
        }
        entries.addAll(undoEntry());
        entries.add(entry(MenuGroup.DELETE, "Delete", null, () -> removeStep(step)));
        return MenuGroup.popup(entries);
    }

    /** "Undo: Deleted step …", while there is one. */
    private List<MenuGroup.Entry> undoEntry() {
        return undo.available() ? List.of(entry(MenuGroup.EDIT, ChooserPopup.clip(undo.label(), 80),
                dev.nquangit.corestra.actions.HotkeyAction.UNDO_REMOVE, undo::run)) : List.of();
    }

    /** "Skip all flow settings here" / "Use all flow settings here", each enabled only when it changes something. */
    private List<MenuGroup.Entry> flowSettingsEntries(FlowStep step) {
        FlowDefinition flow = controller.activeFlow();
        if (flow == null) return List.of();
        var rules = flow.rules();
        List<String> ids = RuleSummaryPanel.sharedRuleIds(rules);
        if (ids.isEmpty()) return List.of();
        long skipped = ids.stream().filter(id -> rules.excludedSteps(id).contains(step.id())).count();
        JMenuItem skip = entry(MenuGroup.EDIT, "Skip all flow settings here", null, () -> controller.updateActiveFlowRules(
                RuleSummaryPanel.withAllApplied(controller.activeFlow().rules(), step.id(), false))).item();
        skip.setEnabled(skipped < ids.size());
        skip.setToolTipText("This step skips every current ⚙ Flow settings rule (shared rules, target, If/Then); rules added later still apply");
        JMenuItem use = entry(MenuGroup.EDIT, "Use all flow settings here", null, () -> controller.updateActiveFlowRules(
                RuleSummaryPanel.withAllApplied(controller.activeFlow().rules(), step.id(), true))).item();
        use.setEnabled(skipped > 0);
        return List.of(new MenuGroup.Entry(MenuGroup.EDIT, skip), new MenuGroup.Entry(MenuGroup.EDIT, use));
    }

    private static MenuGroup.Entry entry(MenuGroup group, String label, dev.nquangit.corestra.actions.HotkeyAction key, Runnable action) {
        JMenuItem item = new JMenuItem(label);
        if (key != null) item.setAccelerator(dev.nquangit.corestra.actions.Hotkeys.stroke(key)); // display only; the binding lives on this panel
        item.addActionListener(e -> action.run());
        return new MenuGroup.Entry(group, item);
    }

    /** Rule clipboard shared with the rule tables; package-private for tests. */
    final RuleTransfer transfer;
    void copyStepRules(FlowStep step) {
        if (step != null) transfer.copy(this, step.extractRules(), step.injectRules());
    }

    void pasteStepRules(String stepId) {
        if (locked || !isEnabled() || !beforeDuplicate.getAsBoolean()) return;
        transfer.paste(this, stepId, true, true);
    }

    private void installRuleKeys() {
        bindKey(dev.nquangit.corestra.actions.HotkeyAction.COPY_RULES, "corestra.steps.copyRules", () -> copyStepRules(controller.selectedStep()));
        bindKey(dev.nquangit.corestra.actions.HotkeyAction.PASTE_RULES, "corestra.steps.pasteRules", () -> {
            FlowStep step = controller.selectedStep();
            if (step != null) pasteStepRules(step.id());
        });
        dev.nquangit.corestra.ui.component.HotkeyBinder.bind(this, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT,
                dev.nquangit.corestra.actions.HotkeyAction.UNDO_REMOVE, "corestra.steps.undo");
        getActionMap().put("corestra.steps.undo", new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) { undo.run(); }
            @Override public boolean isEnabled() { // while renaming or filtering, Ctrl+Z belongs to the text
                return undo.available() && !locked && !(java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner()
                        instanceof javax.swing.text.JTextComponent);
            }
        });
        listKey("UP", () -> step(-1));
        listKey("DOWN", () -> step(1));
        listKey("HOME", () -> step(Integer.MIN_VALUE));
        listKey("END", () -> step(Integer.MAX_VALUE));
        listKey("SPACE", () -> {
            FlowStep step = controller.selectedStep();
            if (step != null && !locked) toggleStepEnabled(latest(step), !latest(step).enabled());
        });
        for (String key : new String[]{"shift F10", "CONTEXT_MENU"})
            listContainer.getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke(key), "corestra.steps.menu");
        listContainer.getActionMap().put("corestra.steps.menu", new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) {
                FlowDefinition flow = controller.activeFlow();
                int index = flow == null || selectedStepId == null ? -1 : indexOf(flow, selectedStepId);
                if (index < 0) return;
                Rectangle row = listContainer.getComponent(index).getBounds();
                openMenu(flow.steps().get(index), new Point(row.x + 40, row.y + row.height));
            }
        });
    }

    private void listKey(String key, Runnable action) {
        listContainer.getInputMap(WHEN_FOCUSED).put(javax.swing.KeyStroke.getKeyStroke(key), "corestra.steps." + key);
        listContainer.getActionMap().put("corestra.steps." + key, new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) { action.run(); }
        });
    }

    /** Selects the next shown step in the direction of {@code by}; the smallest and largest int = first and last. */
    private void step(int by) {
        FlowDefinition flow = controller.activeFlow();
        if (flow == null) return;
        List<Integer> shown = java.util.stream.IntStream.range(0, flow.steps().size()).filter(i -> listContainer.getComponent(i).isVisible()).boxed().toList();
        if (shown.isEmpty()) return;
        int at = selectedStepId == null ? -1 : shown.indexOf(indexOf(flow, selectedStepId));
        int next = (int) Math.clamp((long) at + by, 0, shown.size() - 1);
        if (next != at) goTo(shown.get(next));
    }

    private void bindKey(dev.nquangit.corestra.actions.HotkeyAction key, String name, Runnable action) {
        // Ancestor-of-focused, never global: Burp editors elsewhere keep Ctrl+V.
        dev.nquangit.corestra.ui.component.HotkeyBinder.bind(this, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, key, name);
        getActionMap().put(name, new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) { action.run(); }
        });
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Badge / pill builders
    // ─────────────────────────────────────────────────────────────────────────

    private static JLabel buildMethodBadge(String method, boolean dark, Font base) {
        JLabel badge = new JLabel(method);
        badge.setForeground(methodColor(method));
        badge.setBorder(BorderFactory.createEmptyBorder(1, 0, 1, 5));
        badge.setAlignmentY(Component.CENTER_ALIGNMENT);
        if (base != null) badge.setFont(base.deriveFont(Font.PLAIN, base.getSize2D() - 1f));
        badge.setMaximumSize(badge.getPreferredSize());
        return badge;
    }

    /** Host and path/query for the row; default ports are omitted to save width. */
    static String endpointSummary(StoredRequestTemplate t) {
        if (t == null) return "";
        boolean defaultPort = ("https".equalsIgnoreCase(t.scheme()) && t.port() == 443)
                || ("http".equalsIgnoreCase(t.scheme()) && t.port() == 80);
        return Objects.toString(t.host(), "") + (defaultPort ? "" : ":" + t.port()) + Objects.toString(t.pathAndQuery(), "");
    }

    private static final java.util.regex.Pattern STATUS_LINE = java.util.regex.Pattern.compile("^HTTP/\\S+ (\\d{3})");

    /** Status code of a stored Base64 response, decoding only its first bytes; 0 when absent or unreadable. */
    static int lastStatusCode(String base64Response) {
        if (base64Response == null || base64Response.length() < 4) return 0;
        try {
            byte[] head = java.util.Base64.getDecoder().decode(base64Response.substring(0, Math.min(64, base64Response.length()) & ~3));
            var matcher = STATUS_LINE.matcher(new String(head, java.nio.charset.StandardCharsets.ISO_8859_1));
            return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
        } catch (IllegalArgumentException unreadable) {
            return 0;
        }
    }

    private static void addBadge(JPanel badges, JLabel badge) {
        if (badges.getComponentCount() > 0) badges.add(Box.createHorizontalStrut(4));
        badges.add(badge);
    }

    private static String targetTooltip(FlowStep step, TargetRule rule) {
        String source = step.targetRule() != null && step.targetRule().id().equals(rule.id()) ? "step" : "flow";
        String connect = rule.connectTo().isBlank() ? "captured origin" : rule.connectTo();
        String host = switch (rule.hostMode()) {
            case FOLLOW_CONNECT -> "follow connect";
            case KEEP -> "keep original";
            case CUSTOM -> rule.host();
        };
        String sni = switch (rule.sniMode()) {
            case DEFAULT -> "Burp default";
            case FOLLOW_HOST -> "same as Host";
            case CUSTOM -> rule.sni();
        };
        return "Target rule '" + rule.name() + "' (" + source + "): connect " + connect + ", Host " + host
                + ", SNI " + sni + "; change it in the step's Target tab or Flow settings";
    }

    private static JLabel buildRuleBadge(String shortName, String name, int count, boolean dark, Font base) {
        UiPalette.Tone tone = UiPalette.Tone.MUTED; // counts, not results
        Color background = tone.background();
        Color foreground = tone.foreground();
        JLabel label = new JLabel(shortName + " " + count) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D copy = (Graphics2D) g.create();
                copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                copy.setColor(getBackground()); copy.fillRoundRect(0, 0, getWidth(), getHeight(), 6, 6); copy.dispose();
                super.paintComponent(g);
            }
        };
        label.setName("flowiseRuleBadge"); label.setOpaque(false); label.setBackground(background); label.setForeground(foreground);
        label.setToolTipText(Tooltips.text(name + ": " + count)); label.setBorder(BorderFactory.createEmptyBorder(1, 5, 1, 5));
        if (base != null) label.setFont(base.deriveFont(Font.BOLD, base.getSize2D() - 1.5f));
        label.setMaximumSize(label.getPreferredSize()); return label;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Step actions
    // ─────────────────────────────────────────────────────────────────────────

    /** Hook run before a step is deleted (Manual Testing saves its editor, so Undo brings the typed request back). */
    public void setBeforeRemove(Runnable hook) { beforeRemove = java.util.Objects.requireNonNull(hook); }
    private Runnable beforeRemove = () -> { };

    void removeStep(FlowStep step) {
        beforeRemove.run();
        FlowDefinition active = controller.activeFlow();
        if (active == null || indexOf(active, step.id()) < 0) return;
        List<FlowStep> updated = new ArrayList<>(active.steps());
        updated.removeIf(s -> s.id().equals(step.id()));
        AggregationPlan agg = active.aggregation();
        if (agg.enabled() && agg.finalStepId().equals(step.id()))
            agg = AggregationPlan.disabled();
        FlowDefinition next;
        try {
            next = new FlowDefinition(active.id(), active.name(), active.description(), active.enabled(), updated, active.rules(), agg, active.triggerConfig());
        } catch (IllegalArgumentException needed) {
            RemovalUndo.refused(this, "\"" + ChooserPopup.clip(step.name(), 40) + "\" was not deleted: " + neededBy(active, step.id()));
            return;
        }
        controller.updateFlow(next);
        RemovalUndo.offer(undo, this, controller, "Deleted step \"" + ChooserPopup.clip(step.name(), 40) + "\"", active);
    }

    /** Who requires the step, by name. */
    private static String neededBy(FlowDefinition flow, String stepId) {
        List<String> users = flow.steps().stream().filter(other -> other.preconditions().stream()
                        .anyMatch(needs -> needs.preconditionType() == FlowStep.PreconditionType.STEP_COMPLETED && stepId.equals(needs.subjectKey())))
                .map(other -> "step \"" + other.name() + "\"").collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        if (flow.triggerConfig().prerequisiteStepIds().contains(stepId)) users.add("the flow's trigger");
        return "required by " + String.join(", ", users) + ".";
    }

    /** Edits the step name in place; the edit targets this flow/step by id even if the list changes meanwhile. */
    void renameStep(FlowStep step) {
        if (renameEditor != null) renameEditor.commit();
        FlowDefinition active = controller.activeFlow();
        JLabel label = nameLabels.get(step.id());
        if (active == null || label == null || label.getParent() == null || indexOf(active, step.id()) < 0) return;
        String flowId = active.id();
        renameEditor = InlineEditor.start(label, name -> renameStep(flowId, step.id(), name));
    }

    private void renameStep(String flowId, String stepId, String name) {
        controller.flows().stream().filter(f -> f.id().equals(flowId)).findFirst().ifPresent(flow -> {
            int index = indexOf(flow, stepId);
            if (index >= 0) replaceStep(flow, index, flow.steps().get(index).withName(name), false);
        });
    }

    /** Removes the step's note (notes have no editor any more; old flows may still carry one). */
    private void clearNote(FlowStep step) {
        FlowDefinition active = controller.activeFlow();
        int index = active == null ? -1 : indexOf(active, step.id());
        if (index >= 0) replaceStep(active, index, active.steps().get(index).withNotes(""), false);
    }

    private FlowStep latest(FlowStep step) {
        FlowDefinition active = controller.activeFlow();
        int index = active == null ? -1 : indexOf(active, step.id());
        return index < 0 ? step : active.steps().get(index);
    }

    /**
     * Opt-in "Add request"-style action: shown first in every row menu, on a right-click in the empty list area and as
     * the "+ …" link under the rows. Replaces earlier add actions. Off by default. Call on the EDT.
     */
    public void setAddAction(String label, Runnable action) {
        addActions.clear();
        addAddAction(label, action);
    }

    /** Appends another add action (e.g. "Paste raw request…" next to "From Proxy history…"). Call on the EDT. */
    public void addAddAction(String label, Runnable action) {
        addActions.add(new AddAction(Objects.requireNonNull(label, "label"), Objects.requireNonNull(action, "action")));
        refreshAddFooter();
        renderedFlow = null; refresh();
    }

    /** Text of the "+" link under the rows when there are several add actions (default "+ Add step"). */
    public void setAddFooterLabel(String label) {
        addFooterLabel = Objects.requireNonNull(label, "label");
        refreshAddFooter();
    }
    private record AddAction(String label, Runnable action) { }
    private final List<AddAction> addActions = new ArrayList<>();
    private String addFooterLabel = "+ Add step";

    private List<MenuGroup.Entry> addEntries() {
        return addActions.stream().map(add -> entry(MenuGroup.CREATE, add.label(), null, add.action())).toList();
    }

    private void refreshAddFooter() {
        addFooter.setVisible(!addActions.isEmpty() && !locked);
        addFooter.setText(addActions.size() == 1 ? "+ " + addActions.getFirst().label().replace("…", "") : addFooterLabel);
    }

    private void addFooterPressed() {
        if (locked || !isEnabled() || addActions.isEmpty()) return;
        if (addActions.size() == 1) addActions.getFirst().action().run();
        else MenuGroup.popup(addEntries()).show(addFooter, 0, addFooter.getHeight());
    }

    /**
     * Extra row-menu action in {@code group} (which sets its color and position); it receives the right-clicked request,
     * which is selected first. Call on the EDT.
     */
    public void addRowAction(String label, MenuGroup group, Consumer<FlowStep> action) {
        rowActions.add(new RowAction(Objects.requireNonNull(label, "label"), Objects.requireNonNull(group, "group"),
                Objects.requireNonNull(action, "action")));
        renderedFlow = null; refresh();
    }
    private record RowAction(String label, MenuGroup group, Consumer<FlowStep> action) { }
    private final List<RowAction> rowActions = new ArrayList<>();

    /** Menu for a right-click below the rows; empty unless {@link #setAddAction} was called. */
    JPopupMenu emptyAreaMenu() {
        List<MenuGroup.Entry> entries = new ArrayList<>(addEntries());
        entries.addAll(undoEntry());
        return MenuGroup.popup(entries);
    }
    /** Hook run before duplicating or pasting rules; returning false aborts (Manual Testing saves its editor first). */
    public void setBeforeDuplicate(java.util.function.BooleanSupplier hook) { beforeDuplicate = java.util.Objects.requireNonNull(hook); }
    private java.util.function.BooleanSupplier beforeDuplicate = () -> true;

    /** Inserts a copy (new id) right after the step; disabled when it carries an enabled auto-trigger, so it cannot double-fire. */
    private void duplicateStep(FlowStep step) {
        if (!beforeDuplicate.getAsBoolean()) return;
        FlowDefinition active = controller.activeFlow();
        if (active == null) return;
        int index = indexOf(active, step.id());
        if (index < 0) return;
        FlowStep copy = copyOf(active.steps().get(index), java.util.UUID.randomUUID().toString());
        replaceStep(active, index + 1, copy, true);
        controller.setSelectedStep(copy);
    }

    static FlowStep copyOf(FlowStep s, String newId) {
        return new FlowStep(newId, s.name() + " (copy)", s.enabled() && !s.triggerRule().enabled(), s.notes(), s.requestTemplate(), s.extractRules(),
                s.injectRules(), s.preconditions(), s.errorStrategy(), s.lastResponseRaw(), s.triggerRule(),
                s.includeInAggregation(), s.conditionActionRules(), s.sendModeOverride(), s.manualInjectRulesEnabled(), s.targetRule(), s.organizerLog());
    }

    private static int indexOf(FlowDefinition flow, String stepId) {
        for (int i = 0; i < flow.steps().size(); i++) {
            if (flow.steps().get(i).id().equals(stepId)) return i;
        }
        return -1;
    }

    private void replaceStep(FlowDefinition active, int index, FlowStep step, boolean insert) {
        List<FlowStep> steps = new ArrayList<>(active.steps());
        if (insert) steps.add(index, step); else steps.set(index, step);
        controller.updateFlow(new FlowDefinition(active.id(), active.name(), active.description(), active.enabled(),
                steps, active.rules(), active.aggregation(), active.triggerConfig()));
    }

    private void convertToAccessTemplate(FlowStep step) {
        FlowDefinition active = controller.activeFlow();
        if (active == null) {
            return;
        }
        try {
            AccessRequestTemplate template =
                    accessController.createTemplateFromFlowStep(active, step, OperationMetadata.unknown());
            Toast.success(this, "Created Access template \"" + template.name() + "\" (off): Access Testing > Templates");
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(),
                    "Access Template", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void addAsMatrixTarget(FlowStep step) {
        FlowDefinition active = controller.activeFlow();
        if (active == null) {
            return;
        }
        if (accessController.activeAuthProfiles().isEmpty()) {
            MessageDialogs.showMessageDialog(this,
                    "Create at least one auth profile before adding a matrix target.",
                    "Add Matrix Target",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        MatrixTargetPanel form = dev.nquangit.corestra.ui.component.FormDialogs.pickOnly(new MatrixTargetPanel(accessController));
        if (!dev.nquangit.corestra.ui.component.FormDialogs.showForm(this,
                withSummary(form, "Create a disabled matrix row from this step?", active, step), "Add as Matrix Target")) {
            return;
        }
        try {
            AccessTestCase row = accessController.addFlowStepAsMatrixTarget(
                    active,
                    step,
                    form.authProfileId(),
                    form.dataProfileId(),
                    form.expected());
            Toast.success(this, "Created Matrix row \"" + row.name() + "\" (off): Access Testing > Matrix");
        } catch (RuntimeException exception) {
            MessageDialogs.showMessageDialog(this, exception.getMessage(),
                    "Add Matrix Target", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void suggestSetupFromStep(FlowStep step) {
        FlowDefinition active = controller.activeFlow();
        if (active == null) {
            return;
        }
        SetupSuggestionResult suggestion =
                accessController.suggestSetupFromFlow(active.id(), step.id(), RenderMode.STRICT);
        JTextArea text = new JTextArea(setupSuggestionText(suggestion, controller.flows(), active));
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setRows(12);
        text.setColumns(52);
        MessageDialogs.showMessageDialog(
                this,
                new JScrollPane(text),
                "Setup Suggestion",
                JOptionPane.INFORMATION_MESSAGE);
    }

    private static JPanel withSummary(JPanel form, String title, FlowDefinition flow, FlowStep step) {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        JTextArea summary = new JTextArea(confirmationText(title, flow, step));
        summary.setEditable(false);
        summary.setLineWrap(true);
        summary.setWrapStyleWord(true);
        summary.setOpaque(false);
        panel.add(summary, BorderLayout.NORTH);
        panel.add(form, BorderLayout.CENTER);
        return panel;
    }

    private static String confirmationText(String title, FlowDefinition flow, FlowStep step) {
        StoredRequestTemplate request = step.requestTemplate();
        return title + "\n\n"
                + "Flow: " + flow.name() + "\n"
                + "Step: " + step.name() + "\n"
                + "Request: " + request.method() + " " + request.host() + request.pathAndQuery() + "\n\n"
                + "No HTTP request will be sent. Generated artifacts are disabled by default.";
    }

    static String setupSuggestionText(SetupSuggestionResult suggestion, List<FlowDefinition> flows, FlowDefinition flow) {
        String setupFlowId = suggestion.suggestedSetup().setupFlowId();
        String untilStepId = suggestion.suggestedSetup().untilBeforeStepId();
        StringBuilder text = new StringBuilder();
        text.append("Result: ").append(suggestion.success() ? "RUN_PREFIX can be suggested" : "Manual setup needed")
                .append('\n');
        if (!suggestion.reason().isBlank()) {
            text.append("Reason: ").append(suggestion.reason()).append('\n');
        }
        text.append('\n').append("Suggested setup: ")
                .append(suggestion.suggestedSetup().mode()).append('\n')
                .append("Setup flow: ").append(setupFlowId.isBlank() ? "-" : FlowLabels.flowLabel(flows, setupFlowId)).append('\n')
                .append("Until before step: ").append(untilStepId.isBlank() ? "-"
                        : FlowLabels.stepLabel(flows, setupFlowId.isBlank() ? flow.id() : setupFlowId, untilStepId)).append('\n')
                .append("Scenario policy: ").append(suggestion.suggestedSetup().scenarioPolicy()).append('\n');
        text.append('\n').append("Required scenario variables").append('\n');
        if (suggestion.requiredScenarioVariables().isEmpty()) {
            text.append("- none").append('\n');
        } else {
            suggestion.requiredScenarioVariables().forEach(ref ->
                    text.append("- ").append(ref.scopedKey())
                            .append(" from ")
                            .append(suggestion.producerStepIds().containsKey(ref)
                                    ? FlowLabels.stepLabel(flow, suggestion.producerStepIds().get(ref)) : "missing producer")
                            .append('\n'));
        }
        if (!suggestion.warnings().isEmpty()) {
            text.append('\n').append("Warnings").append('\n');
            suggestion.warnings().forEach(warning -> text.append("- ").append(warning).append('\n'));
        }
        return text.toString();
    }

    private static final class MatrixTargetPanel extends JPanel {
        private final JComboBox<ComboItem> auth = new JComboBox<>();
        private final JComboBox<ComboItem> data = new JComboBox<>();
        private final JComboBox<ExpectedResult> expected = EnumLabels.combo(ExpectedResult.values());

        private MatrixTargetPanel(AccessUiController controller) {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            for (AuthProfile profile : AuthProfile.anonymousLast(controller.activeAuthProfiles())) {
                auth.addItem(new ComboItem(profile.id(), profile.label()));
            }
            data.addItem(new ComboItem("", ""));
            for (DataProfile profile : controller.dataProfiles()) {
                data.addItem(new ComboItem(profile.id(), controller.label(profile)));
            }
            expected.setSelectedItem(ExpectedResult.REVIEW);
            add(labelled("Target Auth", auth));
            add(labelled("Data Profile", data));
            add(labelled("Expected", expected));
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

        private static JPanel labelled(String label, java.awt.Component component) {
            JPanel panel = new JPanel(new BorderLayout(6, 2));
            panel.setBorder(BorderFactory.createEmptyBorder(3, 0, 3, 0));
            panel.add(new JLabel(label), BorderLayout.NORTH);
            panel.add(component, BorderLayout.CENTER);
            return panel;
        }
    }

    private record ComboItem(String id, String label) {
        private ComboItem {
            id = id == null ? "" : id;
            label = label == null ? "" : label;
        }

        @Override
        public String toString() {
            return label.isBlank() ? id : label;
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Method colours: reads quiet, writes normal, DELETE red
    // ─────────────────────────────────────────────────────────────────────────

    private static Color methodColor(String m) {
        return switch (m) {
            case "GET", "HEAD", "OPTIONS" -> UiPalette.muted();
            case "DELETE" -> UiPalette.Tone.BAD.foreground();
            default -> UiPalette.text();
        };
    }

    /** An answer that needs a look is never green, whatever its status. */
    private static UiPalette.Tone checkTone(int code) {
        return code >= 400 ? UiPalette.Tone.BAD : UiPalette.Tone.WARN;
    }

    private static UiPalette.Tone statusTone(int code) {
        int group = code / 100;
        return group == 2 ? UiPalette.Tone.OK : group == 3 ? UiPalette.Tone.WARN : group >= 4 ? UiPalette.Tone.BAD : UiPalette.Tone.MUTED;
    }
}
