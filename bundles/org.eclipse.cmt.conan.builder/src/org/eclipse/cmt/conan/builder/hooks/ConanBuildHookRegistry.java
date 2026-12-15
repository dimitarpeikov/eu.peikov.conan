package org.eclipse.cmt.conan.builder.hooks;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.cmt.conan.builder.ConanBuilderPlugin;
import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.IExtensionRegistry;
import org.eclipse.core.runtime.Platform;

public final class ConanBuildHookRegistry {

    public static final String EP_BUILD_HOOKS = ConanBuilderPlugin.PLUGIN_ID + ".buildHooks";

    private ConanBuildHookRegistry() {
    }

    public static List<IConanBuildHook> getHooks() {
        List<IConanBuildHook> hooks = new ArrayList<>();
        IExtensionRegistry registry = Platform.getExtensionRegistry();
        if (registry == null) {
            return hooks;
        }
        for (IConfigurationElement elem : registry.getConfigurationElementsFor(EP_BUILD_HOOKS)) {
            try {
                Object obj = elem.createExecutableExtension("class");
                if (obj instanceof IConanBuildHook hook) {
                    hooks.add(hook);
                }
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Failed to instantiate Conan build hook " + elem.getAttribute("id"), e);
            }
        }
        return hooks;
    }
}
