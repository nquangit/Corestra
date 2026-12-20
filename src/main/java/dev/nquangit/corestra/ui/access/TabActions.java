package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.ui.component.TableHeaderBar;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.FlowLayout;

/** The "+" / "⋯" buttons of a list's header bar, moved to the Authentication sub-tab strip (no title row). */
final class TabActions {
    private TabActions() { }

    static JComponent of(TableHeaderBar bar) {
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        buttons.setOpaque(false);
        if (bar.addButton() != null) buttons.add(bar.addButton());
        if (bar.moreButton() != null) buttons.add(bar.moreButton());
        return buttons;
    }
}
