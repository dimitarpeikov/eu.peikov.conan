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

public class RunConanInstallHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        IProject project = SelectionHelper.extractSelectedProject(event);
        if (project == null) {
            MessageDialog.openInformation(HandlerUtil.getActiveShell(event), "Conan Install",
                    "Select a Conan C++ project first.");
            return null;
        }
        IFile recipe = ConanWorkspaceManager.findRecipeFile(project);
        if (recipe == null) {
            MessageDialog.openWarning(HandlerUtil.getActiveShell(event), "Conan Install",
                    "Project '" + project.getName() + "' has no conanfile.py or conanfile.txt.");
            return null;
        }
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        ConanProjectConfig config = ConanPreferenceStore.loadProjectConfig(project);

        Job job = Job.create("Conan install (" + project.getName() + ")", monitor -> {
            try {
                ConanIncrementalBuilder.runConanInstall(project, recipe, config, monitor);
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Conan install failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
        return null;
    }
}
