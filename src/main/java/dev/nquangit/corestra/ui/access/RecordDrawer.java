package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.Tooltips;
import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.ui.component.ChooserPopup;
import dev.nquangit.corestra.ui.component.Drawer;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.HotkeyBinder;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.StatusPill;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UiPalette;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.Timer;
import java.awt.Component;
import java.awt.event.ActionEvent;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Save semantics shared by the Auth Provider and Auth Profile drawers: changes are saved when the drawer closes or on
 * the save hotkey; an invalid record keeps the drawer open (with a "Discard changes" choice) instead of a
 * message-box loop; while an Access Testing plan runs the editor turns read-only (header pill) and nothing is saved.
 */
final class RecordDrawer {
    /** Saves the record; returns {@code null} on success or the reason it was not saved (no dialogs). */
    interface Saver {
        String save();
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
        lockTimer = new Timer(500, event -> updateLock());
        // Runs only while the drawer is in the window: stops when it is set aside or removed on unload.
        statePill.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.DISPLAYABILITY_CHANGED) == 0) return;
            if (statePill.isDisplayable() && handle != null && handle.isOpen()) lockTimer.start();
            else lockTimer.stop();
        });
    }

    /** Header pill showing "Locked" / "Not saved" states; add it to the drawer header. */
    StatusPill statePill() {
        return statePill;
    }

    /**
     * Opens {@code spec} (its close veto and closed callback are set here) and binds the save hotkey on
     * {@code keyTargets} (the section components).
     */
    Drawer.Handle open(Component anchor, Drawer.Spec spec, List<? extends JComponent> keyTargets, Runnable onClosed) {
        this.anchor = anchor;
        this.targets = List.copyOf(keyTargets);
        for (JComponent target : keyTargets) {
            HotkeyBinder.bind(target, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, HotkeyAction.DRAWER_SAVE, "corestra.drawerSave");
            target.getActionMap().put("corestra.drawerSave", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    saveNow(target);
                }
            });
        }
        spec.dirty(dirty).beforeHide(this::saveWhenHidden).onCloseRequest(this::mayClose).onClosed(() -> {
            lockTimer.stop();
            if (onClosed != null) onClosed.run();
        });
        handle = Drawer.open(anchor, spec);
        updateLock();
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
        return saveNow(feedbackAnchor, false);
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
        String error = locked ? AuthenticationPanel.LOCKED : saver.save();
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
        showError(saver.save());
    }

    /** Close veto: saves changes; when that fails, asks whether to discard them. */
    private boolean mayClose() {
        commitAll();
        if (!dirty.getAsBoolean()) return true;
        String error = locked ? AuthenticationPanel.LOCKED : saver.save();
        showError(error);
        if (error == null) return true;
        String[] options = {"Discard and close", "Keep editing"};
        int choice = MessageDialogs.showOptionDialog(anchor, "Changes were not saved:\n" + error, "Not saved",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]);
        return choice == 0;
    }

    private void commitAll() {
        // Table cells being typed are read live anyway; committing keeps what the user sees equal to what is saved.
        targets.forEach(FormDialogs::commitEdits);
    }

    private void showError(String error) {
        if (locked) return;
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
        lockedView.accept(now);
        statePill.setVisible(now);
        if (now) {
            statePill.setTone(UiPalette.Tone.WARN);
            statePill.setText("Read-only: plan running");
            statePill.setToolTipText(Tooltips.text(AuthenticationPanel.LOCKED));
        }
    }
}
