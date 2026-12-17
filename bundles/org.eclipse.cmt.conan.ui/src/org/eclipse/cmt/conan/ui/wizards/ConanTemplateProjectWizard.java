package org.eclipse.cmt.conan.ui.wizards;

import java.util.Map;

import org.eclipse.cmt.conan.core.cli.ConanNewTemplate;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.IExecutableExtension;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jface.wizard.IWizardContainer;
import org.eclipse.tools.templates.core.IGenerator;
import org.eclipse.tools.templates.ui.TemplateWizard;
import org.eclipse.ui.dialogs.WizardNewProjectCreationPage;

/**
 * Eclipse CDT {@code File -> New -> C/C++ Project} template wizard for the {@code Conan} category.
 * Receives the variant template ID via {@link IExecutableExtension} (e.g.
 * {@code org.eclipse.cmt.conan.ui.wizards.ConanTemplateProjectWizard:cmake_exe}).
 */
public class ConanTemplateProjectWizard extends TemplateWizard implements IExecutableExtension {

    private ConanNewTemplate initialTemplate = ConanNewTemplate.CMAKE_EXE;
    private String templateLabel = "Conan C++ Project";

    private WizardNewProjectCreationPage mainPage;
    private NewConanProjectConfigPage configPage;

    @Override
    public void setInitializationData(IConfigurationElement config, String propertyName, Object data)
            throws CoreException {
        if (data instanceof String templateId && !templateId.isBlank()) {
            this.initialTemplate = ConanNewTemplate.fromTemplateId(templateId);
        }
        if (config != null) {
            String label = config.getAttribute("label");
            if (label != null && !label.isBlank()) {
                this.templateLabel = label;
            }
        }
    }

    @Override
    public void setContainer(IWizardContainer wizardContainer) {
        super.setContainer(wizardContainer);
        setWindowTitle("New " + templateLabel);
    }

    @Override
    public void addPages() {
        mainPage = new WizardNewProjectCreationPage("conanTemplateMainPage");
        mainPage.setTitle(templateLabel);
        mainPage.setDescription(initialTemplate.getDescription());
        addPage(mainPage);

        configPage = new NewConanProjectConfigPage(initialTemplate);
        addPage(configPage);
    }

    @Override
    protected IGenerator getGenerator() {
        // Capture all SWT widget values on the UI thread before TemplateWizard runs generate() in background
        String projectName = mainPage.getProjectName();
        IPath location = mainPage.useDefaults() ? null : mainPage.getLocationPath();
        ConanProjectCreator.CreationRequest request = configPage.toCreationRequest(projectName, location);
        return new ConanProjectGenerator(request);
    }

    @Override
    protected void postProcess(IGenerator generator) {
        if (generator instanceof ConanProjectGenerator conanGen && conanGen.getCreatedProject() != null) {
            selectAndReveal(conanGen.getCreatedProject());
        }
        super.postProcess(generator);
    }

    private static final class ConanProjectGenerator implements IGenerator {

        private final ConanProjectCreator.CreationRequest request;
        private IProject createdProject;
        private IFile primaryRecipeFile;

        private ConanProjectGenerator(ConanProjectCreator.CreationRequest request) {
            this.request = request;
        }

        @Override
        public void generate(Map<String, Object> model, IProgressMonitor monitor) throws CoreException {
            ConanProjectCreator.CreationResult result =
                    ConanProjectCreator.createConanProject(request, monitor);
            this.createdProject = result.project();
            this.primaryRecipeFile = result.primaryRecipeFile();
        }

        @Override
        public IFile[] getFilesToOpen() {
            if (primaryRecipeFile != null && primaryRecipeFile.exists()) {
                return new IFile[] { primaryRecipeFile };
            }
            return new IFile[0];
        }

        public IProject getCreatedProject() {
            return createdProject;
        }
    }
}
