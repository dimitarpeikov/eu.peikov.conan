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

public class EnableConanNatureHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        IProject project = SelectionHelper.extractSelectedProject(event);
        if (project == null) {
            return null;
        }
        try {
            ConanNatureHelper.enableConan(project, true, null);
            PlatformUI.getWorkbench().getDecoratorManager().update("org.eclipse.cmt.conan.ui.projectDecorator");
        } catch (CoreException e) {
            MessageDialog.openError(HandlerUtil.getActiveShell(event), "Enable Conan C++",
                    "Failed to enable Conan nature: " + e.getMessage());
        }
        return null;
    }
}
