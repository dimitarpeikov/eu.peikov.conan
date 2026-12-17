package org.eclipse.cmt.conan.ui.handlers;

import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.remote.ConanPublishService;
import org.eclipse.cmt.conan.core.remote.ConanRemote;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.cmt.conan.ui.dialogs.PushPackageDialog;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.handlers.HandlerUtil;

/**
 * Handler to push/upload a Conan C++ project's package to a Local Conan Registry or Sonatype Nexus 3 remote.
 */
public class PushConanPackageHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        Shell shell = HandlerUtil.getActiveShell(event);
        IProject project = SelectionHelper.extractSelectedProject(event);
        if (project == null) {
            MessageDialog.openInformation(shell, "Push Conan Package", "Select a Conan C++ project first.");
            return null;
        }
        openPushDialog(shell, project);
        return null;
    }

    public static void openPushDialog(Shell shell, IProject project) {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        ConanPublishService publishService = core.getPublishService();
        List<ConanRemote> pushables = publishService.getPushableRemotes(project);
        if (pushables.isEmpty()) {
            MessageDialog.openWarning(shell, "No Push Registry Configured",
                    "No push-enabled remote registries are configured for '" + project.getName()
                            + "'.\nAdd a Local Conan Registry or Sonatype Nexus 3 repository under "
                            + "Preferences > Conan C++ > Remote Registries.");
            return;
        }
        ConanProjectModel model = core.getWorkspaceManager().getModel(project);
        String defaultRef = model != null ? model.getPackageIdentifier() : project.getName() + "/0.1.0";

        PushPackageDialog dlg = new PushPackageDialog(shell, defaultRef, pushables);
        if (dlg.open() != Window.OK || dlg.getResult() == null) {
            return;
        }
        ConanPublishService.PublishOptions opts = dlg.getResult();
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();

        Job job = Job.create("Pushing " + opts.packageReference() + " to " + opts.targetRemote().getName(), monitor -> {
            try {
                ConanCommandResult res = publishService.publishPackage(project, opts, monitor);
                if (!res.isSuccess()) {
                    Display.getDefault().asyncExec(() -> MessageDialog.openError(
                            shell,
                            "Conan Package Push Failed",
                            "Upload to '" + opts.targetRemote().getName() + "' failed (exit " + res.exitCode()
                                    + "). See Conan C++ Console for details."));
                    return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Conan upload failed");
                }
                ConanProjectModel updatedModel = core.getWorkspaceManager().getModel(project);
                String publishedRef = (opts.runCreateBeforeUpload() && updatedModel != null)
                        ? updatedModel.getPackageIdentifier()
                        : opts.packageReference();
                Display.getDefault().asyncExec(() -> MessageDialog.openInformation(
                        shell,
                        "Package Published",
                        "Successfully pushed '" + publishedRef + "' to '"
                                + opts.targetRemote().getName() + "' (" + opts.targetRemote().getUrl() + ")."));
                return Status.OK_STATUS;
            } catch (Exception e) {
                Display.getDefault().asyncExec(() ->
                        MessageDialog.openError(shell, "Conan Package Push Error", e.getMessage()));
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, e.getMessage(), e);
            }
        });
        job.setUser(true);
        job.schedule();
    }
}
