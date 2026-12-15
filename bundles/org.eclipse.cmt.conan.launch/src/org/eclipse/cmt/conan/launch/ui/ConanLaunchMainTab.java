package org.eclipse.cmt.conan.launch.ui;

import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.launch.ConanLaunchConstants;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.debug.core.ILaunchConfiguration;
import org.eclipse.debug.core.ILaunchConfigurationWorkingCopy;
import org.eclipse.debug.ui.AbstractLaunchConfigurationTab;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.ModifyListener;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;

public class ConanLaunchMainTab extends AbstractLaunchConfigurationTab {

    private Combo projectCombo;
    private Combo targetCombo;
    private Text executableText;
    private Text argsText;
    private Text workDirText;
    private Button buildBeforeLaunchCheck;

    private List<BuildTarget> targets = List.of();

    @Override
    public void createControl(Composite parent) {
        Composite c = new Composite(parent, SWT.NONE);
        c.setLayout(new GridLayout(2, false));
        setControl(c);

        ModifyListener dirty = e -> updateLaunchConfigurationDialog();

        new Label(c, SWT.NONE).setText("Conan Project:");
        projectCombo = new Combo(c, SWT.DROP_DOWN | SWT.READ_ONLY);
        projectCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        for (IProject p : ResourcesPlugin.getWorkspace().getRoot().getProjects()) {
            if (p.isOpen()) {
                projectCombo.add(p.getName());
            }
        }
        projectCombo.addModifyListener(dirty);

        new Label(c, SWT.NONE).setText("Execution Target (Local / SSH):");
        targetCombo = new Combo(c, SWT.DROP_DOWN | SWT.READ_ONLY);
        targetCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        targets = ConanCorePlugin.getDefault().getBuildTargetManager().getTargets();
        targetCombo.add("<Use Project Configured Target>");
        for (BuildTarget t : targets) {
            targetCombo.add(t.toString());
        }
        targetCombo.select(0);
        targetCombo.addModifyListener(dirty);

        new Label(c, SWT.NONE).setText("Executable Path (relative or absolute):");
        executableText = new Text(c, SWT.BORDER);
        executableText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        executableText.setMessage("e.g. build/myapp or build/Debug/myapp");
        executableText.addModifyListener(dirty);

        new Label(c, SWT.NONE).setText("Program Arguments:");
        argsText = new Text(c, SWT.BORDER);
        argsText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        argsText.addModifyListener(dirty);

        new Label(c, SWT.NONE).setText("Working Directory (optional):");
        workDirText = new Text(c, SWT.BORDER);
        workDirText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        workDirText.setMessage("Leave blank for project root (or remote project directory)");
        workDirText.addModifyListener(dirty);

        new Label(c, SWT.NONE);
        buildBeforeLaunchCheck = new Button(c, SWT.CHECK);
        buildBeforeLaunchCheck.setText("Run Conan install + CMake/Ninja build before launching");
        buildBeforeLaunchCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(
                e -> updateLaunchConfigurationDialog()));
    }

    @Override
    public void setDefaults(ILaunchConfigurationWorkingCopy configuration) {
        configuration.setAttribute(ConanLaunchConstants.ATTR_BUILD_BEFORE_LAUNCH, true);
        configuration.setAttribute(ConanLaunchConstants.ATTR_BUILD_TARGET_ID, "");
    }

    @Override
    public void initializeFrom(ILaunchConfiguration configuration) {
        try {
            String proj = configuration.getAttribute(ConanLaunchConstants.ATTR_PROJECT_NAME, "");
            projectCombo.setText(proj);

            String targetId = configuration.getAttribute(ConanLaunchConstants.ATTR_BUILD_TARGET_ID, "");
            int idx = 0;
            for (int i = 0; i < targets.size(); i++) {
                if (targets.get(i).getId().equals(targetId)) {
                    idx = i + 1;
                    break;
                }
            }
            targetCombo.select(idx);

            executableText.setText(configuration.getAttribute(ConanLaunchConstants.ATTR_EXECUTABLE_PATH, ""));
            argsText.setText(configuration.getAttribute(ConanLaunchConstants.ATTR_PROGRAM_ARGUMENTS, ""));
            workDirText.setText(configuration.getAttribute(ConanLaunchConstants.ATTR_WORKING_DIRECTORY, ""));
            buildBeforeLaunchCheck.setSelection(
                    configuration.getAttribute(ConanLaunchConstants.ATTR_BUILD_BEFORE_LAUNCH, true));
        } catch (CoreException ignored) {
        }
    }

    @Override
    public void performApply(ILaunchConfigurationWorkingCopy configuration) {
        configuration.setAttribute(ConanLaunchConstants.ATTR_PROJECT_NAME, projectCombo.getText().trim());
        int tIdx = targetCombo.getSelectionIndex();
        String targetId = (tIdx > 0 && tIdx - 1 < targets.size()) ? targets.get(tIdx - 1).getId() : "";
        configuration.setAttribute(ConanLaunchConstants.ATTR_BUILD_TARGET_ID, targetId);
        configuration.setAttribute(ConanLaunchConstants.ATTR_EXECUTABLE_PATH, executableText.getText().trim());
        configuration.setAttribute(ConanLaunchConstants.ATTR_PROGRAM_ARGUMENTS, argsText.getText().trim());
        configuration.setAttribute(ConanLaunchConstants.ATTR_WORKING_DIRECTORY, workDirText.getText().trim());
        configuration.setAttribute(ConanLaunchConstants.ATTR_BUILD_BEFORE_LAUNCH, buildBeforeLaunchCheck.getSelection());
    }

    @Override
    public boolean isValid(ILaunchConfiguration launchConfig) {
        setErrorMessage(null);
        if (projectCombo.getText().trim().isEmpty()) {
            setErrorMessage("Select a Conan C++ project.");
            return false;
        }
        return true;
    }

    @Override
    public String getName() {
        return "Main";
    }
}
