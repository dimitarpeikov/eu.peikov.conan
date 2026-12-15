package org.eclipse.cmt.conan.ui.handlers;

import org.eclipse.cmt.conan.builder.ConanNatureHelper;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.handlers.HandlerUtil;

public class DisableConanNatureHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        IProject project = SelectionHelper.extractSelectedProject(event);
        if (project == null) {
            return null;
        }
        try {
            ConanNatureHelper.disableConan(project, null);
            PlatformUI.getWorkbench().getDecoratorManager().update("org.eclipse.cmt.conan.ui.projectDecorator");
        } catch (CoreException e) {
            MessageDialog.openError(HandlerUtil.getActiveShell(event), "Disable Conan C++",
                    "Failed to disable Conan nature: " + e.getMessage());
        }
        return null;
    }
}
