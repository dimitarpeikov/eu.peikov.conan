package org.eclipse.cmt.conan.ui.handlers;

import org.eclipse.cmt.conan.ui.views.ConanUpdatesView;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IProject;
import org.eclipse.ui.IViewPart;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.handlers.HandlerUtil;

public class CheckConanUpdatesHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        IProject project = SelectionHelper.extractSelectedProject(event);
        IWorkbenchPage page = HandlerUtil.getActiveWorkbenchWindow(event).getActivePage();
        if (page == null) {
            return null;
        }
        try {
            IViewPart part = page.showView(ConanUpdatesView.VIEW_ID);
            if (part instanceof ConanUpdatesView updatesView) {
                updatesView.triggerCheckUpdates(project);
            }
        } catch (PartInitException e) {
            throw new ExecutionException("Failed to open Conan Package Updates view", e);
        }
        return null;
    }
}
