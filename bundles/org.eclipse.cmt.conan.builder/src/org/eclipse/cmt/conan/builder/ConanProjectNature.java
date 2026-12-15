package org.eclipse.cmt.conan.builder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.core.resources.ICommand;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IProjectDescription;
import org.eclipse.core.resources.IProjectNature;
import org.eclipse.core.runtime.CoreException;

/**
 * Project nature that installs the ConanIncrementalBuilder at the front of the project's build spec
 * so Conan dependencies and toolchains are generated before C/C++ compilation runs.
 */
public class ConanProjectNature implements IProjectNature {

    private IProject project;

    @Override
    public void configure() throws CoreException {
        IProjectDescription desc = project.getDescription();
        ICommand[] commands = desc.getBuildSpec();
        for (ICommand cmd : commands) {
            if (ConanBuilderPlugin.BUILDER_ID.equals(cmd.getBuilderName())) {
                return;
            }
        }
        ICommand conanCommand = desc.newCommand();
        conanCommand.setBuilderName(ConanBuilderPlugin.BUILDER_ID);

        List<ICommand> updated = new ArrayList<>();
        updated.add(conanCommand); // Run before CDT / CMake builders
        updated.addAll(Arrays.asList(commands));
        desc.setBuildSpec(updated.toArray(ICommand[]::new));
        project.setDescription(desc, null);
    }

    @Override
    public void deconfigure() throws CoreException {
        IProjectDescription desc = project.getDescription();
        ICommand[] commands = desc.getBuildSpec();
        List<ICommand> remaining = new ArrayList<>();
        for (ICommand cmd : commands) {
            if (!ConanBuilderPlugin.BUILDER_ID.equals(cmd.getBuilderName())) {
                remaining.add(cmd);
            }
        }
        if (remaining.size() != commands.length) {
            desc.setBuildSpec(remaining.toArray(ICommand[]::new));
            project.setDescription(desc, null);
        }
    }

    @Override
    public IProject getProject() {
        return project;
    }

    @Override
    public void setProject(IProject project) {
        this.project = project;
    }
}
