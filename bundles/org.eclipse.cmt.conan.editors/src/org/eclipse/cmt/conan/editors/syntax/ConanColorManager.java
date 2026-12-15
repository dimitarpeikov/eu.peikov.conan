package org.eclipse.cmt.conan.editors.syntax;

import java.util.HashMap;
import java.util.Map;

import org.eclipse.jface.resource.ColorRegistry;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.PlatformUI;

/**
 * Theme-aware color provider for Conan 2.x recipe editors (conanfile.py & conanfile.txt).
 * Automatically adapts syntax colors for both Dark and Light Eclipse themes and leaves default
 * text foreground unset (null) so the active editor theme foreground is always inherited.
 */
public class ConanColorManager {

    public enum Role {
        COMMENT,
        SECTION,
        KEYWORD,
        CONAN_API,
        STRING,
        PACKAGE_REF
    }

    // Light theme palette
    public static final RGB COMMENT = new RGB(63, 127, 95);
    public static final RGB SECTION = new RGB(127, 0, 85);
    public static final RGB KEYWORD = new RGB(127, 0, 85);
    public static final RGB CONAN_API = new RGB(0, 92, 169);
    public static final RGB STRING = new RGB(42, 0, 255);
    public static final RGB PACKAGE_REF = new RGB(0, 110, 110);

    // Dark theme palette (high contrast on dark/black editor backgrounds)
    public static final RGB DARK_COMMENT = new RGB(130, 185, 130);
    public static final RGB DARK_SECTION = new RGB(215, 140, 235);
    public static final RGB DARK_KEYWORD = new RGB(215, 140, 235);
    public static final RGB DARK_CONAN_API = new RGB(110, 195, 255);
    public static final RGB DARK_STRING = new RGB(235, 185, 120);
    public static final RGB DARK_PACKAGE_REF = new RGB(100, 220, 205);

    private final Map<RGB, Color> colorTable = new HashMap<>();

    public Color getColor(RGB rgb) {
        if (rgb == null) {
            return null;
        }
        Display display = Display.getCurrent();
        if (display == null) {
            display = Display.getDefault();
        }
        Display target = display;
        return colorTable.computeIfAbsent(rgb, key -> new Color(target, key));
    }

    public Color getColor(Role role, boolean darkTheme) {
        return getColor(resolveRgb(role, darkTheme));
    }

    public static RGB resolveRgb(Role role, boolean darkTheme) {
        return switch (role) {
            case COMMENT -> darkTheme ? DARK_COMMENT : COMMENT;
            case SECTION -> darkTheme ? DARK_SECTION : SECTION;
            case KEYWORD -> darkTheme ? DARK_KEYWORD : KEYWORD;
            case CONAN_API -> darkTheme ? DARK_CONAN_API : CONAN_API;
            case STRING -> darkTheme ? DARK_STRING : STRING;
            case PACKAGE_REF -> darkTheme ? DARK_PACKAGE_REF : PACKAGE_REF;
        };
    }

    /**
     * Detects whether the active Eclipse editor/workbench theme uses a dark background.
     * Checks both the widget background and Eclipse's active theme color registry because
     * E4 CSS styling may apply the dark background to StyledText after viewer configuration.
     */
    public static boolean isDarkTheme(StyledText textWidget) {
        if (textWidget != null && !textWidget.isDisposed()) {
            Color bg = textWidget.getBackground();
            if (bg != null && !bg.isDisposed() && isDarkRgb(bg.getRGB())) {
                return true;
            }
        }
        try {
            if (PlatformUI.isWorkbenchRunning()) {
                var theme = PlatformUI.getWorkbench().getThemeManager().getCurrentTheme();
                if (theme != null) {
                    String themeId = theme.getId();
                    if (themeId != null && themeId.toLowerCase().contains("dark")) {
                        return true;
                    }
                    ColorRegistry reg = theme.getColorRegistry();
                    for (String key : new String[] {
                            "org.eclipse.ui.editors.backgroundColor",
                            "org.eclipse.ui.workbench.ACTIVE_TAB_BG_END",
                            "org.eclipse.ui.workbench.INACTIVE_TAB_BG_END",
                            "org.eclipse.ui.workbench.DARK_BACKGROUND"
                    }) {
                        Color c = reg.get(key);
                        if (c != null && !c.isDisposed() && isDarkRgb(c.getRGB())) {
                            return true;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        Display display = Display.getCurrent() != null ? Display.getCurrent() : Display.getDefault();
        if (display != null && !display.isDisposed()) {
            for (int sysColor : new int[] { SWT.COLOR_LIST_BACKGROUND, SWT.COLOR_WIDGET_BACKGROUND }) {
                Color c = display.getSystemColor(sysColor);
                if (c != null && isDarkRgb(c.getRGB())) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean isDarkRgb(RGB rgb) {
        if (rgb == null) {
            return false;
        }
        double luminance = 0.2126 * rgb.red + 0.7152 * rgb.green + 0.0722 * rgb.blue;
        return luminance < 128.0;
    }

    public void dispose() {
        colorTable.clear();
    }
}
