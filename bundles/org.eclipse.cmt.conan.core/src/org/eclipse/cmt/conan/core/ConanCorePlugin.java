package org.eclipse.cmt.conan.core;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.cmt.conan.core.cli.ConanCliService;
import org.eclipse.cmt.conan.core.env.PythonVenvManager;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.profile.ConanProfileManager;
import org.eclipse.cmt.conan.core.remote.ConanPublishService;
import org.eclipse.cmt.conan.core.remote.ConanRemoteManager;
import org.eclipse.cmt.conan.core.remote.LocalConanRegistryService;
import org.eclipse.cmt.conan.core.target.BuildTargetManager;
import org.eclipse.cmt.conan.core.testing.ConanTestService;
import org.eclipse.cmt.conan.core.toolchain.CMakeNinjaBuildService;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService;
import org.eclipse.cmt.conan.core.updates.ConanUpdateService;
import org.eclipse.core.runtime.ILog;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.Plugin;
import org.eclipse.core.runtime.Status;
import org.osgi.framework.BundleContext;

public class ConanCorePlugin extends Plugin {

    public static final String PLUGIN_ID = "org.eclipse.cmt.conan.core";
    public static final String CONAN_NATURE_ID = "org.eclipse.cmt.conan.builder.conanNature";
    public static final String CONAN_BUILDER_ID = "org.eclipse.cmt.conan.builder.conanBuilder";

    private static ConanCorePlugin instance;

    private final List<IConanOutputListener> outputListeners = new CopyOnWriteArrayList<>();

    private PythonVenvManager venvManager;
    private BuildTargetManager buildTargetManager;
    private CMakeNinjaBuildService cmakeBuildService;
    private ConanCliService cliService;
    private ConanRemoteManager remoteManager;
    private ConanPublishService publishService;
    private LocalConanRegistryService localRegistryService;
    private ConanProfileManager profileManager;
    private ConanWorkspaceManager workspaceManager;
    private ConanUpdateService updateService;
    private ConanPackageCatalogService packageCatalogService;
    private ConanTestService testService;

    @Override
    public void start(BundleContext context) throws Exception {
        super.start(context);
        instance = this;
        this.venvManager = new PythonVenvManager();
        this.buildTargetManager = new BuildTargetManager(this::fireOutput);
        this.cmakeBuildService = new CMakeNinjaBuildService(buildTargetManager);
        this.cliService = new ConanCliService(venvManager, buildTargetManager, this::fireOutput);
        this.remoteManager = new ConanRemoteManager(cliService);
        this.publishService = new ConanPublishService(cliService, remoteManager);
        this.localRegistryService = new LocalConanRegistryService(venvManager);
        this.profileManager = new ConanProfileManager(cliService);
        this.workspaceManager = new ConanWorkspaceManager(cliService, venvManager, profileManager, remoteManager);
        Path stateDir = getStateLocation() != null ? getStateLocation().toFile().toPath() : null;
        this.packageCatalogService = new ConanPackageCatalogService(cliService, remoteManager, workspaceManager, stateDir);
        this.updateService = new ConanUpdateService(cliService, remoteManager, packageCatalogService);
        this.packageCatalogService.reschedulePeriodicRefresh();
        this.testService = new ConanTestService(cliService, buildTargetManager, stateDir);
    }

    @Override
    public void stop(BundleContext context) throws Exception {
        if (packageCatalogService != null) {
            packageCatalogService.dispose();
        }
        if (localRegistryService != null) {
            localRegistryService.stopLocalServer();
        }
        if (workspaceManager != null) {
            workspaceManager.dispose();
        }
        outputListeners.clear();
        instance = null;
        super.stop(context);
    }

    public static ConanCorePlugin getDefault() {
        return instance;
    }

    public PythonVenvManager getVenvManager() {
        return venvManager;
    }

    public BuildTargetManager getBuildTargetManager() {
        return buildTargetManager;
    }

    public CMakeNinjaBuildService getCmakeBuildService() {
        return cmakeBuildService;
    }

    public ConanCliService getCliService() {
        return cliService;
    }

    public ConanRemoteManager getRemoteManager() {
        return remoteManager;
    }

    public ConanPublishService getPublishService() {
        return publishService;
    }

    public LocalConanRegistryService getLocalRegistryService() {
        return localRegistryService;
    }

    public ConanProfileManager getProfileManager() {
        return profileManager;
    }

    public ConanWorkspaceManager getWorkspaceManager() {
        return workspaceManager;
    }

    public ConanUpdateService getUpdateService() {
        return updateService;
    }

    public ConanPackageCatalogService getPackageCatalogService() {
        return packageCatalogService;
    }

    public ConanTestService getTestService() {
        return testService;
    }

    public void addOutputListener(IConanOutputListener listener) {
        if (listener != null) {
            outputListeners.add(listener);
        }
    }

    public void removeOutputListener(IConanOutputListener listener) {
        outputListeners.remove(listener);
    }

    public void fireOutput(String line, boolean error) {
        for (IConanOutputListener listener : outputListeners) {
            try {
                listener.onOutput(line, error);
            } catch (Exception e) {
                logError("Output listener error", e);
            }
        }
    }

    public static void logInfo(String message) {
        log(IStatus.INFO, message, null);
    }

    public static void logWarning(String message, Throwable t) {
        log(IStatus.WARNING, message, t);
    }

    public static void logError(String message, Throwable t) {
        log(IStatus.ERROR, message, t);
    }

    private static void log(int severity, String message, Throwable t) {
        if (instance != null && instance.getBundle() != null) {
            ILog log = Platform.getLog(instance.getBundle());
            log.log(new Status(severity, PLUGIN_ID, message, t));
        }
    }
}
