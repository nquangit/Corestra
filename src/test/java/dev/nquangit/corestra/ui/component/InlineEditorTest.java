package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class InlineEditorTest {
    private final List<String> commits = new ArrayList<>();
    private final JPanel parent = new JPanel(new BorderLayout());
    private final JLabel label = new JLabel("Login");

    InlineEditorTest() {
        parent.add(new JLabel("west"), BorderLayout.WEST);
        parent.add(label, BorderLayout.NORTH);
    }

    private JLabel north() {
        return (JLabel) ((BorderLayout) parent.getLayout()).getLayoutComponent(BorderLayout.NORTH);
    }

    @Test void acceptsOnlyNonBlankChangedNames() {
        assertEquals("New", InlineEditor.accepted("Old", "  New "));
        assertNull(InlineEditor.accepted("Old", " Old "));
        assertNull(InlineEditor.accepted("Old", "   "));
        assertNull(InlineEditor.accepted("Old", null));
    }

    @Test void enterCommitsOnceAndRestoresTheLabelInItsSlot() {
        InlineEditor editor = InlineEditor.start(label, commits::add);
        assertSame(editor.field(), ((BorderLayout) parent.getLayout()).getLayoutComponent(BorderLayout.NORTH));
        assertEquals("Login", editor.field().getText());

        editor.field().setText("  Sign in ");
        editor.field().postActionEvent();
        editor.commit();

        assertEquals(List.of("Sign in"), commits);
        assertFalse(editor.isActive());
        assertSame(label, north());
        assertEquals(2, parent.getComponentCount());
    }

    @Test void escapeCancelsWithoutReporting() {
        InlineEditor editor = InlineEditor.start(label, commits::add);
        editor.field().setText("Other");
        editor.field().getActionMap().get("inlineCancel").actionPerformed(new ActionEvent(editor.field(), 0, ""));
        editor.commit();

        assertTrue(commits.isEmpty());
        assertSame(label, north());
    }

    @Test void blankOrUnchangedTextEndsTheEditWithoutReporting() {
        InlineEditor blank = InlineEditor.start(label, commits::add);
        blank.field().setText("   ");
        blank.commit();
        InlineEditor same = InlineEditor.start(label, commits::add);
        same.commit();

        assertTrue(commits.isEmpty());
        assertSame(label, north());
    }

    @Test void removingTheEditorFromTheUiCommitsTheTypedText() throws Exception {
        JPanel root = new JPanel();
        root.add(parent);
        AtomicReference<InlineEditor> editor = new AtomicReference<>();
        AtomicBoolean committedInsideRemove = new AtomicBoolean();
        // On the EDT, like real UI code: the deferred commit cannot run before this block returns.
        SwingUtilities.invokeAndWait(() -> {
            editor.set(InlineEditor.start(label, commits::add));
            editor.get().field().setText("Typed");
            root.remove(parent); // e.g. the row is rebuilt while editing
            committedInsideRemove.set(!commits.isEmpty());
        });
        assertFalse(committedInsideRemove.get(), "commit is deferred out of remove()");
        SwingUtilities.invokeAndWait(() -> { }); // drain the deferred commit

        assertEquals(List.of("Typed"), commits);
        assertFalse(editor.get().isActive());
    }
}
