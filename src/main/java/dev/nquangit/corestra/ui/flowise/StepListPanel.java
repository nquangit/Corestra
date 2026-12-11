package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.access.auth.AuthProfile;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.dependency.SetupSuggestionResult;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.matrix.ExpectedResult;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.access.variable.RenderMode;
import dev.nquangit.corestra.flow.AggregationPlan;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.component.InlineEditor;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.UiTheme;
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
    private final JPanel listContainer;
    private final JPanel settingsRow;
    private final JLabel settingsLabel = new JLabel("\u2699 Flow settings");
    private final JLabel settingsBadge = new JLabel();

    private List<FlowStep> renderedSteps;
    private boolean renderedDark;
    private Color renderedBackground;
    private boolean executionProgressEnabled;
    private String executionFlowId;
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
        setPreferredSize(new java.awt.Dimension(presentation == Presentation.FLOWISE ? FlowWorkspacePanel.SIDEBAR_WIDTH : 260, 300));

        listContainer = new JPanel() {
            @Override
            protected void paintChildren(Graphics g) {
                super.paintChildren(g);
                // Draw drag-drop indicator line while dragging.
                if (draggedStepId != null && dropIndicatorY >= 0) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(new Color(0x3B82F6));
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
        // Pinned above the steps but outside listContainer, so component index == step index stays true
        // and the row can never be dragged, dropped on or deleted.
        settingsRow = buildSettingsRow();
        add(settingsRow, BorderLayout.NORTH);
        // Rows have their own listeners, so only presses on the empty area reach these components.
        MouseAdapter emptyArea = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { maybeShow(e); }
            @Override public void mouseReleased(MouseEvent e) { maybeShow(e); }
            private void maybeShow(MouseEvent e) {
                if (!e.isPopupTrigger() || addAction == null || !isEnabled() || locked) return;
                emptyAreaMenu().show(e.getComponent(), e.getX(), e.getY());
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

    /** Locks reorder, enable toggles, remove, rename, breakpoints and the context menus; selection keeps working. Call on the EDT. */
    public void setLocked(boolean value) {
        if (locked == value) return;
        locked = value;
        renderedSteps = null;
        refresh();
    }

    /** Enables the optional breakpoint gutter and context actions; disabled by default. Call on the EDT. */
    public void setBreakpointGutter(boolean enabled, Predicate<String> isBreakpoint, Consumer<String> toggle) {
        breakpointGutterEnabled = enabled;
        this.isBreakpoint = enabled ? Objects.requireNonNull(isBreakpoint, "isBreakpoint") : ignored -> false;
        breakpointToggle = enabled ? Objects.requireNonNull(toggle, "toggle") : ignored -> { };
        renderedSteps = null;
        refresh();
    }

    /**
     * Multi-actor variant: one status per lane (in lane order) per step, drawn as one pill per lane in {@code laneColors}
     * labelled by {@code laneNames}. The row tint, state label and HTTP badge follow lane {@code focusLane} (the actor
     * being viewed), never another actor's result. Call on the EDT.
     */
    public void setLaneExecutionStatuses(String flowId, Map<String, List<ManualRunProgress.Status>> statuses, List<Color> laneColors,
                                         List<String> laneNames, int focusLane) {
        if (!this.laneNames.equals(laneNames) || this.focusLane != focusLane) {
            this.laneNames = List.copyOf(laneNames); this.focusLane = focusLane; renderedSteps = null;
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
        boolean first = !executionProgressEnabled; executionProgressEnabled = true; executionFlowId = flowId;
        executionStatuses = Map.copyOf(statuses); laneStatuses = lanes; laneColors = colors; if (first) renderedSteps = null;
        refresh();
        var active = controller.activeFlow();
        if (active == null || !active.id().equals(flowId)) return;
        for (int i = 0; i < active.steps().size(); i++) {
            var s = executionStatuses.get(active.steps().get(i).id());
            if (s != null && s.state() == ManualRunProgress.State.RUNNING && !s.equals(previous.get(active.steps().get(i).id()))) {
                JPanel row = (JPanel) listContainer.getComponent(i);
                row.scrollRectToVisible(new Rectangle(0, 0, row.getWidth(), row.getHeight()));
                break;
            }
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
        if (steps.equals(renderedSteps) && dark == renderedDark && Objects.equals(listBg, renderedBackground)) {
            boolean selectionChanged = !Objects.equals(previousSelection, selectedStepId);
            if (!selectionChanged && renderedStatuses.equals(executionStatuses) && renderedLaneStatuses.equals(laneStatuses)) return;
            for (int i = 0; i < steps.size(); i++) {
                String id = steps.get(i).id();
                if ((selectionChanged && (id.equals(previousSelection) || id.equals(selectedStepId)))
                        || !Objects.equals(renderedStatuses.get(id), executionStatuses.get(id))
                        || !Objects.equals(renderedLaneStatuses.get(id), laneStatuses.get(id))) {
                    listContainer.remove(i);
                    listContainer.add(buildRow(steps.get(i), i, dark, listBg), i);
                }
            }
            renderedStatuses = executionStatuses; renderedLaneStatuses = laneStatuses;
            listContainer.revalidate();
            listContainer.repaint();
            return;
        }
        renderedSteps = steps;
        renderedDark = dark;
        renderedBackground = listBg;
        renderedStatuses = executionStatuses; renderedLaneStatuses = laneStatuses;
        listContainer.removeAll(); // an in-progress rename commits when its row is removed
        nameLabels.clear();
        listContainer.setBackground(listBg);

        for (int i = 0; i < steps.size(); i++) {
            listContainer.add(buildRow(steps.get(i), i, dark, listBg));
        }
        listContainer.add(Box.createVerticalGlue());
        listContainer.revalidate();
        listContainer.repaint();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Row builder
    // ─────────────────────────────────────────────────────────────────────────

    private JPanel buildSettingsRow() {
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setName("flowSettingsRow");
        row.setOpaque(true);
        settingsLabel.setFont(settingsLabel.getFont().deriveFont(Font.BOLD));
        settingsBadge.setOpaque(true);
        settingsBadge.setBorder(BorderFactory.createEmptyBorder(1, 6, 1, 6));
        row.add(settingsLabel, BorderLayout.CENTER);
        row.add(settingsBadge, BorderLayout.EAST);
        row.setToolTipText("Header & rules applied to every step, and default variables of each run");
        row.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && controller.activeFlow() != null) controller.selectFlowSettings();
            }
        });
        return row;
    }

    private void refreshSettingsRow(FlowDefinition active, boolean dark, Color listBg) {
        settingsRow.setVisible(active != null);
        if (active == null) return;
        boolean selected = controller.flowSettingsSelected();
        Color sep = dark ? new Color(0x1E293B) : new Color(0xE9EEF5);
        boolean roomy = presentation == Presentation.FLOWISE;
        settingsRow.setBackground(selected ? (dark ? new Color(0x173D66) : new Color(0xD0E3FF)) : listBg);
        settingsRow.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, selected ? 4 : 0, 2, 0, selected ? (dark ? new Color(0x79B8FF) : new Color(0x2563BE)) : sep),
                BorderFactory.createEmptyBorder(roomy ? 9 : 6, (roomy ? 10 : 8) - (selected ? 4 : 0), roomy ? 9 : 6, roomy ? 9 : 7)));
        int count = active.rules().activeCount();
        settingsBadge.setText(Integer.toString(count));
        settingsBadge.setVisible(count > 0);
        settingsBadge.setToolTipText(count + " enabled shared rule(s) and default variable(s)");
        settingsBadge.setBackground(dark ? new Color(0x1E3A5F) : new Color(0xDBEAFE));
        settingsBadge.setForeground(dark ? new Color(0xBFDBFE) : new Color(0x1E40AF));
        settingsRow.revalidate();
        settingsRow.repaint();
    }

    private JPanel buildRow(FlowStep step, int index, boolean dark, Color listBg) {
        boolean selected = step.id().equals(selectedStepId);
        boolean roomy = presentation == Presentation.FLOWISE;

        // ── Colours ──────────────────────────────────────────────────────────
        Color sep = dark ? new Color(0x1E293B) : new Color(0xE9EEF5);

        JPanel row = new JPanel(new BorderLayout(8, 0)) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (selected) {
                    // Keep selection visible when the editor owns focus and across progress updates.
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setColor(dark ? new Color(0x79B8FF) : new Color(0x2563BE));
                    g2.fillRect(0, 0, 4, getHeight());
                    g2.drawRect(0, 0, getWidth() - 1, getHeight() - 2);
                    g2.dispose();
                }
            }
        };

        row.setBackground(listBg);
        ManualRunProgress.Status progress = executionProgressEnabled
                ? (controller.activeFlow() != null && Objects.equals(executionFlowId, controller.activeFlow().id())
                    ? executionStatuses.getOrDefault(step.id(), ManualRunProgress.Status.initial(step.enabled()))
                    : ManualRunProgress.Status.initial(step.enabled())) : null;
        if (progress != null) {
            Color tint = switch (progress.state()) {
                case RUNNING -> dark ? new Color(0x3F340F) : new Color(0xFFF5CC);
                case COMPLETED -> dark ? new Color(0x103321) : new Color(0xEAF8EE);
                case FAILED -> dark ? new Color(0x3D2028) : new Color(0xFDEDEF);
                default -> dark ? new Color(0x242A34) : new Color(0xF1F3F5);
            };
            row.setBackground(tint); row.putClientProperty("executionState", progress.state());
            row.setToolTipText(progressTooltip(progress));
        }
        // Progress tints describe unselected rows; selection must always take precedence.
        if (selected) row.setBackground(dark ? new Color(0x173D66) : new Color(0xD0E3FF));
        row.setOpaque(true);
        row.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, sep),
                BorderFactory.createEmptyBorder(6, roomy ? 10 : 8, 6, roomy ? 9 : 7)));
        Font base = UIManager.getFont("Label.font");
        int height = Math.max(roomy ? 54 : 44, row.getFontMetrics(base == null ? row.getFont() : base).getHeight() * 2 + (roomy ? 20 : 12));
        row.setMinimumSize(new java.awt.Dimension(0, height));
        row.setPreferredSize(new java.awt.Dimension(roomy ? FlowWorkspacePanel.SIDEBAR_WIDTH : 260, height));
        row.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, height));

        // ── Enable / disable checkbox ─────────────────────────────────────────
        JCheckBox enableBox = new JCheckBox();
        enableBox.setSelected(step.enabled());
        enableBox.setOpaque(false);
        enableBox.setFocusPainted(false);
        enableBox.setToolTipText(step.enabled() ? "Step enabled — click to disable" : "Step disabled — click to enable");
        enableBox.setEnabled(!locked);
        enableBox.addActionListener(e -> toggleStepEnabled(step, enableBox.isSelected()));

        // ── Method badge ──────────────────────────────────────────────────────
        StoredRequestTemplate tmpl = step.requestTemplate();
        String method = tmpl != null && tmpl.method() != null ? tmpl.method().toUpperCase() : "GET";
        String endpoint = tmpl == null ? "" : tmpl.scheme() + "://" + tmpl.host() + ":" + tmpl.port() + tmpl.pathAndQuery();
        String tooltip = step.name() + " · " + method + " " + endpoint
                + (step.sendModeOverride() == null ? "" : " · Send via " + RequestSendModeControl.label(step.sendModeOverride()))
                + (progress == null ? "" : " · " + progressTooltip(progress));
        row.setToolTipText(tooltip);
        JLabel badge = buildMethodBadge(method.length() > 10 ? method.substring(0, 9) + "…" : method, dark, base);
        if (roomy) {
            if (base != null) badge.setFont(base.deriveFont(Font.BOLD, base.getSize2D() - .5f));
            badge.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
            badge.setMaximumSize(badge.getPreferredSize());
            badge.setName("flowiseMethodBadge");
        }
        badge.setToolTipText(method + " " + endpoint);

        // ── Text block ────────────────────────────────────────────────────────
        Color nameFg = step.enabled()
                        ? (dark ? new Color(0xCDD5E0) : new Color(0x1E293B))
                        : (dark ? new Color(0x64748B) : new Color(0x8491A2));
        if (selected) nameFg = dark ? new Color(0xF1F7FF) : new Color(0x123B68);
        JLabel nameLabel = new JLabel(step.name());
        nameLabel.setForeground(nameFg);
        if (base != null) nameLabel.setFont(base.deriveFont(selected ? Font.BOLD : Font.PLAIN, base.getSize2D() + (roomy ? 1 : 0)));
        nameLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        nameLabel.setToolTipText(tooltip);
        nameLabels.put(step.id(), nameLabel);
        nameLabel.setMinimumSize(new java.awt.Dimension(0, nameLabel.getPreferredSize().height));
        JPanel textBlock = new JPanel(new BorderLayout(0, roomy ? 2 : 1));
        textBlock.setOpaque(false);
        textBlock.setMinimumSize(new java.awt.Dimension(0, 0));
        // Flowise rows also show the last stored response status when no run is in progress.
        int lastStatus = roomy && progress == null ? lastStatusCode(step.lastResponseRaw()) : 0;
        if (progress == null && lastStatus == 0) {
            textBlock.add(nameLabel, BorderLayout.NORTH);
        } else {
            JPanel title = new JPanel(new BorderLayout(6, 0));
            title.setOpaque(false);
            title.setMinimumSize(new java.awt.Dimension(0, nameLabel.getPreferredSize().height));
            title.add(nameLabel, BorderLayout.CENTER);
            JLabel status = buildHttpStatusBadge(progress != null ? progress
                    : new ManualRunProgress.Status(ManualRunProgress.State.COMPLETED, 0, lastStatus, ""), dark, base);
            if (progress == null) status.setToolTipText("Last stored response: HTTP " + lastStatus);
            title.add(status, BorderLayout.EAST);
            textBlock.add(title, BorderLayout.NORTH);
        }
        JPanel metadata = new JPanel(new BorderLayout(5, 0)); metadata.setOpaque(false);
        JPanel dotsLine = null;
        if (roomy) {
            // Line 2: method + host/path; line 3: rule counts and markers.
            JPanel endpointLine = new JPanel(new BorderLayout(5, 0)); endpointLine.setOpaque(false);
            endpointLine.setMinimumSize(new java.awt.Dimension(0, 0));
            JLabel endpointLabel = new JLabel(endpointSummary(tmpl));
            endpointLabel.setName("flowiseEndpoint");
            endpointLabel.setToolTipText(method + " " + endpoint);
            endpointLabel.setMinimumSize(new java.awt.Dimension(0, 0));
            endpointLabel.setForeground(selected ? (dark ? new Color(0xC2D9F5) : new Color(0x35557A))
                    : (dark ? new Color(0xA6B0BD) : new Color(0x5B6778)));
            if (base != null) endpointLabel.setFont(base.deriveFont(base.getSize2D() - 1f));
            endpointLine.add(badge, BorderLayout.WEST);
            endpointLine.add(endpointLabel, BorderLayout.CENTER);
            textBlock.add(endpointLine, BorderLayout.CENTER);

            JPanel badges = new JPanel(); badges.setOpaque(false); badges.setLayout(new BoxLayout(badges, BoxLayout.X_AXIS));
            if (!step.extractRules().isEmpty()) addBadge(badges, buildRuleBadge("E", "Extract", step.extractRules().size(), dark, base));
            if (!step.injectRules().isEmpty()) addBadge(badges, buildRuleBadge("I", "Inject", step.injectRules().size(), dark, base));
            if (!step.conditionActionRules().isEmpty()) addBadge(badges, buildRuleBadge("C", "Conditions/actions", step.conditionActionRules().size(), dark, base));
            String sendMarker = RequestSendModeControl.marker(step.sendModeOverride());
            if (sendMarker != null) addBadge(badges, buildMarkerBadge(sendMarker,
                    "Send via " + RequestSendModeControl.label(step.sendModeOverride()) + " (overrides Project settings; right-click to change)", dark, base));
            if (step.triggerRule().enabled()) addBadge(badges, buildMarkerBadge("Trigger", "Auto trigger rule enabled", dark, base));
            FlowDefinition active = controller.activeFlow();
            if (step.includeInAggregation() && active != null && active.aggregation().enabled())
                addBadge(badges, buildMarkerBadge("Agg", "Included in the flow's response aggregation", dark, base));
            // Reserve one badge height so every row has the same size with or without badges.
            badges.add(Box.createVerticalStrut(buildMarkerBadge("E", "", dark, base).getPreferredSize().height));
            metadata.add(badges, BorderLayout.CENTER);
        } else {
            metadata.add(badge, BorderLayout.WEST);
            List<String> rules = new ArrayList<>();
            if (!step.extractRules().isEmpty()) rules.add("E" + step.extractRules().size());
            if (!step.injectRules().isEmpty()) rules.add("I" + step.injectRules().size());
            if (!step.conditionActionRules().isEmpty()) rules.add("C" + step.conditionActionRules().size());
            JLabel counts = new JLabel(String.join(" · ", rules));
            counts.setForeground(selected
                    ? (dark ? new Color(0xC2D9F5) : new Color(0x35557A))
                    : (dark ? new Color(0xA6B0BD) : new Color(0x697586)));
            if (base != null) counts.setFont(base.deriveFont(base.getSize2D() - 1f));
            counts.setToolTipText("Extract: " + step.extractRules().size() + " · Inject: " + step.injectRules().size() + " · Conditions/actions: " + step.conditionActionRules().size());
            metadata.add(counts, BorderLayout.CENTER);
        }
        if (progress != null) {
            JLabel state = new JLabel(progress.state().label() + (progress.attempt() > 1 ? " #" + progress.attempt() : ""));
            state.setForeground(switch (progress.state()) {
                case RUNNING -> dark ? new Color(0xF5CE68) : selected ? new Color(0x7A5400) : new Color(0x8A6100);
                case COMPLETED -> dark ? new Color(0x7BE0A6) : new Color(0x13733A);
                case FAILED -> dark ? new Color(0xFFADB6) : new Color(0xB32639);
                default -> selected ? (dark ? new Color(0xC2D9F5) : new Color(0x35557A))
                        : (dark ? new Color(0xA6B0BD) : new Color(0x697586));
            });
            if (base != null) state.setFont(base.deriveFont(base.getSize2D() - 1f));
            state.setToolTipText(progressTooltip(progress));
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

        // ── Remove button ─────────────────────────────────────────────────────
        // Exclude the remove control from the row's selection/drag listener.
        JLabel removeBtn = new JLabel("×");
        Color removeFg = selected ? (dark ? new Color(0xB5CAE3) : new Color(0x4F6E93))
                : (dark ? new Color(0x4A5568) : new Color(0xCBD5E1));
        removeBtn.setForeground(removeFg);
        removeBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        removeBtn.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 0));
        removeBtn.setToolTipText("Remove this step");
        if (base != null) removeBtn.setFont(base.deriveFont(base.getSize2D() + 2f));
        removeBtn.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && !locked) removeStep(step);
            }
            @Override public void mouseEntered(MouseEvent e) { removeBtn.setForeground(new Color(0xEF4444)); }
            @Override public void mouseExited(MouseEvent e)  {
                removeBtn.setForeground(removeFg);
            }
        });

        // Right side: remove button; metadata stays under the request name.
        JPanel eastPanel = new JPanel();
        eastPanel.setLayout(new BoxLayout(eastPanel, BoxLayout.X_AXIS));
        eastPanel.setOpaque(false);
        eastPanel.setAlignmentY(Component.CENTER_ALIGNMENT);
        eastPanel.add(removeBtn);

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

        row.add(leftPanel,  BorderLayout.WEST);
        row.add(textBlock,  BorderLayout.CENTER);
        row.add(eastPanel,  BorderLayout.EAST);

        // ── Interaction: click to select + drag to reorder + right-click menu ─
        // enableBox and removeBtn are excluded: each handles its own events via its own listener.
        JPopupMenu contextMenu = buildRowContextMenu(step);
        Set<Component> excluded = new java.util.HashSet<>(Set.of(enableBox, removeBtn));
        if (breakpoint != null) excluded.add(breakpoint);
        attachRowListeners(row, step, index, contextMenu, excluded);
        if (roomy) {
            int nameHeight = nameLabel.getPreferredSize().height;
            if (base != null) nameHeight = Math.max(row.getFontMetrics(base.deriveFont(Font.BOLD, base.getSize2D() + 1)).getHeight(),
                    row.getFontMetrics(base.deriveFont(Font.PLAIN, base.getSize2D() + 1)).getHeight());
            int belowName = textBlock.getPreferredSize().height
                    - ((BorderLayout) textBlock.getLayout()).getLayoutComponent(BorderLayout.NORTH).getPreferredSize().height;
            int fitHeight = Math.max(height, nameHeight + belowName + row.getInsets().top + row.getInsets().bottom);
            row.setMinimumSize(new java.awt.Dimension(0, fitHeight));
            row.setPreferredSize(new java.awt.Dimension(FlowWorkspacePanel.SIDEBAR_WIDTH, fitHeight));
            row.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, fitHeight));
        }
        return row;
    }

    private JButton breakpointButton(FlowStep step) {
        boolean active = isBreakpoint.test(step.id());
        Color on = UiTheme.pick(new Color(0xDC2626), new Color(0xF87171));
        Color off = UiTheme.pick(new Color(0x94A3B8), new Color(0x64748B));
        JButton button = new JButton() {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int size = 7, x = (getWidth() - size) / 2, y = (getHeight() - size) / 2;
                g.setColor(active ? on : off);
                if (active) g.fillOval(x, y, size, size); else g.drawOval(x, y, size, size);
                if (isFocusOwner()) g.drawRect(1, 1, getWidth() - 3, getHeight() - 3);
                g.dispose();
            }
        };
        button.setName("stepBreakpointGutter");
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
        renderedSteps = null;
        refresh();
    }

    private void clearBreakpoints() {
        FlowDefinition active = controller.activeFlow();
        if (active != null) active.steps().stream().map(FlowStep::id).filter(isBreakpoint).toList().forEach(breakpointToggle);
        renderedSteps = null;
        refresh();
    }

    /**
     * One pill per lane: lane-colour dot, actor name and the HTTP status, or ✗ / … / — without one. The focused (viewed)
     * actor's pill is tinted and outlined thicker. Pills wrap onto a second line when there are more than 3 actors; when
     * they still do not fit, names are dropped, then trailing pills fold into a "+N" pill. Tooltip = the pill under the mouse.
     */
    static JComponent lanePills(List<ManualRunProgress.Status> statuses, List<Color> colors, List<String> names, int focus, boolean dark, Font base) {
        Font font = base == null ? new Font(Font.DIALOG, Font.BOLD, 11) : base.deriveFont(Font.BOLD, base.getSize2D() - 1.5f);
        int lines = statuses.size() > 3 ? 2 : 1;
        JComponent pills = new JComponent() {
            private static final int GAP = 4, VGAP = 2, DOT = 8, PAD = 5;
            String fullName(int i) { return i < names.size() ? names.get(i) : "Actor " + (i + 1); }
            String name(int i) { String n = fullName(i); return n.length() > 10 ? n.substring(0, 9) + "…" : n; }
            int lineHeight(FontMetrics fm) { return fm.getHeight() + 2; }
            int width(FontMetrics fm, int i, boolean named) {
                return PAD + DOT + 3 + (named ? fm.stringWidth(name(i) + " ") : 0) + fm.stringWidth(pillText(statuses.get(i))) + PAD;
            }
            int plusWidth(FontMetrics fm, int hidden) { return PAD + fm.stringWidth("+" + hidden) + PAD; }
            /** Pill boxes (null = folded into "+N"; the extra last entry is the "+N" box or null) and whether names fit. */
            record Layout(List<Rectangle> boxes, boolean named) { }
            Layout layout(FontMetrics fm) {
                List<Rectangle> named = place(fm, true, 0);
                if (named.getLast() == null) return new Layout(named, true);
                List<Rectangle> compact = place(fm, false, 0);
                return new Layout(compact.getLast() == null ? compact : place(fm, false, plusWidth(fm, statuses.size()) + GAP), false);
            }
            List<Rectangle> place(FontMetrics fm, boolean named, int reserve) {
                List<Rectangle> out = new ArrayList<>(); int x = 0, line = 0, h = lineHeight(fm), hidden = 0;
                for (int i = 0; i < statuses.size(); i++) {
                    int w = width(fm, i, named), limit = getWidth() - (line == lines - 1 ? reserve : 0);
                    if (hidden == 0 && x > 0 && x + w > limit && line < lines - 1) { line++; x = 0; limit = getWidth() - (line == lines - 1 ? reserve : 0); }
                    if (hidden > 0 || x + w > limit) { hidden++; out.add(null); continue; }
                    out.add(new Rectangle(x, line * (h + VGAP), w, h)); x += w + GAP;
                }
                out.add(hidden == 0 ? null : new Rectangle(x, line * (h + VGAP), plusWidth(fm, hidden), h));
                return out;
            }
            @Override public Dimension getPreferredSize() {
                FontMetrics fm = getFontMetrics(font); int widest = 0;
                for (int i = 0; i < statuses.size(); i++) widest = Math.max(widest, width(fm, i, false));
                return new Dimension(widest, lines * lineHeight(fm) + (lines - 1) * VGAP);
            }
            @Override public String getToolTipText(MouseEvent e) {
                var boxes = layout(getFontMetrics(font)).boxes();
                for (int i = 0; i < statuses.size(); i++)
                    if (boxes.get(i) != null && boxes.get(i).contains(e.getPoint())) return fullName(i) + ": " + progressTooltip(statuses.get(i));
                var plus = boxes.getLast();
                if (plus != null && plus.contains(e.getPoint())) {
                    List<String> tips = new ArrayList<>();
                    for (int i = 0; i < statuses.size(); i++) if (boxes.get(i) == null) tips.add(fullName(i) + ": " + progressTooltip(statuses.get(i)));
                    return String.join(" | ", tips);
                }
                return getToolTipText();
            }
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setFont(font); FontMetrics fm = g2.getFontMetrics();
                var layout = layout(fm); var boxes = layout.boxes(); boolean named = layout.named();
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
                    if (named) { g2.setColor(ink); g2.drawString(name(i) + " ", tx, ty); tx += fm.stringWidth(name(i) + " "); }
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
        pills.setToolTipText(String.join(" | ", tips));
        return pills;
    }

    static String pillText(ManualRunProgress.Status status) {
        if (status.statusCode() > 0 && status.state() != ManualRunProgress.State.RUNNING) return Integer.toString(status.statusCode());
        return switch (status.state()) {
            case FAILED -> "✗";
            case RUNNING -> "…";
            case STOPPED -> "■";
            default -> "—";
        };
    }

    private static Color pillColor(ManualRunProgress.Status status, boolean dark) {
        int group = status.statusCode() / 100;
        if (status.state() == ManualRunProgress.State.FAILED) return dark ? new Color(0xFFADB6) : new Color(0xB32639);
        if (status.state() == ManualRunProgress.State.RUNNING) return dark ? new Color(0xF5CE68) : new Color(0x8A6100);
        if (status.state() != ManualRunProgress.State.COMPLETED) return dark ? new Color(0x8A94A3) : new Color(0x8A94A3);
        return group == 2 ? (dark ? new Color(0x7BE0A6) : new Color(0x13733A))
                : group == 3 ? (dark ? new Color(0xF5CE68) : new Color(0x8A6100))
                : group >= 4 ? (dark ? new Color(0xFFADB6) : new Color(0xB32639)) : (dark ? new Color(0xE1E8F0) : new Color(0x34435B));
    }

    private static String progressTooltip(ManualRunProgress.Status status) {
        return status.state().label() + (status.attempt() == 0 ? "" : " · attempt " + status.attempt())
                + (status.statusCode() == 0 ? "" : " · HTTP " + status.statusCode())
                + (status.detail() == null || status.detail().isBlank() ? "" : " · " + status.detail());
    }

    private static JLabel buildHttpStatusBadge(ManualRunProgress.Status status, boolean dark, Font base) {
        boolean finished = status.state() == ManualRunProgress.State.COMPLETED
                || status.state() == ManualRunProgress.State.FAILED || status.state() == ManualRunProgress.State.STOPPED;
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
        int group = status.statusCode() / 100;
        badge.setForeground(group == 2 ? (dark ? new Color(0x7BE0A6) : new Color(0x13733A))
                : group == 3 ? (dark ? new Color(0xF5CE68) : new Color(0x8A6100))
                : group >= 4 ? (dark ? new Color(0xFFADB6) : new Color(0xB32639))
                : dark ? new Color(0xE1E8F0) : new Color(0x34435B));
        badge.setBackground(group == 2 ? (dark ? new Color(0x103321) : new Color(0xEAF8EE))
                : group == 3 ? (dark ? new Color(0x3F340F) : new Color(0xFFF5CC))
                : group >= 4 ? (dark ? new Color(0x3D2028) : new Color(0xFDEDEF))
                : dark ? new Color(0x2B3648) : new Color(0xEDF0F4));
        if (base != null) badge.setFont(base.deriveFont(Font.BOLD, base.getSize2D() - 1f));
        badge.setBorder(BorderFactory.createEmptyBorder(0, 5, 0, 5));
        // Reserve the same width before/after execution; response changes must not resize the sidebar.
        badge.setPreferredSize(new java.awt.Dimension(badge.getFontMetrics(badge.getFont()).stringWidth("999") + 10,
                badge.getFontMetrics(badge.getFont()).getHeight()));
        badge.setToolTipText(status.statusCode() > 0 ? progressTooltip(status)
                : finished ? "No HTTP response · " + progressTooltip(status) : progressTooltip(status));
        return badge;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Step mutations
    // ─────────────────────────────────────────────────────────────────────────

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

    private void attachRowListeners(JPanel row, FlowStep step, int rowIndex,
                                    JPopupMenu contextMenu, Set<Component> excluded) {
        MouseAdapter ma = new MouseAdapter() {
            private boolean dragging = false;

            private void showPopup(MouseEvent event) {
                Point location = SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), listContainer);
                dragging = false;
                draggedStepId = null;
                dropTargetIndex = -1;
                dropIndicatorY = -1;
                controller.setSelectedStep(step);
                if (locked) return;
                // Selection can replace the clicked row; anchor the menu to the stable container.
                contextMenu.show(listContainer, location.x, location.y);
            }

            @Override public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showPopup(e);
                    return;
                }
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                listContainer.requestFocusInWindow(); // rule copy/paste keys work while the list has focus
                dragging = false;
                // Do NOT select or refresh here — that would destroy this row panel
                // mid-operation and break coordinate conversion during drag.
            }

            @Override public void mouseDragged(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e) || locked) return;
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
        // events (enableBox via ActionListener, removeBtn via its own MouseListener).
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

    private JPopupMenu buildRowContextMenu(FlowStep step) {
        List<MenuGroup.Entry> entries = new ArrayList<>();
        if (addAction != null) entries.add(entry(MenuGroup.CREATE, addLabel, null, addAction));
        JMenuItem duplicateItem = entry(MenuGroup.CREATE, "Duplicate", null, () -> duplicateStep(step)).item();
        duplicateItem.setToolTipText("Adds a copy below this step; it starts disabled only when this step has an enabled auto-trigger");
        entries.add(new MenuGroup.Entry(MenuGroup.CREATE, duplicateItem));
        entries.add(entry(MenuGroup.EDIT, "Rename…", null, () -> SwingUtilities.invokeLater(() -> renameStep(step))));
        entries.add(entry(MenuGroup.EDIT, step.enabled() ? "Disable" : "Enable", null, () -> toggleStepEnabled(step, !step.enabled())));
        entries.add(new MenuGroup.Entry(MenuGroup.EDIT, RequestSendModeControl.menu(controller, step)));
        entries.add(entry(MenuGroup.CLIPBOARD, "Copy all rules of step", RuleSummaryPanel.COPY_RULES_KEY, () -> copyStepRules(latest(step))));
        entries.add(entry(MenuGroup.CLIPBOARD, "Paste rules", RuleSummaryPanel.PASTE_RULES_KEY, () -> pasteStepRules(step.id())));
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
        entries.add(entry(MenuGroup.DELETE, "Delete…", null, () -> removeStep(step)));
        return MenuGroup.popup(entries);
    }

    private static MenuGroup.Entry entry(MenuGroup group, String label, javax.swing.KeyStroke key, Runnable action) {
        JMenuItem item = new JMenuItem(label);
        if (key != null) item.setAccelerator(key); // display only; the binding lives on this panel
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
        bindKey(RuleSummaryPanel.COPY_RULES_KEY, "corestra.steps.copyRules", () -> copyStepRules(controller.selectedStep()));
        bindKey(RuleSummaryPanel.PASTE_RULES_KEY, "corestra.steps.pasteRules", () -> {
            FlowStep step = controller.selectedStep();
            if (step != null) pasteStepRules(step.id());
        });
    }

    private void bindKey(javax.swing.KeyStroke key, String name, Runnable action) {
        // Ancestor-of-focused, never global: Burp editors elsewhere keep Ctrl+V.
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(key, name);
        getActionMap().put(name, new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) { action.run(); }
        });
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Badge / pill builders
    // ─────────────────────────────────────────────────────────────────────────

    private static JLabel buildMethodBadge(String method, boolean dark, Font base) {
        Color bg = dark ? methodBgDark(method) : methodBgLight(method);
        Color fg = dark ? methodFgDark(method) : methodFgLight(method);

        JLabel badge = new JLabel(method) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(getBackground());
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 6, 6);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        badge.setOpaque(false);
        badge.setBackground(bg);
        badge.setForeground(fg);
        badge.setBorder(BorderFactory.createEmptyBorder(1, 5, 1, 5));
        badge.setHorizontalAlignment(JLabel.CENTER);
        badge.setAlignmentY(Component.CENTER_ALIGNMENT);
        if (base != null) badge.setFont(base.deriveFont(Font.BOLD, base.getSize2D() - 1.5f));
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

    private static JLabel buildMarkerBadge(String text, String tooltip, boolean dark, Font base) {
        JLabel label = buildRuleBadge("M", tooltip, 0, dark, base);
        label.setText(text); label.setToolTipText(tooltip); label.setName("flowiseMarkerBadge");
        label.setMaximumSize(label.getPreferredSize());
        return label;
    }

    private static JLabel buildRuleBadge(String shortName, String name, int count, boolean dark, Font base) {
        Color background = switch (shortName) {
            case "E" -> dark ? new Color(0x16382B) : new Color(0xE4F3EB);
            case "I" -> dark ? new Color(0x3C321B) : new Color(0xFBF0D6);
            default -> dark ? new Color(0x292A48) : new Color(0xECEBFA);
        };
        Color foreground = switch (shortName) {
            case "E" -> dark ? new Color(0x8CD3AD) : new Color(0x276344);
            case "I" -> dark ? new Color(0xE6C576) : new Color(0x806218);
            default -> dark ? new Color(0xB9B3EF) : new Color(0x5D5194);
        };
        JLabel label = new JLabel(shortName + " " + count) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D copy = (Graphics2D) g.create();
                copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                copy.setColor(getBackground()); copy.fillRoundRect(0, 0, getWidth(), getHeight(), 6, 6); copy.dispose();
                super.paintComponent(g);
            }
        };
        label.setName("flowiseRuleBadge"); label.setOpaque(false); label.setBackground(background); label.setForeground(foreground);
        label.setToolTipText(name + ": " + count); label.setBorder(BorderFactory.createEmptyBorder(1, 5, 1, 5));
        if (base != null) label.setFont(base.deriveFont(Font.BOLD, base.getSize2D() - 1.5f));
        label.setMaximumSize(label.getPreferredSize()); return label;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Step actions
    // ─────────────────────────────────────────────────────────────────────────

    private void removeStep(FlowStep step) {
        int choice = MessageDialogs.showConfirmDialog(
                this,
                "Remove step \"" + step.name() + "\"?",
                "Confirm Remove",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) return;

        FlowDefinition active = controller.activeFlow();
        if (active == null) return;
        List<FlowStep> updated = new ArrayList<>(active.steps());
        updated.removeIf(s -> s.id().equals(step.id()));
        AggregationPlan agg = active.aggregation();
        if (agg.enabled() && agg.finalStepId().equals(step.id()))
            agg = AggregationPlan.disabled();
        if (step.id().equals(selectedStepId)) {
            controller.setSelectedStep(null);
        }
        controller.updateFlow(new FlowDefinition(active.id(), active.name(),
                active.description(), active.enabled(), updated, active.rules(),
                agg, active.triggerConfig()));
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

    private FlowStep latest(FlowStep step) {
        FlowDefinition active = controller.activeFlow();
        int index = active == null ? -1 : indexOf(active, step.id());
        return index < 0 ? step : active.steps().get(index);
    }

    /**
     * Opt-in "Add request"-style action: shown first in every row menu and on a right-click in the empty list area.
     * Off by default (Flowise keeps its own add control). Call on the EDT.
     */
    public void setAddAction(String label, Runnable action) {
        addLabel = Objects.requireNonNull(label, "label"); addAction = Objects.requireNonNull(action, "action");
        renderedSteps = null; refresh();
    }
    private String addLabel;
    private Runnable addAction;

    /**
     * Extra row-menu action in {@code group} (which sets its color and position); it receives the right-clicked request,
     * which is selected first. Call on the EDT.
     */
    public void addRowAction(String label, MenuGroup group, Consumer<FlowStep> action) {
        rowActions.add(new RowAction(Objects.requireNonNull(label, "label"), Objects.requireNonNull(group, "group"),
                Objects.requireNonNull(action, "action")));
        renderedSteps = null; refresh();
    }
    private record RowAction(String label, MenuGroup group, Consumer<FlowStep> action) { }
    private final List<RowAction> rowActions = new ArrayList<>();

    /** Menu for a right-click below the rows; empty unless {@link #setAddAction} was called. */
    JPopupMenu emptyAreaMenu() {
        return MenuGroup.popup(addAction == null ? List.of() : List.of(entry(MenuGroup.CREATE, addLabel, null, addAction)));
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
                s.includeInAggregation(), s.conditionActionRules(), s.sendModeOverride(), s.manualInjectRulesEnabled());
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
        int choice = MessageDialogs.showConfirmDialog(
                this,
                confirmationText("Create a disabled Access Template from this step?", active, step),
                "Convert to Access Template",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE);
        if (choice != JOptionPane.OK_OPTION) {
            return;
        }
        try {
            AccessRequestTemplate template =
                    accessController.createTemplateFromFlowStep(active, step, OperationMetadata.unknown());
            MessageDialogs.showMessageDialog(
                    this,
                    "Created disabled Access Template:\n" + template.name(),
                    "Access Template Created",
                    JOptionPane.INFORMATION_MESSAGE);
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
        if (accessController.authProfiles().isEmpty()) {
            MessageDialogs.showMessageDialog(this,
                    "Create at least one auth profile before adding a matrix target.",
                    "Add Matrix Target",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        MatrixTargetPanel form = new MatrixTargetPanel(accessController);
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
            MessageDialogs.showMessageDialog(
                    this,
                    "Created disabled matrix row:\n" + row.name(),
                    "Matrix Target Created",
                    JOptionPane.INFORMATION_MESSAGE);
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
        private final JComboBox<ExpectedResult> expected = new JComboBox<>(ExpectedResult.values());

        private MatrixTargetPanel(AccessUiController controller) {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            for (AuthProfile profile : controller.authProfiles()) {
                auth.addItem(new ComboItem(profile.id(), profile.name()));
            }
            data.addItem(new ComboItem("", ""));
            for (DataProfile profile : controller.dataProfiles()) {
                data.addItem(new ComboItem(profile.id(), profile.name()));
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
    // Modern muted method colour tables
    // ─────────────────────────────────────────────────────────────────────────

    private static Color methodBgLight(String m) { return switch (m) {
        case "GET"     -> new Color(0xD1FAE5);
        case "POST"    -> new Color(0xFEF3C7);
        case "PUT"     -> new Color(0xDBEAFE);
        case "PATCH"   -> new Color(0xEDE9FE);
        case "DELETE"  -> new Color(0xFEE2E2);
        case "HEAD"    -> new Color(0xE0F2FE);
        case "OPTIONS" -> new Color(0xD1FAE5);
        default        -> new Color(0xF1F5F9);
    };}
    private static Color methodFgLight(String m) { return switch (m) {
        case "GET"     -> new Color(0x065F46);
        case "POST"    -> new Color(0x92400E);
        case "PUT"     -> new Color(0x1E40AF);
        case "PATCH"   -> new Color(0x5B21B6);
        case "DELETE"  -> new Color(0x991B1B);
        case "HEAD"    -> new Color(0x075985);
        case "OPTIONS" -> new Color(0x065F46);
        default        -> new Color(0x475569);
    };}
    private static Color methodBgDark(String m) { return switch (m) {
        case "GET"     -> new Color(0x064E3B);
        case "POST"    -> new Color(0x78350F);
        case "PUT"     -> new Color(0x1E3A5F);
        case "PATCH"   -> new Color(0x4C1D95);
        case "DELETE"  -> new Color(0x7F1D1D);
        case "HEAD"    -> new Color(0x0C4A6E);
        case "OPTIONS" -> new Color(0x064E3B);
        default        -> new Color(0x1E293B);
    };}
    private static Color methodFgDark(String m) { return switch (m) {
        case "GET"     -> new Color(0x6EE7B7);
        case "POST"    -> new Color(0xFBBF24);
        case "PUT"     -> new Color(0x93C5FD);
        case "PATCH"   -> new Color(0xDDD6FE);
        case "DELETE"  -> new Color(0xFCA5A5);
        case "HEAD"    -> new Color(0x7DD3FC);
        case "OPTIONS" -> new Color(0xA7F3D0);
        default        -> new Color(0x94A3B8);
    };}
}
