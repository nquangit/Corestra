package dev.nquangit.corestra.ui.access;

interface AccessTabPanel {
    void refreshUi();

    /** "+" / "⋯" shown at the right of the Authentication sub-tab strip while this tab is selected, or null. */
    default javax.swing.JComponent tabActions() { return null; }
}
