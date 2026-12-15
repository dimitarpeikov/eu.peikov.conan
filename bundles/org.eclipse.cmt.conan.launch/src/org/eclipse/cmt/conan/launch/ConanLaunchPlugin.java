package org.eclipse.cmt.conan.launch;

import org.eclipse.ui.plugin.AbstractUIPlugin;
import org.osgi.framework.BundleContext;

public class ConanLaunchPlugin extends AbstractUIPlugin {

    public static final String PLUGIN_ID = "org.eclipse.cmt.conan.launch";
    public static final String LAUNCH_TYPE_ID = PLUGIN_ID + ".application";

    private static ConanLaunchPlugin instance;

    @Override
    public void start(BundleContext context) throws Exception {
        super.start(context);
        instance = this;
    }

    @Override
    public void stop(BundleContext context) throws Exception {
        instance = null;
        super.stop(context);
    }

    public static ConanLaunchPlugin getDefault() {
        return instance;
    }
}
