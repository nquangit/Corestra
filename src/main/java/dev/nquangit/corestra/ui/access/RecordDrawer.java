package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Component;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Save semantics shared by the Auth Provider and Auth Profile drawers: changes are saved when the drawer closes or on
 * the save hotkey; an invalid record keeps the drawer open (with a "Discard changes" choice) instead of a
 * message-box loop; a record changed or deleted elsewhere is asked about, never overwritten; while an
 * Access Testing plan runs the editor turns read-only (header pill) and nothing is saved.
 */
final class RecordDrawer {
    /** Saves the record; returns {@code null} on success or the reason it was not saved (no dialogs). */
    interface Saver {
        /**
         * @param anyway the user answered {@link RecordBase.ChangedElsewhere} with "save"
         * @throws RecordBase.ChangedElsewhere when the stored record changed under the edits or was deleted
         */
        String save(boolean anyway);
    }

    private final AccessUiController controller;
    private final BooleanSupplier dirty;
    private final Saver saver;
    private final Consumer<Boolean> lockedView;
    private final StatusPill statePill = new StatusPill("", UiPalette.Tone.MUTED);
    private final Timer lockTimer;
    private Component anchor;
    private List<? extends JComponent> targets = List.of();
    private Drawer.Handle handle;
    private boolean locked;
    private boolean outdatedShown;
    private RecordBase<?> base;
    private Runnable reopen;

    /**
     * @param dirty      {@code true} when the form differs from what is stored
     * @param lockedView called with {@code true}/{@code false} when the plan lock starts/ends (read-only view)
     */
    RecordDrawer(AccessUiController controller, BooleanSupplier dirty, Saver saver, Consumer<Boolean> lockedView) {
        this.controller = Objects.requireNonNull(controller, "controller");
        this.dirty = Objects.requireNonNull(dirty, "dirty");
        this.saver = Objects.requireNonNull(saver, "saver");
        this.lockedView = Objects.requireNonNull(lockedView, "lockedView");
        statePill.setVisible(false);
        lockTimer = new Timer(500, event -> {
            updateLock();
            showOutdated();
        });
        statePill.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent event) {
                if (outdatedShown) reloadIfChanged();
            }
        });
        // Runs only while the drawer is in the window: stops when it is set aside or removed on unload.
        statePill.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.DISPLAYABILITY_CHANGED) == 0) return;
            if (statePill.isDisplayable() && handle != null && handle.isOpen()) lockTimer.start();
            else lockTimer.stop();
        });
    }

    /**
     * The drawer says so when {@code base} is not what is stored any more. Without edits it calls {@code reopen} when the
     * user clicks that pill, saves, or brings the drawer back; never by itself, which would move the caret and the view.
     */
    RecordDrawer reloading(RecordBase<?> base, Runnable reopen) {
        this.base = base;
        this.reopen = reopen;
        return this;
    }

    /** Header pill showing "Locked" / "Not saved" states; add it to the drawer header. */
    StatusPill statePill() {
        return statePill;
    }

    /**
     * Opens {@code spec} (its save hotkey, close veto and closed callback are set here); {@code pages} are the section
     * components, whose cell edits are committed before saving.
     */
    Drawer.Handle open(Component anchor, Drawer.Spec spec, List<? extends JComponent> pages, Runnable onClosed) {
        this.anchor = anchor;
        this.targets = List.copyOf(pages);
        spec.dirty(dirty).onSave(() -> saveNow(anchor)).beforeHide(this::saveWhenHidden).onCloseRequest(this::mayClose).onClosed(() -> {
            lockTimer.stop();
            if (onClosed != null) onClosed.run();
        });
        handle = Drawer.open(anchor, spec);
        updateLock();
        spec.onStateChange(() -> SwingUtilities.invokeLater(this::reloadIfChanged));
        if (handle.isOpen()) lockTimer.start();
        return handle;
    }

    /** Footer line of a record drawer. */
    static String footer() {
        String key = dev.nquangit.corestra.actions.Hotkeys.combo(HotkeyAction.DRAWER_SAVE);
        return "Saved when closed" + (key.isEmpty() ? "" : " · " + key + " saves now") + " · Esc to close";
    }

    /** Saves without closing (hotkey); feedback by toast and the header pill. */
    boolean saveNow(Component feedbackAnchor) {
        boolean saved = saveNow(feedbackAnchor, false);
        if (saved) SwingUtilities.invokeLater(this::reloadIfChanged);
        return saved;
    }

    /** On screen without edits, but the record changed elsewhere: shows the stored values, or closes when it is gone. */
    private void reloadIfChanged() {
        if (base == null || !handle.isOpen() || targets.stream().noneMatch(Component::isShowing)
                || !base.changed() || dirty.getAsBoolean()) return;
        handle.dispose();
        if (base.deleted()) Toast.info(anchor, base.title() + " was deleted");
        else reopen.run();
    }

    /** The section on screen, to select it again after reopening. */
    static String shownSection(List<Drawer.Section> sections) {
        return sections.stream().filter(section -> section.component().isVisible()).map(Drawer.Section::name).findFirst().orElse("");
    }

    /** Saves pending changes before an action (Test login, Auth actions); silent when nothing changed. */
    boolean saveIfChanged(Component feedbackAnchor) {
        commitAll();
        return !dirty.getAsBoolean() || saveNow(feedbackAnchor, true);
    }

    /** Like {@link #saveNow(Component)}; {@code force} saves even an unchanged record (e.g. "Create"). */
    boolean saveNow(Component feedbackAnchor, boolean force) {
        commitAll();
        if (!force && !dirty.getAsBoolean()) {
            Toast.info(feedbackAnchor, "No changes to save");
            return true;
        }
        String error;
        try {
            error = locked ? AuthenticationPanel.LOCKED : saver.save(false);
        } catch (RecordBase.ChangedElsewhere changed) {
            error = ask(changed, changed.anyway, "Keep editing") == 0 ? saver.save(true) : changed.getMessage();
        }
        showError(error);
        if (error == null) Toast.success(feedbackAnchor, "Saved");
        else Toast.error(feedbackAnchor, "Not saved: " + error);
        return error == null;
    }

    /**
     * Hidden with changes (click outside, another tab or drawer): saves them when valid, so a run started elsewhere
     * uses what the drawer shows; an invalid record stays stashed with the "Not saved" reason in its header.
     */
    private void saveWhenHidden() {
        commitAll();
        if (locked || !dirty.getAsBoolean()) return;
        try {
            showError(saver.save(false));
        } catch (RecordBase.ChangedElsewhere changed) { // hiding asks nothing: the edits wait on the rail
            showError(changed.getMessage());
            Toast.warn(anchor, "Not saved: " + changed.getMessage() + " Your edits are kept: open the drawer again to decide.");
        }
    }

    /** Close veto: saves changes; when that fails, asks whether to discard them. */
    private boolean mayClose() {
        commitAll();
        if (!dirty.getAsBoolean()) return true;
        String error;
        try {
            error = locked ? AuthenticationPanel.LOCKED : saver.save(false);
        } catch (RecordBase.ChangedElsewhere changed) {
            int choice = ask(changed, changed.anyway, "Discard and close", "Keep editing");
            if (choice == 1) return true;
            if (choice != 0) {
                showError(changed.getMessage());
                return false;
            }
            error = saver.save(true);
        }
        showError(error);
        if (error == null) return true;
        String[] options = {"Discard and close", "Keep editing"};
        int choice = MessageDialogs.showOptionDialog(anchor, "Changes were not saved:\n" + error, "Not saved",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]);
        return choice == 0;
    }

    /** The index of the button chosen; the last one (keep editing) is the default. */
    private int ask(RecordBase.ChangedElsewhere changed, String... options) {
        return MessageDialogs.showOptionDialog(anchor, changed.getMessage(), "Changed elsewhere",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[options.length - 1]);
    }

    private void commitAll() {
        // Table cells being typed are read live anyway; committing keeps what the user sees equal to what is saved.
        targets.forEach(FormDialogs::commitEdits);
    }

    /** Tells that the form shows older values than the stored ones, unless the pill already says something else. */
    private void showOutdated() {
        boolean outdated = base != null && !locked && base.changed();
        if (outdated == outdatedShown || outdated && statePill.isVisible()) return;
        outdatedShown = outdated;
        statePill.setVisible(outdated);
        statePill.setCursor(outdated ? java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR) : null);
        if (outdated) {
            statePill.setTone(UiPalette.Tone.INFO);
            statePill.setText("Changed elsewhere");
            statePill.setToolTipText(Tooltips.text(base.title() + " was changed or deleted after it was opened here (e.g. by a login)."
                    + "\nWithout edits: click to show what is stored now. With edits: saving keeps the other changes."));
        }
    }

    private void showError(String error) {
        if (locked) return;
        outdatedShown = false;
        statePill.setCursor(null);
        statePill.setVisible(error != null);
        if (error != null) {
            statePill.setTone(UiPalette.Tone.BAD);
            statePill.setText("Not saved: " + ChooserPopup.clip(error, 48));
            statePill.setToolTipText(Tooltips.text(error));
        }
    }

    /** A drawer page: {@code top} (form/sections) above {@code center} (a table or editor that takes the height). */
    static JComponent page(JComponent top, JComponent center) {
        javax.swing.JPanel page = new javax.swing.JPanel(new java.awt.BorderLayout(0, 8));
        page.setBorder(javax.swing.BorderFactory.createEmptyBorder(8, 12, 10, 12));
        if (top != null) page.add(top, java.awt.BorderLayout.NORTH);
        if (center != null) page.add(center, java.awt.BorderLayout.CENTER);
        return page;
    }

    /** A label/field grid: {@code "Label", field, "Label", field, ...}; labels without colons, fields fill the width. */
    static javax.swing.JPanel form(Object... labelsAndFields) {
        javax.swing.JPanel form = new javax.swing.JPanel(new java.awt.GridBagLayout());
        form.setOpaque(false);
        java.awt.GridBagConstraints c = new java.awt.GridBagConstraints();
        c.insets = new java.awt.Insets(3, 0, 3, 8);
        c.anchor = java.awt.GridBagConstraints.WEST;
        for (int i = 0; i + 1 < labelsAndFields.length; i += 2) {
            Component field = (Component) labelsAndFields[i + 1];
            c.gridy = i / 2;
            c.gridx = 0;
            c.weightx = 0;
            c.fill = java.awt.GridBagConstraints.NONE;
            javax.swing.JLabel label = new javax.swing.JLabel(String.valueOf(labelsAndFields[i]));
            label.setLabelFor(field);
            if (field instanceof JComponent j) label.setToolTipText(Tooltips.text(j.getToolTipText()));
            form.add(label, c);
            c.gridx = 1;
            c.weightx = 1;
            c.fill = field instanceof javax.swing.JSpinner || field instanceof javax.swing.AbstractButton
                    ? java.awt.GridBagConstraints.NONE : java.awt.GridBagConstraints.HORIZONTAL;
            form.add(field, c);
        }
        return form;
    }

    private void updateLock() {
        boolean now = controller.isPlanRunning();
        if (now == locked) return;
        locked = now;
        outdatedShown = false;
        lockedView.accept(now);
        statePill.setVisible(now);
        if (now) {
            statePill.setTone(UiPalette.Tone.WARN);
            statePill.setText("Read-only: plan running");
            statePill.setToolTipText(Tooltips.text(AuthenticationPanel.LOCKED));
        }
    }
}
