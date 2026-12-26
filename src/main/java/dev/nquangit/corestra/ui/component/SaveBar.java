package dev.nquangit.corestra.ui.component;

import dev.nquangit.corestra.actions.HotkeyAction;
import dev.nquangit.corestra.actions.Hotkeys;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.awt.event.HierarchyEvent;

/** Bottom bar of an explicitly saved form: state at the left, Revert and Save at the right, Ctrl+S in {@code scope}. */
public final class SaveBar extends JPanel {
    private final JLabel state = new JLabel() {
        @Override public Color getForeground() { return tone == null ? UiPalette.muted() : tone.foreground(); }
    };
    private final StyledButton revert = StyledButton.neutral("Revert");
    private final StyledButton save = StyledButton.primary("Save");
    private UiPalette.Tone tone;

    public SaveBar(JComponent scope, Runnable onRevert, Runnable onSave) {
        setLayout(new BoxLayout(this, BoxLayout.X_AXIS));
        setBorder(BorderFactory.createCompoundBorder(ThemeBorder.hairline(1, 0, 0, 0), BorderFactory.createEmptyBorder(6, 12, 6, 12)));
        revert.addActionListener(event -> onRevert.run());
        save.addActionListener(event -> onSave.run());
        state.setMinimumSize(new Dimension(0, 0)); // the buttons stay on screen, the text is cut
        add(state);
        add(Box.createHorizontalGlue());
        add(Box.createHorizontalStrut(12));
        add(revert);
        add(Box.createHorizontalStrut(8));
        add(save);
        HotkeyBinder.bind(scope, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, HotkeyAction.DRAWER_SAVE, "corestra.save");
        scope.getActionMap().put("corestra.save", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { onSave.run(); }

            @Override public boolean isEnabled() { return save.isEnabled(); }
        });
        saved("Saved");
    }

    /** Runs {@code refresh} every half second while the bar is on screen, for forms whose edits have no single event. */
    public void refreshWhileShown(Runnable refresh) {
        Timer timer = new Timer(500, event -> refresh.run());
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
            if (isShowing()) {
                refresh.run();
                timer.start();
            } else timer.stop();
        });
    }

    public void saved(String text) {
        show(text, null, false);
    }

    /** "Not saved: Name, TTL". */
    public void edited(String text) {
        show(text, UiPalette.Tone.WARN, true);
    }

    /** Save stays clickable: pressing it marks the errors and goes to the first. */
    public void invalid(String text) {
        show(text, UiPalette.Tone.BAD, true);
    }

    public String stateText() {
        return state.getText();
    }

    private void show(String text, UiPalette.Tone next, boolean edited) {
        if (next == tone && text.equals(state.getText()) && save.isEnabled() == edited) return;
        tone = next;
        state.setText(text); // the words say it; the colour only helps
        state.setToolTipText(Tooltips.text(text));
        revert.setEnabled(edited);
        save.setEnabled(edited);
        revert.setToolTipText(edited ? "Drop the changes and show the saved version" : "Nothing to revert");
        save.setToolTipText(edited ? "Save" + Hotkeys.hint(HotkeyAction.DRAWER_SAVE) : "Nothing to save");
    }
}
