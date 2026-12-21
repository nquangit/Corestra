package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Rectangle;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SectionTest {
    @Test
    void narrowStackKeepsDescriptionAndContentApart() throws Exception {
        JPanel form = new JPanel(new BorderLayout());
        JComboBox<String> source = new JComboBox<>(new String[]{"Linked to an Auth Profile (recommended)"});
        form.add(new JLabel("Source"), BorderLayout.WEST);
        form.add(source, BorderLayout.CENTER);
        JComponent stack = Section.stack(Section.of("Authentication", "Linked: an Auth Profile's credentials, state and"
                + " provider flows (recommended). Standalone: this profile's own flow and state.", form));
        stack.setSize(200, 1200);
        SwingUtilities.invokeAndWait(() -> layoutAll(stack)); // first pass measures at the 420 px default width
        SwingUtilities.invokeAndWait(() -> layoutAll(stack)); // WrappedText's queued revalidate, as Swing would run it

        WrappedText text = find(stack, WrappedText.class);
        Rectangle textBounds = SwingUtilities.convertRectangle(text.getParent(), text.getBounds(), stack);
        Rectangle sourceBounds = SwingUtilities.convertRectangle(source.getParent(), source.getBounds(), stack);
        assertTrue(text.getHeight() >= text.getPreferredSize().height, "every wrapped line has room");
        assertTrue(sourceBounds.y >= textBounds.y + textBounds.height, "the Source row starts below the text");
        assertTrue(source.getHeight() >= source.getPreferredSize().height, "the Source row keeps its height");
    }

    private static void layoutAll(Component component) {
        if (component instanceof Container container) {
            container.doLayout();
            for (Component child : container.getComponents()) layoutAll(child);
        }
    }

    private static <T> T find(Component component, Class<T> type) {
        if (type.isInstance(component)) return type.cast(component);
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                T found = find(child, type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
