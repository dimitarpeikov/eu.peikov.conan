package org.eclipse.cmt.conan.ui;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.ui.console.ConanConsoleManager;
import org.eclipse.ui.plugin.AbstractUIPlugin;
import org.osgi.framework.BundleContext;

public class ConanUiPlugin extends AbstractUIPlugin {

    public static final String PLUGIN_ID = "org.eclipse.cmt.conan.ui";

    private static ConanUiPlugin instance;
    private ConanConsoleManager consoleManager;

    @Override
    public void start(BundleContext context) throws Exception {
        super.start(context);
        instance = this;
        consoleManager = new ConanConsoleManager();
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null) {
            core.addOutputListener(consoleManager);
        }
    }

    @Override
    public void stop(BundleContext context) throws Exception {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null && consoleManager != null) {
            core.removeOutputListener(consoleManager);
        }
        if (consoleManager != null) {
            consoleManager.dispose();
        }
        consoleManager = null;
        instance = null;
        super.stop(context);
    }

    public static ConanUiPlugin getDefault() {
        return instance;
    }

    public ConanConsoleManager getConsoleManager() {
        return consoleManager;
    }
}
