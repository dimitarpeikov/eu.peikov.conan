package org.eclipse.cmt.conan.ui.handlers;

import org.eclipse.cmt.conan.ui.views.ConanTestResultsView;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IProject;
import org.eclipse.ui.IViewPart;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.handlers.HandlerUtil;

/**
 * Handler for `conan test test_package <name>/<version>` on the selected Conan C++ project.
 */
public class RunConanTestOnlyHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        IProject project = SelectionHelper.extractSelectedProject(event);
        IWorkbenchPage page = HandlerUtil.getActiveWorkbenchWindow(event).getActivePage();
        if (project == null || page == null) {
            return null;
        }
        try {
            IViewPart part = page.showView(ConanTestResultsView.VIEW_ID);
            if (part instanceof ConanTestResultsView view) {
                view.runTestPackageOnly(project);
            }
        } catch (PartInitException e) {
            throw new ExecutionException("Failed to open Conan Tests & Benchmarks view", e);
        }
        return null;
    }
}
