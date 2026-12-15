package org.eclipse.cmt.conan.ui.handlers;

import org.eclipse.cmt.conan.core.testing.TestPackageScaffolder;
import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IProject;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.handlers.HandlerUtil;

public class ScaffoldTestPackageHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        Shell shell = HandlerUtil.getActiveShell(event);
        IProject project = SelectionHelper.extractSelectedProject(event);
        if (project == null) {
            MessageDialog.openInformation(shell, "Scaffold test_package", "Select a Conan C++ project first.");
            return null;
        }
        try {
            TestPackageScaffolder.scaffoldTestPackage(project, project.getName(), true, true, null);
            MessageDialog.openInformation(shell, "test_package Scaffolded",
                    "Created test_package/ with Conan 2.x conanfile.py, CMakeLists.txt, "
                            + "GoogleTest/GMock (src/test_main.cpp), and Google Benchmark (src/bench_main.cpp).");
        } catch (Exception e) {
            MessageDialog.openError(shell, "Scaffold Failed", e.getMessage());
        }
        return null;
    }
}
