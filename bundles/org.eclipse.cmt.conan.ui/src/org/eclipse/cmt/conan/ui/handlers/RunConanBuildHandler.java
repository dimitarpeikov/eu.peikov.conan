package org.eclipse.cmt.conan.ui.handlers;

import org.eclipse.cmt.conan.builder.ConanIncrementalBuilder;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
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
 * Runs {@code conan build .} on the selected Conan C++ project (falling back to
 * {@code conan install} + CMake/Ninja when the project uses {@code conanfile.txt}).
 */
public class RunConanBuildHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        IProject project = SelectionHelper.extractSelectedProject(event);
        if (project == null) {
            MessageDialog.openInformation(HandlerUtil.getActiveShell(event), "Conan Build",
                    "Select a Conan C++ project first.");
            return null;
        }
        IFile recipe = ConanWorkspaceManager.findRecipeFile(project);
        if (recipe == null) {
            MessageDialog.openWarning(HandlerUtil.getActiveShell(event), "Conan Build",
                    "Project '" + project.getName() + "' has no conanfile.py or conanfile.txt.");
            return null;
        }
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        ConanProjectConfig config = ConanPreferenceStore.loadProjectConfig(project);
        boolean hasConanfilePy = project.getFile("conanfile.py").exists();

        Job job = Job.create("Conan build (" + project.getName() + ")", monitor -> {
            try {
                ConanIncrementalBuilder.maybeBumpPatchVersionForBuild(project, config, monitor);
                if (hasConanfilePy) {
                    ConanIncrementalBuilder.runConanBuild(project, recipe, config, monitor);
                } else {
                    boolean ok = ConanIncrementalBuilder.runConanInstall(project, recipe, config, monitor);
                    if (ok && project.getFile("CMakeLists.txt").exists()) {
                        ConanIncrementalBuilder.runCmakeNinjaBuild(project, config, monitor);
                    }
                }
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Conan build failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
        return null;
    }
}
