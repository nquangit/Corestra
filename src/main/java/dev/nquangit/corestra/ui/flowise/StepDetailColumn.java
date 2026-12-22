package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.Tooltips;
import burp.api.montoya.MontoyaApi;
import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;
import dev.nquangit.corestra.ui.ThemeCoordinator;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.CollapsibleTabs;
import dev.nquangit.corestra.ui.component.HotkeyBinder;
import dev.nquangit.corestra.ui.component.IconButton;
import dev.nquangit.corestra.ui.component.MenuGroup;
import dev.nquangit.corestra.ui.component.PopOutWindow;
import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.UiPalette;
import dev.nquangit.corestra.ui.component.UiPolish;
import dev.nquangit.corestra.ui.component.UnsavedChanges;
import dev.nquangit.corestra.ui.component.ViewRail;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Left column shared by Flowise and Manual Testing: the steps over the detail tabs in a {@link CollapsibleTabs} split
 * (steps ~45%). Maximizing the tabs hides the steps behind a one-line "Step n/N · name ▾" selector with ◀ ▶; collapsing
 * them (Ctrl+Alt+D) gives the steps the column. The ⧉ strip button moves the tabs themselves (never a copy) into one
 * {@link PopOutWindow} per column; the column then shows the steps over a "Bring back · Focus" bar.
 */
public final class StepDetailColumn extends JPanel {

    /** Per-flow view of the detail tabs. */
    public record ViewState(int detailTab, int detailDivider, CollapsibleTabs.Mode detailMode) {
        public ViewState {
            if (detailMode == null) detailMode = CollapsibleTabs.Mode.NORMAL;
        }
    }

    private static final String TOGGLE_DETAILS = "corestra.stepDetail.toggleDetails";
    private static final String POP_OUT_TIP = "Pop out details to a separate window";
    private final FlowWorkspaceController controller;
    private final Component steps;
    private final JTabbedPane tabs;
    private final CollapsibleTabs split;
    private final String name;
    private final String titleArea;
    private final Supplier<PopOutWindow> windows;
    private final IconButton popOutButton = new IconButton(IconButton.Glyph.POP_OUT, POP_OUT_TIP, null, this::togglePopOut);
    private PopOutWindow popOut; // created on first use; disposed when this column leaves the UI or on unload
    private JPanel poppedColumn; // steps + "Details are in a separate window" bar, while popped out
    private ViewRail rail; // its views of the selected step join the tabs while they are popped out
    private List<String> railViews = List.of();
    private JComponent hotkeyScope; // the panel whose hotkeys (Ctrl+S, Ctrl+Alt+D, …) also work inside the detail window
    private final JPanel stepSelector = new JPanel(new BorderLayout(2, 0));
    private final StyledButton stepPicker = StyledButton.ghost("");
    private final StyledButton previous = StyledButton.icon("◀", "Previous step");
    private final StyledButton next = StyledButton.icon("▶", "Next step");

    /**
     * @param name      component-name prefix ("flow" → flowLeftColumn, flowStepDetailSplit, flowStepSelector, …)
     * @param titleArea shown in the window title after "Corestra · " (null = none)
     * @param windows   creates the detail window on first pop-out
     */
    public StepDetailColumn(String name, FlowWorkspaceController controller, Component steps, JTabbedPane tabs,
            String titleArea, Supplier<PopOutWindow> windows) {
        super(new BorderLayout());
        this.name = Objects.requireNonNull(name);
        this.controller = Objects.requireNonNull(controller);
        this.steps = Objects.requireNonNull(steps);
        this.tabs = Objects.requireNonNull(tabs);
        this.titleArea = titleArea;
        this.windows = Objects.requireNonNull(windows);
        split = new CollapsibleTabs(steps, tabs);
        split.setName(name + "StepDetailSplit");
        split.setResizeWeight(0.45);
        split.setDividerSize(7);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.addComponentListener(new ComponentAdapter() {
            private boolean positioned;

            @Override public void componentResized(ComponentEvent event) {
                if (!positioned && split.getHeight() > 0) {
                    if (split.mode() == CollapsibleTabs.Mode.NORMAL) split.setDividerLocation(defaultDetailDividerLocation(split.getHeight()));
                    positioned = true;
                }
            }
        });
        split.addPropertyChangeListener(CollapsibleTabs.MODE_PROPERTY, event -> updateStepSelector());
        split.addStripButton(popOutButton);
        setName(name + "LeftColumn");
        add(buildStepSelector(), BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        controller.addFlowChangeListener(this::updateStepSelector);
        controller.addFlowChangeListener(this::updatePopOutTitle);
        updateStepSelector();
    }

    /** A JFrame detail window next to Burp, themed like Burp, bounds kept in preference {@code boundsKey}. */
    public static PopOutWindow window(MontoyaApi api, String boundsKey) {
        var prefs = api.persistence().preferences();
        return PopOutWindow.frame(api.userInterface().swingUtils().suiteFrame(), root -> {
            ThemeCoordinator.applyTheme(root, api); // Burp re-themes this tree on theme changes
            UiPolish.apply(root);
        }, boundsKey, prefs::getString, prefs::setString);
    }

    public CollapsibleTabs split() {
        return split;
    }

    /** Binds {@link HotkeyAction#TOGGLE_DETAILS} in {@code scope}: collapses the tabs, or focuses the detail window. */
    public void bindToggleKey(JComponent scope) {
        hotkeyScope = scope;
        scope.getActionMap().put(TOGGLE_DETAILS, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) {
                if (!isPoppedOut()) split.toggleCollapsed();
                else if (event.getSource() instanceof Component source && inDetailWindow(source)) popOut.close(); // pressed in the window: dock
                else popOut.focus();
            }
        });
        HotkeyBinder.bind(scope, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, HotkeyAction.TOGGLE_DETAILS, TOGGLE_DETAILS);
    }

    /** Views of {@code rail} about the selected step: tabs of the detail window while it is open, rail views otherwise. */
    public void setRailViews(ViewRail rail, String... names) {
        this.rail = Objects.requireNonNull(rail, "rail");
        railViews = List.of(names);
    }

    private void borrowRailViews() {
        for (String view : railViews) {
            JComponent content = rail.lend(view, () -> {
                int index = tabs.indexOfTab(rail.label(view));
                if (index >= 0) showDetailTab(index);
            });
            if (content != null) tabs.addTab(rail.label(view), content);
        }
    }

    /** Back to the rail; an unsaved edit opens in its drawer, so it is not forgotten behind an icon. */
    private void returnRailViews() {
        for (String view : railViews.reversed()) {
            int index = tabs.indexOfTab(rail.label(view));
            if (index < 0) continue;
            Component content = tabs.getComponentAt(index);
            tabs.removeTabAt(index);
            rail.giveBack(view);
            if (content instanceof UnsavedChanges changes && changes.hasUnsavedChanges() && isShowing()) rail.show(view);
        }
    }

    /** Leaving the UI for good (not a re-add, which happens at once) closes the detail window. */
    @Override public void removeNotify() {
        super.removeNotify();
        SwingUtilities.invokeLater(() -> { if (!isDisplayable()) dispose(); });
    }

    /** Docks the tabs and disposes the detail window (if any). */
    public void dispose() {
        if (popOut != null) {
            popOut.dispose();
            popOut = null;
        }
    }

    public boolean isPoppedOut() {
        return popOut != null && popOut.isOpen();
    }

    private void togglePopOut() {
        if (isPoppedOut()) popOut.close(); else popOut();
    }

    /** Moves the detail tabs (not a copy) into the detail window; already out = brings that window to front. */
    public void popOut() {
        if (isPoppedOut()) {
            popOut.focus();
            return;
        }
        if (popOut == null) popOut = windows.get();
        borrowRailViews();
        Component detail = split.getBottomComponent(); // the tabs with their strip buttons
        JPanel content = new JPanel(new BorderLayout());
        content.setName(name + "PoppedDetail");
        content.add(detail, BorderLayout.CENTER);
        inheritHotkeys(content);
        poppedColumn = new JPanel(new BorderLayout());
        poppedColumn.add(steps, BorderLayout.CENTER);
        poppedColumn.add(poppedBar(), BorderLayout.SOUTH);
        remove(split);
        add(poppedColumn, BorderLayout.CENTER);
        revalidate();
        repaint();
        split.setSplitButtonsVisible(false);
        popOutButton.setGlyph(IconButton.Glyph.DOCK, "Bring details back (Esc in the window)");
        updatePopOutTitle();
        popOut.open(content, () -> dock(detail));
        updateStepSelector();
    }

    /**
     * The window is outside the panel, so its key bindings never see focus there: the window's content looks them up in
     * the panel's maps (parents, so hotkey changes and later bindings apply too).
     */
    void inheritHotkeys(JComponent content) {
        if (hotkeyScope == null) return;
        content.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .setParent(hotkeyScope.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT));
        content.getActionMap().setParent(hotkeyScope.getActionMap());
    }

    private boolean inDetailWindow(Component source) {
        java.awt.Window window = SwingUtilities.getWindowAncestor(source);
        return window != null && window != SwingUtilities.getWindowAncestor(this);
    }

    /** Puts the tabs back, keeping the split's divider and mode (also if changed meanwhile). */
    private void dock(Component detail) {
        int divider = split.normalDividerLocation();
        CollapsibleTabs.Mode mode = split.mode();
        returnRailViews();
        remove(poppedColumn);
        poppedColumn = null;
        split.setTopComponent(steps);
        split.setBottomComponent(detail);
        add(split, BorderLayout.CENTER);
        split.setSplitButtonsVisible(true);
        popOutButton.setGlyph(IconButton.Glyph.POP_OUT, POP_OUT_TIP);
        revalidate();
        repaint();
        SwingUtilities.invokeLater(() -> { // after the split has its size again
            if (divider > 0) split.setDividerLocation(divider);
            split.setMode(mode);
            updateStepSelector();
        });
    }

    private JPanel poppedBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        bar.setName(name + "DetailsPoppedOut");
        bar.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, UiPalette.hairline()));
        JLabel text = new JLabel("Details are in a separate window ·");
        dev.nquangit.corestra.ui.component.ThemeChanges.foreground(text, () -> UiPalette.muted());
        StyledButton back = StyledButton.ghost("Bring back");
        back.addActionListener(event -> { if (popOut != null) popOut.close(); });
        StyledButton focus = StyledButton.ghost("Focus");
        focus.addActionListener(event -> { if (popOut != null) popOut.focus(); });
        bar.add(text);
        bar.add(back);
        bar.add(focus);
        return bar;
    }

    private void updatePopOutTitle() {
        if (popOut != null) popOut.setTitle(popOutTitle(titleArea, controller.activeFlow(), controller.selectedStep()));
    }

    /** "Corestra · [area · ]flow › Step n: step" for the detail window. */
    public static String popOutTitle(String area, FlowDefinition flow, FlowStep step) {
        String title = "Corestra · " + (area == null ? "" : area + " · ") + (flow == null ? "no flow" : flow.name());
        int index = flow == null || step == null ? -1 : indexOf(flow, step.id());
        return index < 0 ? title : title + " › Step " + (index + 1) + ": " + step.name();
    }

    public ViewState viewState() {
        return new ViewState(tabs.getSelectedIndex(), split.normalDividerLocation(), split.mode());
    }

    /** Restores {@code state}; null = first tab, default divider, normal mode. */
    public void restoreViewState(ViewState state) {
        tabs.setSelectedIndex(state == null || state.detailTab() < 0 || state.detailTab() >= tabs.getTabCount() ? 0 : state.detailTab());
        if (state != null) {
            split.setDividerLocation(state.detailDivider());
            split.setMode(state.detailMode());
        } else {
            split.setMode(CollapsibleTabs.Mode.NORMAL);
            if (split.getHeight() > 0) split.setDividerLocation(defaultDetailDividerLocation(split.getHeight()));
        }
        updateStepSelector();
    }

    /** The steps get ~45% of the height, the detail tabs the rest. */
    public static int defaultDetailDividerLocation(int availableHeight) {
        return Math.max(0, (int) Math.round(availableHeight * 0.45));
    }

    /** Selects detail tab {@code index}, un-collapsing the detail section (or focusing its window) when needed. */
    public void showDetailTab(int index) {
        tabs.setSelectedIndex(index);
        if (isPoppedOut()) popOut.focus();
        else if (split.mode() == CollapsibleTabs.Mode.COLLAPSED) split.setMode(CollapsibleTabs.Mode.NORMAL);
    }

    /** "◀ Step n/N · name ▾ ▶ ☰", shown only while the step list is hidden (detail tabs maximized). */
    private JPanel buildStepSelector() {
        stepSelector.setName(name + "StepSelector");
        stepSelector.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, UiPalette.hairline()),
                BorderFactory.createEmptyBorder(2, 4, 2, 4)));
        stepPicker.setName(name + "StepPicker");
        stepPicker.setHorizontalAlignment(SwingConstants.LEFT);
        stepPicker.setToolTipText("Pick another step");
        stepPicker.setMinimumSize(new Dimension(0, 0));
        stepPicker.addActionListener(event -> stepMenu().show(stepPicker, 0, stepPicker.getHeight()));
        previous.addActionListener(event -> moveSelection(-1));
        next.addActionListener(event -> moveSelection(1));
        StyledButton showList = StyledButton.icon("☰", "Show the step list");
        showList.addActionListener(event -> split.setMode(CollapsibleTabs.Mode.NORMAL));
        JPanel arrows = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        arrows.setOpaque(false);
        arrows.add(previous);
        arrows.add(next);
        arrows.add(showList);
        stepSelector.add(stepPicker, BorderLayout.CENTER);
        stepSelector.add(arrows, BorderLayout.EAST);
        stepSelector.setVisible(false);
        return stepSelector;
    }

    private void updateStepSelector() {
        boolean listHidden = !isPoppedOut() && split.mode() == CollapsibleTabs.Mode.MAXIMIZED;
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = controller.selectedStep();
        int index = flow == null || step == null ? -1 : indexOf(flow, step.id());
        int count = flow == null ? 0 : flow.steps().size();
        String text = controller.flowSettingsShown() ? "⚙ Flow settings"
                : index < 0 ? "No step selected" : "Step " + (index + 1) + "/" + count + " · " + step.name();
        stepPicker.setText(ChooserPopup.clip(text, 60) + "  ▾");
        stepPicker.setToolTipText(Tooltips.text(text.length() > 60 ? text : "Pick another step"));
        previous.setEnabled(index > 0);
        next.setEnabled(index >= 0 && index < count - 1);
        if (stepSelector.isVisible() != listHidden) {
            int divider = split.getDividerLocation();
            stepSelector.setVisible(listHidden);
            stepSelector.revalidate();
            if (split.mode() == CollapsibleTabs.Mode.NORMAL && split.getHeight() > 0) {
                validate(); // the split takes the selector's line first: its resize would shift the restored divider
                split.setDividerLocation(divider);
            }
        }
    }

    private void moveSelection(int delta) {
        FlowDefinition flow = controller.activeFlow();
        FlowStep step = controller.selectedStep();
        int index = flow == null || step == null ? -1 : indexOf(flow, step.id());
        int target = index + delta;
        if (index >= 0 && target >= 0 && target < flow.steps().size()) controller.setSelectedStep(flow.steps().get(target));
    }

    private javax.swing.JPopupMenu stepMenu() {
        List<MenuGroup.Entry> entries = new ArrayList<>();
        FlowDefinition flow = controller.activeFlow();
        if (flow != null) {
            JMenuItem settings = new JMenuItem("⚙ Flow settings");
            settings.addActionListener(event -> controller.showFlowSettings(true));
            entries.add(new MenuGroup.Entry(MenuGroup.EDIT, settings));
            for (int i = 0; i < flow.steps().size(); i++) {
                FlowStep step = flow.steps().get(i);
                JMenuItem item = new JMenuItem((i + 1) + ". " + ChooserPopup.clip(step.name(), 60));
                if (step.name().length() > 60) item.setToolTipText(Tooltips.text(step.name()));
                item.addActionListener(event -> controller.setSelectedStep(step));
                entries.add(new MenuGroup.Entry(MenuGroup.EDIT, item));
            }
        }
        return MenuGroup.popup(entries);
    }

    private static int indexOf(FlowDefinition flow, String stepId) {
        for (int i = 0; i < flow.steps().size(); i++) if (flow.steps().get(i).id().equals(stepId)) return i;
        return -1;
    }
}
