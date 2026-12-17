package org.eclipse.cmt.conan.ui.wizards;

import java.lang.reflect.InvocationTargetException;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.wizard.Wizard;
import org.eclipse.ui.INewWizard;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.dialogs.WizardNewProjectCreationPage;
import org.eclipse.ui.ide.IDE;

public class NewConanProjectWizard extends Wizard implements INewWizard {

    private WizardNewProjectCreationPage mainPage;
    private NewConanProjectConfigPage configPage;

    public NewConanProjectWizard() {
        setWindowTitle("New Conan C++ Project");
        setNeedsProgressMonitor(true);
    }

    @Override
    public void init(IWorkbench workbench, IStructuredSelection selection) {
    }

    @Override
    public void addPages() {
        mainPage = new WizardNewProjectCreationPage("conanMainPage");
        mainPage.setTitle("Conan C++ Project");
        mainPage.setDescription("Create a new C++ project managed with Conan 2.x.");
        addPage(mainPage);

        configPage = new NewConanProjectConfigPage();
        addPage(configPage);
    }

    @Override
    public boolean performFinish() {
        String projectName = mainPage.getProjectName();
        IPath location = mainPage.useDefaults() ? null : mainPage.getLocationPath();
        ConanProjectCreator.CreationRequest request = configPage.toCreationRequest(projectName, location);

        try {
            getContainer().run(true, true, monitor -> {
                try {
                    ConanProjectCreator.CreationResult result =
                            ConanProjectCreator.createConanProject(request, monitor);
                    IFile primaryFile = result.primaryRecipeFile();
                    if (primaryFile != null && primaryFile.exists()) {
                        PlatformUI.getWorkbench().getDisplay().asyncExec(() -> {
                            try {
                                IWorkbenchPage page = PlatformUI.getWorkbench()
                                        .getActiveWorkbenchWindow().getActivePage();
                                if (page != null) {
                                    IDE.openEditor(page, primaryFile);
                                }
                            } catch (Exception ignored) {
                            }
                        });
                    }
                } catch (CoreException e) {
                    throw new InvocationTargetException(e);
                }
            });
            return true;
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            MessageDialog.openError(getShell(), "Error Creating Conan Project",
                    "Failed to create Conan project: " + cause.getMessage());
            return false;
        }
    }
}
