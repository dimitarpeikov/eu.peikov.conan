package org.eclipse.cmt.conan.ui.console;

import org.eclipse.cmt.conan.core.IConanOutputListener;
import org.eclipse.jface.resource.ColorRegistry;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.console.ConsolePlugin;
import org.eclipse.ui.console.IConsole;
import org.eclipse.ui.console.IConsoleManager;
import org.eclipse.ui.console.MessageConsole;
import org.eclipse.ui.console.MessageConsoleStream;

/**
 * Manages the dedicated "Conan C++" Eclipse Console with dark/light theme-aware colors.
 * Because Conan 2.x writes normal build/test progress to stderr, only genuine error/warning
 * lines are highlighted so build and test logs stay readable in both dark and light themes.
 */
public class ConanConsoleManager implements IConanOutputListener {

    public static final String CONSOLE_NAME = "Conan C++";

    public enum Severity {
        NORMAL,
        WARNING,
        ERROR
    }

    private static final RGB DARK_ERROR_RGB = new RGB(255, 115, 115);
    private static final RGB LIGHT_ERROR_RGB = new RGB(190, 30, 30);
    private static final RGB DARK_WARN_RGB = new RGB(240, 195, 95);
    private static final RGB LIGHT_WARN_RGB = new RGB(165, 105, 0);

    private MessageConsole console;
    private MessageConsoleStream normalStream;
    private MessageConsoleStream warningStream;
    private MessageConsoleStream errorStream;
    private Color warningColor;
    private Color errorColor;

    public synchronized MessageConsole getOrCreateConsole() {
        IConsoleManager manager = ConsolePlugin.getDefault().getConsoleManager();
        for (IConsole existing : manager.getConsoles()) {
            if (CONSOLE_NAME.equals(existing.getName()) && existing instanceof MessageConsole mc) {
                console = mc;
                break;
            }
        }
        if (console == null) {
            console = new MessageConsole(CONSOLE_NAME, null);
            manager.addConsoles(new IConsole[] { console });
        }
        if (normalStream == null || normalStream.isClosed()) {
            normalStream = console.newMessageStream();
        }
        if (warningStream == null || warningStream.isClosed()) {
            warningStream = console.newMessageStream();
            applyStreamColorAsync(warningStream, true);
        }
        if (errorStream == null || errorStream.isClosed()) {
            errorStream = console.newMessageStream();
            applyStreamColorAsync(errorStream, false);
        }
        return console;
    }

    private void applyStreamColorAsync(MessageConsoleStream stream, boolean isWarning) {
        Display display = Display.getDefault();
        if (display == null || display.isDisposed()) {
            return;
        }
        display.asyncExec(() -> {
            if (display.isDisposed() || stream.isClosed()) {
                return;
            }
            boolean dark = isDarkConsoleTheme(display);
            RGB rgb = isWarning
                    ? (dark ? DARK_WARN_RGB : LIGHT_WARN_RGB)
                    : (dark ? DARK_ERROR_RGB : LIGHT_ERROR_RGB);
            Color c = new Color(display, rgb);
            if (isWarning) {
                warningColor = c;
            } else {
                errorColor = c;
            }
            stream.setColor(c);
        });
    }

    public void showConsole() {
        ConsolePlugin.getDefault().getConsoleManager().showConsoleView(getOrCreateConsole());
    }

    @Override
    public void onOutput(String line, boolean isError) {
        if (line == null) {
            return;
        }
        Display display = Display.getDefault();
        if (display == null || display.isDisposed()) {
            return;
        }
        Severity severity = classifySeverity(line, isError);
        boolean autoReveal = line.startsWith("[Conan Builder] === Workspace/Project Build:")
                || line.startsWith("[Conan Builder] === Full Build:");
        display.asyncExec(() -> {
            MessageConsole mc = getOrCreateConsole();
            if (autoReveal) {
                ConsolePlugin.getDefault().getConsoleManager().showConsoleView(mc);
            }
            MessageConsoleStream stream = switch (severity) {
                case ERROR -> errorStream;
                case WARNING -> warningStream;
                case NORMAL -> normalStream;
            };
            if (stream != null && !stream.isClosed()) {
                stream.println(line);
            }
        });
    }

    /**
     * Classifies a console line into NORMAL, WARNING, or ERROR.
     * Conan 2.x emits normal progress/build/test status on stderr, so plain informational stderr
     * lines stay NORMAL (using the theme's standard readable foreground color).
     */
    public static Severity classifySeverity(String line, boolean fromStderr) {
        if (line == null || line.isBlank()) {
            return Severity.NORMAL;
        }
        String trimmed = line.trim();
        String lower = trimmed.toLowerCase();

        if (lower.startsWith("error:")
                || lower.startsWith("error ")
                || lower.contains(": error:")
                || lower.contains("fatal error:")
                || lower.contains("cmake error")
                || lower.contains("[  failed  ]")
                || lower.startsWith("failed:")
                || lower.startsWith("traceback (most recent call last)")
                || lower.contains("modulenotfounderror")
                || lower.contains("conanexception")
                || lower.contains("build failed")
                || lower.contains("upload failed")
                || lower.contains("authentication failed")) {
            return Severity.ERROR;
        }

        if (lower.startsWith("warn:")
                || lower.startsWith("warning:")
                || lower.contains(": warning:")
                || lower.contains("cmake warning")
                || lower.contains("requestsdependencywarning")
                || lower.contains("deprecationwarning")) {
            return Severity.WARNING;
        }

        // Plain stderr lines from Conan 2.x (profiles, graph, package build/test logs) are informational
        return Severity.NORMAL;
    }

    private static boolean isDarkConsoleTheme(Display display) {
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
                            "org.eclipse.debug.ui.console.background",
                            "org.eclipse.ui.editors.backgroundColor",
                            "org.eclipse.ui.workbench.ACTIVE_TAB_BG_END",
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

    private static boolean isDarkRgb(RGB rgb) {
        if (rgb == null) {
            return false;
        }
        return (0.2126 * rgb.red + 0.7152 * rgb.green + 0.0722 * rgb.blue) < 128.0;
    }

    public void dispose() {
        warningColor = null;
        errorColor = null;
    }
}
