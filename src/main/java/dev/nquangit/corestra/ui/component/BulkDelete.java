package dev.nquangit.corestra.ui.component;

import javax.swing.JOptionPane;
import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** Runs a single-item delete over many items for "Clear all…", reporting refused items once. */
public final class BulkDelete {
    private BulkDelete() {
    }

    /**
     * Deletes each item with {@code delete}; items whose delete throws are skipped and listed in one message.
     *
     * @return names and reasons of refused items (empty when everything was deleted)
     */
    public static <T> List<String> each(Component parent, String title, List<T> items,
                                        Function<T, String> name, Consumer<T> delete) {
        List<String> refused = new ArrayList<>();
        for (T item : List.copyOf(items)) {
            try {
                delete.accept(item);
            } catch (RuntimeException exception) {
                refused.add(name.apply(item) + ": " + exception.getMessage());
            }
        }
        if (!refused.isEmpty() && !GraphicsEnvironment.isHeadless()) {
            MessageDialogs.showMessageDialog(parent, "Could not delete " + refused.size() + ":\n" + String.join("\n", refused),
                    title, JOptionPane.WARNING_MESSAGE);
        }
        return refused;
    }
}
