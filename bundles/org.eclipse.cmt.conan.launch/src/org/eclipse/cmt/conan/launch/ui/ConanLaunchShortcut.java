package org.eclipse.cmt.conan.launch.ui;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.launch.ConanLaunchConstants;
import org.eclipse.cmt.conan.launch.ConanLaunchPlugin;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.debug.core.DebugPlugin;
import org.eclipse.debug.core.ILaunchConfiguration;
import org.eclipse.debug.core.ILaunchConfigurationType;
import org.eclipse.debug.core.ILaunchConfigurationWorkingCopy;
import org.eclipse.debug.core.ILaunchManager;
import org.eclipse.debug.ui.DebugUITools;
import org.eclipse.debug.ui.ILaunchShortcut;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IEditorPart;

/**
 * Supports right-click Run As / Debug As > Conan C++ Application (Local / Remote SSH).
 */
public class ConanLaunchShortcut implements ILaunchShortcut {

    @Override
    public void launch(ISelection selection, String mode) {
        if (selection instanceof IStructuredSelection structured && !structured.isEmpty()) {
            Object first = structured.getFirstElement();
            IResource res = Adapters.adapt(first, IResource.class);
            if (res != null && res.getProject() != null) {
                launchProject(res.getProject(), mode);
            }
        }
    }

    @Override
    public void launch(IEditorPart editor, String mode) {
        if (editor == null) {
            return;
        }
        IEditorInput input = editor.getEditorInput();
        IResource res = Adapters.adapt(input, IResource.class);
        if (res != null && res.getProject() != null) {
            launchProject(res.getProject(), mode);
        }
    }

    private void launchProject(IProject project, String mode) {
        try {
            ILaunchManager lm = DebugPlugin.getDefault().getLaunchManager();
            ILaunchConfigurationType type = lm.getLaunchConfigurationType(ConanLaunchPlugin.LAUNCH_TYPE_ID);
            if (type == null) {
                return;
            }
            for (ILaunchConfiguration existing : lm.getLaunchConfigurations(type)) {
                if (project.getName().equals(existing.getAttribute(ConanLaunchConstants.ATTR_PROJECT_NAME, ""))) {
                    DebugUITools.launch(existing, mode);
                    return;
                }
            }
            String configName = lm.generateLaunchConfigurationName(project.getName() + " (Conan C++)");
            ILaunchConfigurationWorkingCopy wc = type.newInstance(null, configName);
            wc.setAttribute(ConanLaunchConstants.ATTR_PROJECT_NAME, project.getName());
            wc.setAttribute(ConanLaunchConstants.ATTR_EXECUTABLE_PATH, "build/" + project.getName());
            wc.setAttribute(ConanLaunchConstants.ATTR_BUILD_BEFORE_LAUNCH, true);
            wc.setAttribute(ConanLaunchConstants.ATTR_GDB_EXECUTABLE, ConanLaunchConstants.DEFAULT_GDB);
            wc.setAttribute(ConanLaunchConstants.ATTR_GDBSERVER_EXECUTABLE, ConanLaunchConstants.DEFAULT_GDBSERVER);
            wc.setAttribute(ConanLaunchConstants.ATTR_GDBSERVER_PORT, ConanLaunchConstants.DEFAULT_GDB_PORT);
            wc.setAttribute(ConanLaunchConstants.ATTR_USE_SSH_TUNNEL, true);
            wc.setAttribute(ConanLaunchConstants.ATTR_LOCAL_TUNNEL_PORT, ConanLaunchConstants.DEFAULT_GDB_PORT);
            wc.setAttribute(ConanLaunchConstants.ATTR_FETCH_REMOTE_BINARY, true);
            wc.setAttribute(ConanLaunchConstants.ATTR_AUTO_SUBSTITUTE_PATH, true);
            wc.setAttribute(ConanLaunchConstants.ATTR_STOP_AT_MAIN, true);
            ILaunchConfiguration saved = wc.doSave();
            DebugUITools.launch(saved, mode);
        } catch (CoreException e) {
            ConanCorePlugin.logError("Failed to launch Conan C++ project " + project.getName(), e);
        }
    }
}
