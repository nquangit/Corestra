package dev.nquangit.corestra.ui.component;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Compact strip above a record table: bold title on the left; on the right a "+" button (the table's add action,
 * when it has one) and a "⋯" button opening the table's right-click menu. Usually built by
 * {@link RowActions#headerBar(String)}:
 *
 * <pre>panel.add(RowActions.on(table).add("Add rule", this::add).edit(this::edit).install().headerBar("Injection rules"), NORTH);</pre>
 */
public final class TableHeaderBar extends JPanel {
    private final JLabel title;
    private final JLabel note = new JLabel() {
        @Override public java.awt.Color getForeground() { return UiPalette.muted(); }
    };
    private final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
    private final StyledButton add;
    private final StyledButton more;

    /**
     * @param title    shown on the left
     * @param addLabel tooltip of "+" (null hides it)
     * @param add      run by "+" (null hides it)
     * @param menu     builds the "⋯" menu when clicked (null hides it); an empty menu is not shown
     */
    public TableHeaderBar(String title, String addLabel, Runnable add, Supplier<JPopupMenu> menu) {
        super(new BorderLayout(8, 0));
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(2, 2, 4, 0));
        this.title = new BoldLabel(Objects.requireNonNull(title, "title"));
        note.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 0));
        note.setVisible(false);
        add(this.title, BorderLayout.CENTER);
        buttons.add(note);
        buttons.setOpaque(false);
        this.add = add == null ? null : StyledButton.icon("+", addLabel == null ? "Add" : addLabel);
        if (this.add != null) {
            this.add.addActionListener(event -> add.run());
            buttons.add(this.add);
        }
        this.more = menu == null ? null : StyledButton.icon("⋯", "More actions");
        if (more != null) {
            more.addActionListener(event -> {
                JPopupMenu popup = menu.get();
                if (popup.getComponentCount() > 0) popup.show(more, 0, more.getHeight());
            });
            buttons.add(more);
        }
        add(buttons, BorderLayout.EAST);
    }

    /** Adds {@code component} (e.g. a count label or filter) before the "+" / "⋯" buttons. */
    public TableHeaderBar addTrailing(java.awt.Component component) {
        buttons.add(component, 0);
        revalidate();
        return this;
    }

    /** Adds {@code component} after the "+" / "⋯" buttons, at the far right (e.g. a sidebar hide toggle). */
    public TableHeaderBar addLast(java.awt.Component component) {
        buttons.add(component);
        revalidate();
        return this;
    }

    /** The "+" button, or null. */
    public StyledButton addButton() { return add; }

    /** The "⋯" button, or null. */
    public StyledButton moreButton() { return more; }

    public void setTitle(String text) { title.setText(text); }

    /** Muted text beside the buttons, e.g. "12 selected"; empty hides it. */
    void setNote(String text) {
        note.setText(text);
        note.setVisible(!text.isEmpty());
    }

    public String getTitle() { return title.getText(); }

    /** A hairline under the strip separates it from the table. */
    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        g.setColor(UiPalette.hairline());
        g.fillRect(0, getHeight() - 1, getWidth(), 1);
    }
}
