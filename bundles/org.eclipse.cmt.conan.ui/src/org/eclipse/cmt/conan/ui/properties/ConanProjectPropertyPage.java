package org.eclipse.cmt.conan.ui.properties;

import java.io.IOException;
import java.util.List;

import org.eclipse.cmt.conan.builder.ConanNatureHelper;
import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.env.PythonEnvironment;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.profile.ConanProfile;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.toolchain.CMakeGeneratorKind;
import org.eclipse.cmt.conan.core.toolchain.CompilerKind;
import org.eclipse.cmt.conan.core.toolchain.ConanBuildMode;
import org.eclipse.cmt.conan.core.toolchain.ConanVersionBumpMode;
import org.eclipse.cmt.conan.core.toolchain.ToolchainConfig;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.ui.dialogs.PropertyPage;

public class ConanProjectPropertyPage extends PropertyPage {

    private Button enableConanCheck;
    private Button useProjectSettingsCheck;
    private Combo targetCombo;
    private Text remoteDirText;
    private Combo envCombo;
    private Combo hostProfileCombo;
    private Combo buildProfileCombo;
    private Combo buildModeCombo;
    private Combo versionBumpCombo;
    private Combo buildPolicyCombo;
    private Text outputFolderText;
    private Text extraArgsText;
    private Combo cmakeGenCombo;
    private Combo compilerCombo;
    private Text compilerVerText;
    private Combo cppStdCombo;
    private Combo buildTypeCombo;
    private Button autoInstallCheck;
    private Button runCmakeBuildCheck;

    private List<BuildTarget> targets = List.of();
    private List<PythonEnvironment> environments = List.of();
    private List<ConanProfile> availableProfiles = List.of();
    private Composite settingsComposite;

    private IProject getProject() {
        return Adapters.adapt(getElement(), IProject.class);
    }

    @Override
    protected Control createContents(Composite parent) {
        IProject project = getProject();
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(1, false));

        enableConanCheck = new Button(container, SWT.CHECK);
        enableConanCheck.setText("Enable Conan C++ Nature and Incremental Builder on this project");
        enableConanCheck.setSelection(ConanNatureHelper.hasConanNature(project));

        useProjectSettingsCheck = new Button(container, SWT.CHECK);
        useProjectSettingsCheck.setText("Enable project-specific Conan & CMake/Ninja/SSH settings");

        settingsComposite = new Composite(container, SWT.NONE);
        settingsComposite.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        settingsComposite.setLayout(new GridLayout(2, false));

        ConanProjectConfig cfg = ConanPreferenceStore.loadProjectConfig(project);
        ToolchainConfig tc = cfg.toolchain() != null ? cfg.toolchain() : ToolchainConfig.defaultConfig();
        useProjectSettingsCheck.setSelection(cfg.useProjectSettings());

        // Execution Target (Local or SSH Remote)
        new Label(settingsComposite, SWT.NONE).setText("Build Target (Local / SSH):");
        targetCombo = new Combo(settingsComposite, SWT.DROP_DOWN | SWT.READ_ONLY);
        targetCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        targets = ConanCorePlugin.getDefault().getBuildTargetManager().getTargets();
        int selTarget = 0;
        for (int i = 0; i < targets.size(); i++) {
            targetCombo.add(targets.get(i).toString());
            if (targets.get(i).getId().equals(cfg.buildTargetId())) {
                selTarget = i;
            }
        }
        targetCombo.select(selTarget);

        new Label(settingsComposite, SWT.NONE).setText("Remote Project Dir (SSH):");
        remoteDirText = new Text(settingsComposite, SWT.BORDER);
        remoteDirText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        remoteDirText.setMessage("Default: <remoteWorkspaceRoot>/" + (project != null ? project.getName() : "project"));
        remoteDirText.setText(cfg.remoteProjectDir() != null ? cfg.remoteProjectDir() : "");

        new Label(settingsComposite, SWT.NONE).setText("Python / Conan venv (Local):");
        envCombo = new Combo(settingsComposite, SWT.DROP_DOWN | SWT.READ_ONLY);
        envCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        environments = ConanCorePlugin.getDefault().getVenvManager().getEnvironments();
        envCombo.add("<Workspace Active Environment>");
        int selectedEnvIdx = 0;
        for (int i = 0; i < environments.size(); i++) {
            PythonEnvironment env = environments.get(i);
            envCombo.add(env.toString());
            if (env.getId().equals(cfg.environmentId())) {
                selectedEnvIdx = i + 1;
            }
        }
        envCombo.select(selectedEnvIdx);

        // CMake / Ninja / GCC / Clang Toolchain row
        new Label(settingsComposite, SWT.NONE).setText("CMake Generator / Build Type:");
        Composite genRow = new Composite(settingsComposite, SWT.NONE);
        genRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        genRow.setLayout(new GridLayout(2, true));
        cmakeGenCombo = new Combo(genRow, SWT.DROP_DOWN | SWT.READ_ONLY);
        cmakeGenCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        for (CMakeGeneratorKind k : CMakeGeneratorKind.values()) {
            cmakeGenCombo.add(k.getCmakeName());
        }
        cmakeGenCombo.setText(tc.cmakeGenerator().getCmakeName());
        buildTypeCombo = new Combo(genRow, SWT.DROP_DOWN);
        buildTypeCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        buildTypeCombo.setItems("Debug", "Release", "RelWithDebInfo", "MinSizeRel");
        buildTypeCombo.setText(tc.buildType());

        new Label(settingsComposite, SWT.NONE).setText("Compiler / Version / C++ Std:");
        Composite compRow = new Composite(settingsComposite, SWT.NONE);
        compRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        compRow.setLayout(new GridLayout(4, false));
        compilerCombo = new Combo(compRow, SWT.DROP_DOWN | SWT.READ_ONLY);
        compilerCombo.setItems("gcc", "clang");
        compilerCombo.setText(tc.compiler().getConanName());
        compilerVerText = new Text(compRow, SWT.BORDER);
        compilerVerText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        compilerVerText.setText(tc.compilerVersion());
        cppStdCombo = new Combo(compRow, SWT.DROP_DOWN);
        cppStdCombo.setItems("gnu17", "17", "gnu20", "20", "gnu23", "23");
        cppStdCombo.setText(tc.cppStd());
        Button genProfileBtn = new Button(compRow, SWT.PUSH);
        genProfileBtn.setText("Generate Profile");
        genProfileBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> generateMatchingProfile()));

        availableProfiles = ConanCorePlugin.getDefault().getProfileManager().listAllAvailableProfiles(project);

        new Label(settingsComposite, SWT.NONE).setText("Host Profile (-pr:h):");
        hostProfileCombo = new Combo(settingsComposite, SWT.DROP_DOWN);
        hostProfileCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        populateProfiles(hostProfileCombo, cfg.hostProfile());

        new Label(settingsComposite, SWT.NONE).setText("Build Profile (-pr:b):");
        buildProfileCombo = new Combo(settingsComposite, SWT.DROP_DOWN);
        buildProfileCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        populateProfiles(buildProfileCombo, cfg.buildProfile());

        new Label(settingsComposite, SWT.NONE).setText("Build Mode (Ctrl-B / Project Build):");
        buildModeCombo = new Combo(settingsComposite, SWT.DROP_DOWN | SWT.READ_ONLY);
        buildModeCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        for (ConanBuildMode mode : ConanBuildMode.values()) {
            buildModeCombo.add(mode.getDisplayName());
        }
        buildModeCombo.setText((cfg.buildMode() != null ? cfg.buildMode() : ConanBuildMode.CONAN_BUILD).getDisplayName());

        new Label(settingsComposite, SWT.NONE).setText("Patch Version Auto-Increment:");
        versionBumpCombo = new Combo(settingsComposite, SWT.DROP_DOWN | SWT.READ_ONLY);
        versionBumpCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        versionBumpCombo.setToolTipText(
                "Automatically increment the patch number in conanfile.py (e.g. 0.1.0 -> 0.1.1) on build and/or 'conan create'");
        for (ConanVersionBumpMode mode : ConanVersionBumpMode.values()) {
            versionBumpCombo.add(mode.getDisplayName());
        }
        versionBumpCombo.setText((cfg.versionBumpMode() != null ? cfg.versionBumpMode() : ConanVersionBumpMode.OFF).getDisplayName());

        new Label(settingsComposite, SWT.NONE).setText("Build Policy (--build):");
        buildPolicyCombo = new Combo(settingsComposite, SWT.DROP_DOWN);
        buildPolicyCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        buildPolicyCombo.setItems("missing", "never", "cascade", "outdated", "*");
        buildPolicyCombo.setText(cfg.buildPolicy());

        new Label(settingsComposite, SWT.NONE).setText("Output Folder:");
        outputFolderText = new Text(settingsComposite, SWT.BORDER);
        outputFolderText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        outputFolderText.setText(cfg.outputFolder());

        new Label(settingsComposite, SWT.NONE).setText("Extra CLI Arguments:");
        extraArgsText = new Text(settingsComposite, SWT.BORDER);
        extraArgsText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        extraArgsText.setText(cfg.extraArgs());

        new Label(settingsComposite, SWT.NONE);
        autoInstallCheck = new Button(settingsComposite, SWT.CHECK);
        autoInstallCheck.setText("Run 'conan install' automatically when recipe/profile changes");
        autoInstallCheck.setSelection(cfg.autoInstall());

        new Label(settingsComposite, SWT.NONE);
        runCmakeBuildCheck = new Button(settingsComposite, SWT.CHECK);
        runCmakeBuildCheck.setText("Run CMake + Ninja build automatically on build/source changes");
        runCmakeBuildCheck.setSelection(tc.runCmakeBuild());

        useProjectSettingsCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(
                e -> updateSettingsEnabled(settingsComposite, useProjectSettingsCheck.getSelection())));
        updateSettingsEnabled(settingsComposite, cfg.useProjectSettings());

        Group wsGroup = new Group(container, SWT.NONE);
        wsGroup.setText("Workspace Conan Projects & Dependency Trees");
        wsGroup.setLayout(new GridLayout(1, false));
        GridData wsGd = new GridData(SWT.FILL, SWT.FILL, true, true);
        wsGd.heightHint = 120;
        wsGroup.setLayoutData(wsGd);

        Tree wsTree = new Tree(wsGroup, SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL);
        wsTree.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        for (ConanProjectModel model : ConanCorePlugin.getDefault().getWorkspaceManager().getAllModels()) {
            TreeItem projItem = new TreeItem(wsTree, SWT.NONE);
            projItem.setText(model.getProject().getName() + " (" + model.getPackageIdentifier() + ")");
            if (model.getDependencyRoot() != null) {
                populateTree(projItem, model.getDependencyRoot());
            }
            if (model.getProject().equals(project)) {
                projItem.setExpanded(true);
            }
        }

        return container;
    }

    private void generateMatchingProfile() {
        IProject project = getProject();
        if (project == null) {
            return;
        }
        ToolchainConfig tc = readToolchainFromUi();
        String profileName = tc.compiler().getConanName() + "-" + tc.buildType().toLowerCase() + "-ninja";
        try {
            ConanProfile created = ConanCorePlugin.getDefault().getProfileManager().saveProjectProfile(
                    project, profileName, tc.generateConan2Profile("Linux", "x86_64"));
            String ref = created.getCliReference();
            hostProfileCombo.add(ref);
            buildProfileCombo.add(ref);
            hostProfileCombo.setText(ref);
            buildProfileCombo.setText(ref);
            MessageDialog.openInformation(getShell(), "Profile Generated",
                    "Created project profile '.conan/profiles/" + profileName + "' configured for CMake + "
                            + tc.cmakeGenerator().getCmakeName() + " + " + tc.compiler().getConanName() + ".");
        } catch (IOException e) {
            MessageDialog.openError(getShell(), "Profile Generation Failed", e.getMessage());
        }
    }

    private ToolchainConfig readToolchainFromUi() {
        return new ToolchainConfig(
                CompilerKind.fromString(compilerCombo.getText()),
                compilerVerText.getText().trim(),
                cppStdCombo.getText().trim(),
                buildTypeCombo.getText().trim(),
                CMakeGeneratorKind.fromString(cmakeGenCombo.getText()),
                "",
                "",
                runCmakeBuildCheck.getSelection());
    }

    private void populateProfiles(Combo combo, String current) {
        combo.add("default");
        for (ConanProfile p : availableProfiles) {
            String ref = p.getCliReference();
            if (!"default".equals(ref)) {
                combo.add(ref);
            }
        }
        combo.setText(current != null && !current.isBlank() ? current : "default");
    }

    private void populateTree(TreeItem parent, org.eclipse.cmt.conan.core.model.ConanDependencyNode node) {
        for (var child : node.getChildren()) {
            TreeItem item = new TreeItem(parent, SWT.NONE);
            item.setText(child.toString() + " (" + child.getContext() + ")");
            populateTree(item, child);
        }
    }

    private void updateSettingsEnabled(Composite comp, boolean enabled) {
        for (Control c : comp.getChildren()) {
            c.setEnabled(enabled);
            if (c instanceof Composite child) {
                updateSettingsEnabled(child, enabled);
            }
        }
    }

    @Override
    public boolean performOk() {
        IProject project = getProject();
        if (project == null) {
            return true;
        }
        try {
            boolean wantConan = enableConanCheck.getSelection();
            boolean hasConan = ConanNatureHelper.hasConanNature(project);
            if (wantConan && !hasConan) {
                ConanNatureHelper.enableConan(project, true, null);
            } else if (!wantConan && hasConan) {
                ConanNatureHelper.disableConan(project, null);
            }
        } catch (CoreException e) {
            MessageDialog.openError(getShell(), "Conan Nature Error", e.getMessage());
            return false;
        }

        int envIdx = envCombo.getSelectionIndex();
        String envId = (envIdx > 0 && envIdx - 1 < environments.size())
                ? environments.get(envIdx - 1).getId()
                : "";

        int tIdx = targetCombo.getSelectionIndex();
        String targetId = (tIdx >= 0 && tIdx < targets.size())
                ? targets.get(tIdx).getId()
                : BuildTarget.LOCAL_ID;

        boolean useProjectRemotes = ConanCorePlugin.getDefault()
                .getRemoteManager().isProjectRemoteOverrideEnabled(project);

        ConanPreferenceStore.saveProjectConfig(project, new ConanProjectConfig(
                useProjectSettingsCheck.getSelection(),
                envId,
                hostProfileCombo.getText().trim(),
                buildProfileCombo.getText().trim(),
                buildPolicyCombo.getText().trim(),
                outputFolderText.getText().trim(),
                extraArgsText.getText().trim(),
                autoInstallCheck.getSelection(),
                useProjectRemotes,
                targetId,
                remoteDirText.getText().trim(),
                readToolchainFromUi(),
                ConanBuildMode.fromString(buildModeCombo.getText()),
                ConanVersionBumpMode.fromString(versionBumpCombo.getText())));

        ConanCorePlugin.getDefault().getWorkspaceManager().refreshLight();
        return true;
    }
}
