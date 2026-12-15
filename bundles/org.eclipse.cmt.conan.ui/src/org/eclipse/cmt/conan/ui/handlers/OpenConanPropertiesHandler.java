package org.eclipse.cmt.conan.ui.handlers;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IProject;
import org.eclipse.ui.dialogs.PreferencesUtil;
import org.eclipse.ui.handlers.HandlerUtil;

public class OpenConanPropertiesHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        IProject project = SelectionHelper.extractSelectedProject(event);
        if (project == null) {
            return null;
        }
        PreferencesUtil.createPropertyDialogOn(
                HandlerUtil.getActiveShell(event),
                project,
                "org.eclipse.cmt.conan.ui.properties.main",
                null,
                null).open();
        return null;
    }
}
