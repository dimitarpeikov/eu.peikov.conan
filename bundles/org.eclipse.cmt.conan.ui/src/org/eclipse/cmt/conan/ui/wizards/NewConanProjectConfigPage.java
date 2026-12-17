package org.eclipse.cmt.conan.ui.wizards;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanNewTemplate;
import org.eclipse.cmt.conan.core.env.PythonEnvironment;
import org.eclipse.cmt.conan.core.preferences.ConanNewProjectDefaults;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceConstants;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.profile.ConanProfile;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.toolchain.CMakeGeneratorKind;
import org.eclipse.cmt.conan.core.toolchain.CompilerKind;
import org.eclipse.cmt.conan.core.toolchain.ToolchainConfig;
import org.eclipse.cmt.conan.ui.preferences.ConanNewProjectDefaultsPreferencePage;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.dialogs.PreferencesUtil;

public class NewConanProjectConfigPage extends WizardPage {

    private Combo templateCombo;
    private Label templateDescLabel;
    private Combo customTemplateCombo;
    private Button browseCustomTemplateBtn;
    private Text versionText;
    private Text extraDefinesText;
    private Button useConanNewCliCheck;
    private Combo targetCombo;
    private Combo envCombo;
    private Combo cmakeGenCombo;
    private Combo compilerCombo;
    private Combo buildTypeCombo;
    private Combo cppStdCombo;
    private Combo hostProfileCombo;
    private Combo buildProfileCombo;
    private Text outputFolderText;
    private Text dependenciesText;
    private Button generateProjectProfileCheck;
    private Button includeGTestCheck;
    private Button includeBenchmarkCheck;
    private Button addCdtNatureCheck;

    private final ConanNewTemplate initialTemplate;
    private List<BuildTarget> targets = List.of();
    private List<PythonEnvironment> environments = List.of();

    public NewConanProjectConfigPage() {
        this(ConanNewTemplate.CMAKE_EXE);
    }

    public NewConanProjectConfigPage(ConanNewTemplate initialTemplate) {
        super("conanConfigPage");
        this.initialTemplate = initialTemplate != null ? initialTemplate : ConanNewTemplate.CMAKE_EXE;
        setTitle("Conan 2.x Template & Toolchain Configuration");
        setDescription("Select any Conan 2.x `conan new` template (or custom template), build target, toolchain, and dependencies.");
        setPageComplete(this.initialTemplate != ConanNewTemplate.CUSTOM);
    }

    @Override
    public void createControl(Composite parent) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(3, false));

        new Label(container, SWT.NONE).setText("Conan Template (conan new):");
        templateCombo = new Combo(container, SWT.DROP_DOWN | SWT.READ_ONLY);
        templateCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        int initialIdx = 0;
        ConanNewTemplate[] values = ConanNewTemplate.values();
        for (int i = 0; i < values.length; i++) {
            templateCombo.add(values[i].getDisplayLabel());
            if (values[i] == initialTemplate) {
                initialIdx = i;
            }
        }
        templateCombo.select(initialIdx);

        new Label(container, SWT.NONE);
        templateDescLabel = new Label(container, SWT.WRAP);
        GridData descGd = new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1);
        descGd.widthHint = 480;
        templateDescLabel.setLayoutData(descGd);

        new Label(container, SWT.NONE).setText("Custom Template:");
        customTemplateCombo = new Combo(container, SWT.DROP_DOWN);
        customTemplateCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        populateUserTemplates();
        customTemplateCombo.addModifyListener(_ -> validatePage());
        browseCustomTemplateBtn = new Button(container, SWT.PUSH);
        browseCustomTemplateBtn.setText("Browse...");
        browseCustomTemplateBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> {
            DirectoryDialog dlg = new DirectoryDialog(getShell());
            dlg.setText("Select Custom Conan Template Directory");
            String dir = dlg.open();
            if (dir != null && !dir.isBlank()) {
                customTemplateCombo.setText(dir);
                validatePage();
            }
        }));

        new Label(container, SWT.NONE).setText("Package Version / Defines:");
        Composite verRow = new Composite(container, SWT.NONE);
        verRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        GridLayout verLayout = new GridLayout(2, false);
        verLayout.marginWidth = 0;
        verLayout.marginHeight = 0;
        verRow.setLayout(verLayout);
        versionText = new Text(verRow, SWT.BORDER);
        GridData verGd = new GridData(SWT.FILL, SWT.CENTER, false, false);
        verGd.widthHint = 100;
        versionText.setLayoutData(verGd);
        String defaultVer = ConanNewProjectDefaults.getDefaultVersion();
        versionText.setText(defaultVer);
        extraDefinesText = new Text(verRow, SWT.BORDER);
        extraDefinesText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        extraDefinesText.setMessage("Extra -d defines, e.g. target=1.0.0, license=MIT");
        Button defaultsBtn = new Button(container, SWT.PUSH);
        defaultsBtn.setText("Defaults...");
        defaultsBtn.setToolTipText("Configure default recipe properties (license, author, version, url, ...) applied to new projects");
        defaultsBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> {
            String prevDefault = ConanNewProjectDefaults.getDefaultVersion();
            PreferencesUtil.createPreferenceDialogOn(
                    getShell(),
                    ConanNewProjectDefaultsPreferencePage.PAGE_ID,
                    null,
                    null).open();
            String nextDefault = ConanNewProjectDefaults.getDefaultVersion();
            if (versionText != null && !versionText.isDisposed()
                    && (versionText.getText().isBlank() || versionText.getText().trim().equals(prevDefault))) {
                versionText.setText(nextDefault);
            }
        }));

        new Label(container, SWT.NONE);
        useConanNewCliCheck = new Button(container, SWT.CHECK);
        useConanNewCliCheck.setText("Generate project using Conan 2.x CLI (`conan new <template>`) when available");
        useConanNewCliCheck.setSelection(true);
        useConanNewCliCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        new Label(container, SWT.NONE).setText("Build Target (Local / SSH):");
        targetCombo = new Combo(container, SWT.DROP_DOWN | SWT.READ_ONLY);
        targetCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        Button manageTargetsBtn = new Button(container, SWT.PUSH);
        manageTargetsBtn.setText("SSH Targets...");
        manageTargetsBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> {
            PreferencesUtil.createPreferenceDialogOn(
                    getShell(),
                    "org.eclipse.cmt.conan.ui.preferences.targets",
                    null,
                    null).open();
            populateTargets();
        }));
        populateTargets();

        new Label(container, SWT.NONE).setText("Python / Conan venv:");
        envCombo = new Combo(container, SWT.DROP_DOWN | SWT.READ_ONLY);
        envCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        Button manageEnvBtn = new Button(container, SWT.PUSH);
        manageEnvBtn.setText("Venvs...");
        manageEnvBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> {
            PreferencesUtil.createPreferenceDialogOn(
                    getShell(),
                    "org.eclipse.cmt.conan.ui.preferences.pythonVenv",
                    null,
                    null).open();
            populateEnvironments();
        }));
        populateEnvironments();

        new Label(container, SWT.NONE).setText("CMake Generator / Build:");
        Composite tcRow1 = new Composite(container, SWT.NONE);
        tcRow1.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        tcRow1.setLayout(new GridLayout(2, true));
        cmakeGenCombo = new Combo(tcRow1, SWT.DROP_DOWN | SWT.READ_ONLY);
        cmakeGenCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        for (CMakeGeneratorKind k : CMakeGeneratorKind.values()) {
            cmakeGenCombo.add(k.getCmakeName());
        }
        cmakeGenCombo.select(0);
        buildTypeCombo = new Combo(tcRow1, SWT.DROP_DOWN);
        buildTypeCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        buildTypeCombo.setItems("Debug", "Release", "RelWithDebInfo");
        buildTypeCombo.setText("Debug");

        new Label(container, SWT.NONE).setText("Compiler / C++ Standard:");
        Composite tcRow2 = new Composite(container, SWT.NONE);
        tcRow2.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        tcRow2.setLayout(new GridLayout(2, true));
        compilerCombo = new Combo(tcRow2, SWT.DROP_DOWN | SWT.READ_ONLY);
        compilerCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        compilerCombo.setItems("gcc", "clang");
        compilerCombo.select(0);
        cppStdCombo = new Combo(tcRow2, SWT.DROP_DOWN);
        cppStdCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        cppStdCombo.setItems("gnu17", "17", "gnu20", "20", "gnu23", "23");
        cppStdCombo.setText("gnu20");

        new Label(container, SWT.NONE).setText("Host / Build Profiles:");
        Composite profRow = new Composite(container, SWT.NONE);
        profRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        profRow.setLayout(new GridLayout(2, true));
        hostProfileCombo = new Combo(profRow, SWT.DROP_DOWN);
        hostProfileCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        buildProfileCombo = new Combo(profRow, SWT.DROP_DOWN);
        buildProfileCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        populateProfiles();

        new Label(container, SWT.NONE).setText("Output Folder:");
        outputFolderText = new Text(container, SWT.BORDER);
        outputFolderText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        outputFolderText.setText("build");

        Label depsLabel = new Label(container, SWT.NONE);
        depsLabel.setText("Initial Dependencies\n(one per line):");
        depsLabel.setLayoutData(new GridData(SWT.BEGINNING, SWT.TOP, false, false));
        dependenciesText = new Text(container, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL);
        GridData gd = new GridData(SWT.FILL, SWT.FILL, true, true, 2, 1);
        gd.heightHint = 65;
        dependenciesText.setLayoutData(gd);
        dependenciesText.setText("fmt/11.0.2\n");

        new Label(container, SWT.NONE);
        generateProjectProfileCheck = new Button(container, SWT.CHECK);
        generateProjectProfileCheck.setText("Generate matching .conan/profiles/ profile for Ninja + GCC/Clang");
        generateProjectProfileCheck.setSelection(true);
        generateProjectProfileCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        new Label(container, SWT.NONE);
        includeGTestCheck = new Button(container, SWT.CHECK);
        includeGTestCheck.setText("Scaffold CMake test_package/ with GoogleTest + GMock (gtest/1.15.0)");
        includeGTestCheck.setSelection(true);
        includeGTestCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        new Label(container, SWT.NONE);
        includeBenchmarkCheck = new Button(container, SWT.CHECK);
        includeBenchmarkCheck.setText("Include Google Benchmark (benchmark/1.9.0) in CMake test_package/");
        includeBenchmarkCheck.setSelection(true);
        includeBenchmarkCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        new Label(container, SWT.NONE);
        addCdtNatureCheck = new Button(container, SWT.CHECK);
        addCdtNatureCheck.setText("Add Eclipse CDT C++ nature (when CDT is installed)");
        addCdtNatureCheck.setSelection(true);
        addCdtNatureCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        templateCombo.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> updateTemplateUiState()));
        updateTemplateUiState();

        setControl(container);
    }

    private void populateUserTemplates() {
        customTemplateCombo.removeAll();
        String conanHomeStr = ConanPreferenceStore.getGlobalPreferences()
                .get(ConanPreferenceConstants.PREF_CONAN_HOME, "");
        Path conanHome = conanHomeStr.isBlank()
                ? Path.of(System.getProperty("user.home"), ".conan2")
                : Path.of(conanHomeStr);
        for (String name : ConanNewTemplate.discoverUserTemplates(conanHome)) {
            customTemplateCombo.add(name);
        }
    }

    private void updateTemplateUiState() {
        ConanNewTemplate tpl = getSelectedTemplate();
        templateDescLabel.setText(tpl.getDescription());

        boolean isCustom = tpl == ConanNewTemplate.CUSTOM;
        customTemplateCombo.setEnabled(isCustom);
        browseCustomTemplateBtn.setEnabled(isCustom);

        versionText.setEnabled(tpl.acceptsNameVersion());
        extraDefinesText.setEnabled(tpl.isConanNewBacked());
        useConanNewCliCheck.setEnabled(tpl.isConanNewBacked());
        if (!tpl.isConanNewBacked()) {
            useConanNewCliCheck.setSelection(false);
        } else {
            useConanNewCliCheck.setSelection(true);
        }

        if (tpl == ConanNewTemplate.ALIAS && extraDefinesText.getText().isBlank()) {
            extraDefinesText.setText("target=1.0.0");
        } else if (tpl != ConanNewTemplate.ALIAS && "target=1.0.0".equals(extraDefinesText.getText().trim())) {
            extraDefinesText.setText("");
        }

        boolean allowCmakeTestOverlay = tpl.supportsTestPackage() && tpl.isCmakeBased();
        includeGTestCheck.setEnabled(allowCmakeTestOverlay);
        includeBenchmarkCheck.setEnabled(allowCmakeTestOverlay);
        if (!allowCmakeTestOverlay) {
            includeGTestCheck.setSelection(false);
            includeBenchmarkCheck.setSelection(false);
        } else if (!includeGTestCheck.getSelection() && !includeBenchmarkCheck.getSelection()) {
            includeGTestCheck.setSelection(true);
            includeBenchmarkCheck.setSelection(true);
        }

        templateDescLabel.getParent().layout(true, true);
        validatePage();
    }

    private void validatePage() {
        if (getSelectedTemplate() == ConanNewTemplate.CUSTOM && customTemplateCombo.getText().trim().isEmpty()) {
            setErrorMessage("Enter a custom template name from <CONAN_HOME>/templates/command/new/ or browse to a template folder.");
            setPageComplete(false);
            return;
        }
        setErrorMessage(null);
        setPageComplete(true);
    }

    private void populateTargets() {
        targetCombo.removeAll();
        targets = ConanCorePlugin.getDefault().getBuildTargetManager().getTargets();
        String activeId = ConanCorePlugin.getDefault().getBuildTargetManager().getActiveTargetId();
        int sel = 0;
        for (int i = 0; i < targets.size(); i++) {
            targetCombo.add(targets.get(i).toString());
            if (targets.get(i).getId().equals(activeId)) {
                sel = i;
            }
        }
        if (targetCombo.getItemCount() > 0) {
            targetCombo.select(sel);
        }
    }

    private void populateEnvironments() {
        envCombo.removeAll();
        envCombo.add("<Use Workspace Active Environment>");
        environments = ConanCorePlugin.getDefault().getVenvManager().getEnvironments();
        for (PythonEnvironment env : environments) {
            envCombo.add(env.toString());
        }
        envCombo.select(0);
    }

    private void populateProfiles() {
        List<ConanProfile> profiles = ConanCorePlugin.getDefault().getProfileManager().listGlobalProfiles();
        hostProfileCombo.add("default");
        buildProfileCombo.add("default");
        for (ConanProfile p : profiles) {
            if (!"default".equals(p.getName())) {
                hostProfileCombo.add(p.getName());
                buildProfileCombo.add(p.getName());
            }
        }
        hostProfileCombo.setText("default");
        buildProfileCombo.setText("default");
    }

    public ConanNewTemplate getSelectedTemplate() {
        if (templateCombo == null || templateCombo.isDisposed()) {
            return initialTemplate;
        }
        int idx = templateCombo.getSelectionIndex();
        return idx >= 0 && idx < ConanNewTemplate.values().length
                ? ConanNewTemplate.values()[idx]
                : initialTemplate;
    }

    public String getCustomTemplateRef() {
        if (customTemplateCombo == null || customTemplateCombo.isDisposed()) {
            return "";
        }
        return customTemplateCombo.getText().trim();
    }

    public String getPackageVersion() {
        String fallback = ConanNewProjectDefaults.getDefaultVersion();
        if (versionText == null || versionText.isDisposed()) {
            return fallback;
        }
        String v = versionText.getText().trim();
        return v.isEmpty() ? fallback : v;
    }

    public Map<String, String> getExtraDefines() {
        if (extraDefinesText == null || extraDefinesText.isDisposed()) {
            return initialTemplate == ConanNewTemplate.ALIAS ? Map.of("target", "1.0.0") : Map.of();
        }
        return ConanNewTemplate.parseExtraDefines(extraDefinesText.getText());
    }

    public boolean isUseConanNewCli() {
        if (useConanNewCliCheck == null || useConanNewCliCheck.isDisposed()) {
            return initialTemplate.isConanNewBacked();
        }
        return useConanNewCliCheck.getSelection();
    }

    public String getSelectedTargetId() {
        if (targetCombo == null || targetCombo.isDisposed()) {
            return ConanCorePlugin.getDefault().getBuildTargetManager().getActiveTargetId();
        }
        int idx = targetCombo.getSelectionIndex();
        if (idx >= 0 && idx < targets.size()) {
            return targets.get(idx).getId();
        }
        return BuildTarget.LOCAL_ID;
    }

    public String getSelectedEnvironmentId() {
        if (envCombo == null || envCombo.isDisposed()) {
            return "";
        }
        int idx = envCombo.getSelectionIndex();
        if (idx > 0 && idx - 1 < environments.size()) {
            return environments.get(idx - 1).getId();
        }
        return "";
    }

    public ToolchainConfig getToolchainConfig() {
        if (compilerCombo == null || compilerCombo.isDisposed()) {
            return ToolchainConfig.defaultConfig();
        }
        CompilerKind comp = CompilerKind.fromString(compilerCombo.getText());
        String defaultVer = comp == CompilerKind.CLANG ? "18" : "13";
        return new ToolchainConfig(
                comp,
                defaultVer,
                cppStdCombo.getText().trim(),
                buildTypeCombo.getText().trim(),
                CMakeGeneratorKind.fromString(cmakeGenCombo.getText()),
                "",
                "",
                true);
    }

    public String getHostProfile() {
        if (hostProfileCombo == null || hostProfileCombo.isDisposed()) {
            return ConanPreferenceConstants.DEFAULT_PROFILE;
        }
        return hostProfileCombo.getText().trim();
    }

    public String getBuildProfile() {
        if (buildProfileCombo == null || buildProfileCombo.isDisposed()) {
            return ConanPreferenceConstants.DEFAULT_PROFILE;
        }
        return buildProfileCombo.getText().trim();
    }

    public String getOutputFolder() {
        if (outputFolderText == null || outputFolderText.isDisposed()) {
            return ConanPreferenceConstants.DEFAULT_OUTPUT_FOLDER;
        }
        return outputFolderText.getText().trim();
    }

    public List<String> getDependencies() {
        if (dependenciesText == null || dependenciesText.isDisposed()) {
            return List.of("fmt/11.0.2");
        }
        return dependenciesText.getText().lines()
                .map(String::trim)
                .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                .toList();
    }

    public boolean isGenerateProjectProfile() {
        if (generateProjectProfileCheck == null || generateProjectProfileCheck.isDisposed()) {
            return true;
        }
        return generateProjectProfileCheck.getSelection();
    }

    public boolean isIncludeGTest() {
        if (includeGTestCheck == null || includeGTestCheck.isDisposed()) {
            return initialTemplate.supportsTestPackage() && initialTemplate.isCmakeBased();
        }
        return includeGTestCheck.isEnabled() && includeGTestCheck.getSelection();
    }

    public boolean isIncludeBenchmark() {
        if (includeBenchmarkCheck == null || includeBenchmarkCheck.isDisposed()) {
            return initialTemplate.supportsTestPackage() && initialTemplate.isCmakeBased();
        }
        return includeBenchmarkCheck.isEnabled() && includeBenchmarkCheck.getSelection();
    }

    public boolean isAddCdtNature() {
        if (addCdtNatureCheck == null || addCdtNatureCheck.isDisposed()) {
            return true;
        }
        return addCdtNatureCheck.getSelection();
    }

    public ConanProjectCreator.CreationRequest toCreationRequest(String projectName, IPath location) {
        return new ConanProjectCreator.CreationRequest(
                projectName,
                location,
                getSelectedTemplate(),
                getCustomTemplateRef(),
                getPackageVersion(),
                getExtraDefines(),
                isUseConanNewCli(),
                getSelectedTargetId(),
                getSelectedEnvironmentId(),
                getToolchainConfig(),
                getHostProfile(),
                getBuildProfile(),
                getOutputFolder(),
                getDependencies(),
                isGenerateProjectProfile(),
                isIncludeGTest(),
                isIncludeBenchmark(),
                isAddCdtNature());
    }
}
