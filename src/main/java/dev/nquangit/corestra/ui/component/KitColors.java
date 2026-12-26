package dev.nquangit.corestra.ui.component;

import java.awt.Color;

/**
 * Colours of the overlay/editor kit ({@link OverlayHost}, {@link Drawer}, {@link ChipField},
 * {@link RegexField}, {@link ConditionGroups}), resolved through {@link UiPalette} on every call so
 * runtime theme changes apply. Only the drawer scrim and the header-bar fill are local.
 */
final class KitColors {
    private KitColors() {
    }

    static Color window() { return UiPalette.surface(); }

    static Color text() { return UiPalette.text(); }

    static Color bar() { return UiTheme.blend(UiPalette.panel(), UiPalette.line(), 0.12f); }

    static Color line() { return UiPalette.line(); }

    static Color muted() { return UiPalette.muted(); }

    static Color selection() { return UiPalette.selectionBackground(); }

    static Color selectionBar() { return UiPalette.selectionBar(); }

    static Color bad() { return UiPalette.Tone.BAD.foreground(); }

    static Color badBackground() { return UiPalette.Tone.BAD.background(); }

    static Color ok() { return UiPalette.Tone.OK.foreground(); }

    static Color okBackground() { return UiPalette.Tone.OK.background(); }

    /** Scrim drawn over the content behind a drawer. */
    static Color scrim() {
        return UiTheme.pick(new Color(20, 22, 26, 72), new Color(0, 0, 0, 115));
    }

    static Color focus() { return UiPalette.selectionBar(); }

    // ── View rail: Burp's panel colour a shade darker; every icon sits on a grey tile, the open one on Burp orange ──

    static Color rail() { return UiTheme.blend(UiPalette.panel(), UiTheme.pick(Color.BLACK, Color.WHITE), UiTheme.isDark() ? 0.03f : 0.035f); }

    static Color railEdge() { return UiPalette.line(); }

    /** Tile behind every icon at rest, so each reads as a button. */
    static Color railTile() { return UiTheme.blend(rail(), UiTheme.pick(Color.BLACK, Color.WHITE), UiTheme.isDark() ? 0.08f : 0.07f); }

    static Color railHover() { return UiTheme.blend(rail(), UiTheme.pick(Color.BLACK, Color.WHITE), UiTheme.isDark() ? 0.16f : 0.14f); }

    /** Icon of a view that is not on screen: orange, darker on light and lighter on dark so thin lines keep 3:1 on the tile. */
    static Color railGlyph() { return UiTheme.pick(UiPalette.accentFill(), new Color(0xFF7A4D)); }

    /** Name of a view at rest. */
    static Color railName() { return UiTheme.pick(new Color(0x45484D), new Color(0xCFD1D4)); }

    /** Title of a group of views: quieter than the views' names. */
    static Color railHeading() { return UiTheme.blend(UiPalette.text(), rail(), 0.35f); }

    /** Line that starts a group of views. */
    static Color railRule() { return UiTheme.blend(UiPalette.text(), rail(), 0.72f); }

    /** Tile of the view on screen (glyph in {@link UiPalette#onAccent()}). */
    static Color railSelected() { return UiPalette.accentFill(); }

    /** Count badge: neutral, so it never blends into the orange tile. */
    static Color railCount() { return UiTheme.pick(new Color(0x45484D), new Color(0xDADCDF)); }

    static Color railCountText() { return UiTheme.pick(Color.WHITE, new Color(0x1F2328)); }
}
