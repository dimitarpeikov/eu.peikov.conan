package org.eclipse.cmt.conan.ui.handlers;

import org.eclipse.cmt.conan.builder.ConanNatureHelper;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.handlers.HandlerUtil;

/**
 * One-click action to enable or disable the Conan C++ nature and builder on the selected project.
 */
public class ToggleConanNatureHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        Shell shell = HandlerUtil.getActiveShell(event);
        IProject project = SelectionHelper.extractSelectedProject(event);
        if (project == null) {
            MessageDialog.openInformation(shell, "Conan C++",
                    "Select a project in Project Explorer to enable or disable Conan C++ support.");
            return null;
        }
        try {
            if (ConanNatureHelper.hasConanNature(project)) {
                boolean confirm = MessageDialog.openQuestion(shell, "Disable Conan C++",
                        "Disable Conan C++ nature and builder on project '" + project.getName() + "'?");
                if (confirm) {
                    ConanNatureHelper.disableConan(project, null);
                }
            } else {
                ConanNatureHelper.enableConan(project, true, null);
                MessageDialog.openInformation(shell, "Conan C++ Enabled",
                        "Conan C++ nature and builder enabled on '" + project.getName()
                                + "'.\nYou can configure Python venv, profiles, and remotes under Project Properties > Conan C++.");
            }
            PlatformUI.getWorkbench().getDecoratorManager().update("org.eclipse.cmt.conan.ui.projectDecorator");
        } catch (CoreException e) {
            MessageDialog.openError(shell, "Conan C++ Error", "Failed to toggle Conan nature: " + e.getMessage());
        }
        return null;
    }
}
