package org.eclipse.cmt.conan.builder;

import org.eclipse.core.runtime.Plugin;
import org.osgi.framework.BundleContext;

public class ConanBuilderPlugin extends Plugin {

    public static final String PLUGIN_ID = "org.eclipse.cmt.conan.builder";
    public static final String NATURE_ID = PLUGIN_ID + ".conanNature";
    public static final String BUILDER_ID = PLUGIN_ID + ".conanBuilder";
    public static final String PROBLEM_MARKER_ID = PLUGIN_ID + ".conanProblem";

    private static ConanBuilderPlugin instance;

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

    public static ConanBuilderPlugin getDefault() {
        return instance;
    }
}
