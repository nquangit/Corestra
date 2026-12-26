package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import javax.swing.AbstractButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Esc and ✕ on a form dialog: a question when something was entered, none otherwise. */
@ResourceLock("CorestraPromptDialogs")
class FormDialogsCloseTest {
    private static final String TITLE = "Edit thing";
    private final JTextField name = new JTextField("old");
    private final JCheckBox flag = new JCheckBox("Flag");
    private final JComboBox<String> kind = new JComboBox<>(new String[]{"a", "b"});
    private final JSpinner count = new JSpinner();
    private final JTable table = new JTable(new DefaultTableModel(new Object[][]{{"k", "v"}}, new Object[]{"Key", "Value"}));
    private final JPanel form = new JPanel();

    @BeforeEach
    void build() {
        assumeFalse(GraphicsEnvironment.isHeadless());
        for (JComponent part : List.of(name, flag, kind, count, table)) form.add(part);
    }

    @Test
    void anUntouchedFormClosesAtOnce() throws Exception {
        for (Consumer<JDialog> close : List.<Consumer<JDialog>>of(FormDialogsCloseTest::x, FormDialogsCloseTest::esc)) {
            CompletableFuture<Boolean> result = show(form);
            onEdt(() -> table.editCellAt(0, 1)); // opened, nothing typed
            close.accept(dialog(1));
            assertFalse(result.get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void everyKindOfEditIsAskedAbout() throws Exception {
        List<Runnable> edits = List.of(() -> name.setText("new"), flag::doClick, () -> kind.setSelectedIndex(1),
                () -> ((JSpinner.DefaultEditor) count.getEditor()).getTextField().setText("12"),
                () -> { table.editCellAt(0, 1); ((JTextField) table.getEditorComponent()).setText("typed"); },
                () -> ((DefaultTableModel) table.getModel()).addRow(new Object[]{"k2", "v2"}));
        for (Runnable edit : edits) {
            JPanel fresh = new JPanel(); // a new form each time: the comparison is with its own first opening
            onEdt(() -> { for (Component part : form.getComponents()) fresh.add(part); });
            CompletableFuture<Boolean> result = show(fresh);
            dialog(1);
            onEdt(edit);
            x(dialog(1));
            press(dialog(2), "Discard");
            assertFalse(result.get(5, TimeUnit.SECONDS), "edit " + edits.indexOf(edit));
            onEdt(() -> { for (Component part : fresh.getComponents()) form.add(part); });
        }
    }

    @Test
    void keepEditingKeepsTheDialogAndCancelIsAlreadyAnAnswer() throws Exception {
        CompletableFuture<Boolean> result = show(form);
        JDialog dialog = dialog(1);
        onEdt(() -> name.setText("new"));
        esc(dialog);
        JDialog question = dialog(2);
        assertTrue(question.isModal());
        assertSame(dialog, question.getOwner(), "over the dialog");
        press(question, "Keep editing");
        assertSame(dialog, dialog(1));
        assertFalse(result.isDone());
        assertEquals("new", name.getText());
        esc(dialog);
        x(dialog(2)); // closing the question is not a yes
        press(dialog(1), cancelText());
        assertFalse(result.get(5, TimeUnit.SECONDS));
    }

    /** Callers show the same form again after an invalid OK: what was typed before that OK still counts. */
    @Test
    void aFormShownAgainAfterAnInvalidOkStillAsks() throws Exception {
        CompletableFuture<Boolean> first = show(form);
        dialog(1);
        onEdt(() -> name.setText("invalid"));
        press(dialog(1), okText());
        assertTrue(first.get(5, TimeUnit.SECONDS));
        CompletableFuture<Boolean> again = show(form);
        x(dialog(1));
        press(dialog(2), "Discard");
        assertFalse(again.get(5, TimeUnit.SECONDS));
    }

    @Test
    void enterInATextFieldIsOkButKeepsItsOwnMeaningInAList() throws Exception {
        CompletableFuture<Boolean> result = show(form);
        dialog(1);
        javax.swing.Action enter = form.getActionMap().get("corestra.accept");
        onEdt(() -> name.setText("new"));
        focus(kind);
        onEdt(() -> assertFalse(enter.isEnabled()));
        focus(name);
        onEdt(() -> {
            assertTrue(enter.isEnabled());
            enter.actionPerformed(null);
        });
        assertTrue(result.get(5, TimeUnit.SECONDS));
    }

    @Test
    void okIsOffWithAReasonWhileTheFormBlocksIt() throws Exception {
        FormDialogs.blockOk(form, "Updating…");
        CompletableFuture<Boolean> result = show(form);
        JDialog dialog = dialog(1);
        AbstractButton ok = find(dialog, AbstractButton.class).stream().filter(b -> okText().equals(b.getText())).findFirst().orElseThrow();
        onEdt(() -> {
            assertFalse(ok.isEnabled());
            assertEquals("Updating…", ok.getToolTipText());
            form.getActionMap().get("corestra.accept").actionPerformed(null); // Enter in a text field
        });
        assertSame(dialog, dialog(1));
        assertFalse(result.isDone());
        onEdt(() -> FormDialogs.blockOk(form, null));
        press(dialog, okText());
        assertTrue(result.get(5, TimeUnit.SECONDS));
    }

    private static void focus(Component part) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < end) {
            onEdt(part::requestFocusInWindow);
            if (part.isFocusOwner()) return;
            Thread.sleep(10);
        }
        throw new AssertionError("no focus on " + part.getClass().getSimpleName());
    }

    private static CompletableFuture<Boolean> show(JComponent form) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        SwingUtilities.invokeLater(() -> result.complete(FormDialogs.showForm(null, form, TITLE)));
        return result;
    }

    private static void x(JDialog dialog) {
        SwingUtilities.invokeLater(() -> dialog.dispatchEvent(new WindowEvent(dialog, WindowEvent.WINDOW_CLOSING)));
    }

    /** What the option pane's Esc key binding runs. */
    private static void esc(JDialog dialog) {
        SwingUtilities.invokeLater(() -> {
            JOptionPane pane = find(dialog, JOptionPane.class).getFirst();
            pane.getActionMap().get("close").actionPerformed(new java.awt.event.ActionEvent(pane, 0, "close"));
        });
    }

    private static void press(JDialog dialog, String text) {
        AbstractButton button = find(dialog, AbstractButton.class).stream().filter(b -> text.equals(b.getText()))
                .findFirst().orElseThrow();
        SwingUtilities.invokeLater(button::doClick);
    }

    private static String okText() {
        return javax.swing.UIManager.getString("OptionPane.okButtonText");
    }

    private static String cancelText() {
        return javax.swing.UIManager.getString("OptionPane.cancelButtonText");
    }

    private static void onEdt(Runnable task) throws Exception {
        SwingUtilities.invokeAndWait(task);
    }

    /** The topmost dialog once {@code depth} dialogs titled {@link #TITLE} show. */
    private static JDialog dialog(int depth) throws Exception {
        List<JDialog> open = new ArrayList<>();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < end) {
            onEdt(() -> {
                open.clear();
                for (Window window : Window.getWindows())
                    if (window.isShowing() && window instanceof JDialog d && TITLE.equals(d.getTitle())) open.add(d);
            });
            if (open.size() == depth) {
                return depth == 1 ? open.getFirst()
                        : open.stream().filter(d -> open.contains(d.getOwner())).findFirst().orElseThrow();
            }
            Thread.sleep(10);
        }
        throw new AssertionError("expected " + depth + " open dialog(s), found " + open.size());
    }

    private static <T> List<T> find(Container root, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) out.add(type.cast(child));
            if (child instanceof Container container) out.addAll(find(container, type));
        }
        return out;
    }
}
