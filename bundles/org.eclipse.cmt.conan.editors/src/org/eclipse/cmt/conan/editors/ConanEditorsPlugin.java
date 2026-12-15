package org.eclipse.cmt.conan.editors;

import org.eclipse.ui.plugin.AbstractUIPlugin;
import org.osgi.framework.BundleContext;

public class ConanEditorsPlugin extends AbstractUIPlugin {

    public static final String PLUGIN_ID = "org.eclipse.cmt.conan.editors";
    public static final String RECIPE_PROBLEM_MARKER = PLUGIN_ID + ".recipeProblem";
    public static final String ATTR_FIX_ID = "conanFixId";
    public static final String ATTR_REPLACEMENT = "conanFixReplacement";

    private static ConanEditorsPlugin instance;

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

    public static ConanEditorsPlugin getDefault() {
        return instance;
    }
}
