package org.eclipse.cmt.conan.ui.handlers;

import org.eclipse.cmt.conan.builder.ConanIncrementalBuilder;
import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.ui.handlers.HandlerUtil;

/**
 * Runs full Conan Install + CMake configure + Ninja/Make build (GCC or Clang)
 * on the project's active local or remote SSH build target.
 */
public class RunCmakeBuildHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        IProject project = SelectionHelper.extractSelectedProject(event);
        if (project == null) {
            MessageDialog.openInformation(HandlerUtil.getActiveShell(event), "CMake + Ninja Build",
                    "Select a Conan C++ project first.");
            return null;
        }
        IFile recipe = ConanWorkspaceManager.findRecipeFile(project);
        ConanProjectConfig config = ConanPreferenceStore.loadProjectConfig(project);
        BuildTarget target = ConanCorePlugin.getDefault().getBuildTargetManager().getEffectiveTarget(project);

        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        String label = "Conan + CMake/" + config.toolchain().cmakeGenerator().getCmakeName()
                + " (" + config.toolchain().compiler().getConanName() + " on " + target.getName() + ")";

        Job job = Job.create(label, monitor -> {
            try {
                ConanIncrementalBuilder.maybeBumpPatchVersionForBuild(project, config, monitor);
                if (recipe != null) {
                    boolean ok = ConanIncrementalBuilder.runConanInstall(project, recipe, config, monitor);
                    if (!ok) {
                        return Status.OK_STATUS;
                    }
                }
                ConanIncrementalBuilder.runCmakeNinjaBuild(project, config, monitor);
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Build failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
        return null;
    }
}
