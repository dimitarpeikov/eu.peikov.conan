package org.eclipse.cmt.conan.ui.handlers;

import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.ui.handlers.HandlerUtil;

public final class SelectionHelper {

    private SelectionHelper() {
    }

    public static IProject extractSelectedProject(ExecutionEvent event) {
        ISelection selection = HandlerUtil.getCurrentSelection(event);
        return extractProject(selection);
    }

    public static IProject extractProject(ISelection selection) {
        if (!(selection instanceof IStructuredSelection structured) || structured.isEmpty()) {
            return null;
        }
        Object first = structured.getFirstElement();
        if (first instanceof IProject project) {
            return project;
        }
        if (first instanceof IResource resource) {
            return resource.getProject();
        }
        IProject adaptedProject = Adapters.adapt(first, IProject.class);
        if (adaptedProject != null) {
            return adaptedProject;
        }
        IResource adaptedResource = Adapters.adapt(first, IResource.class);
        return adaptedResource != null ? adaptedResource.getProject() : null;
    }
}
