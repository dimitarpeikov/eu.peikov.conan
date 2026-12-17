package org.eclipse.cmt.conan.ui.preferences;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.env.PythonEnvironment;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceConstants;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.toolchain.CMakeGeneratorKind;
import org.eclipse.cmt.conan.core.toolchain.ConanBuildMode;
import org.eclipse.cmt.conan.core.toolchain.ConanVersionBumpMode;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.jface.preference.PreferencePage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Spinner;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;

public class ConanMainPreferencePage extends PreferencePage implements IWorkbenchPreferencePage {

    private Text conanHomeText;
    private Combo buildModeCombo;
    private Combo versionBumpCombo;
    private Combo buildPolicyCombo;
    private Text outputFolderText;
    private Text hostProfileText;
    private Text buildProfileText;
    private Text extraArgsText;
    private Button autoInstallCheck;

    private Combo compilerCombo;
    private Text compilerVerText;
    private Combo cppStdCombo;
    private Combo buildTypeCombo;
    private Combo cmakeGenCombo;
    private Button runCmakeBuildCheck;
    private Button catalogAutoRefreshCheck;
    private Spinner catalogRefreshPeriodSpinner;
    private Label catalogLastRefreshLabel;

    @Override
    public void init(IWorkbench workbench) {
        setDescription("Global Conan 2.x C++ builder, CMake/Ninja/GCC/Clang toolchain, and workspace configuration.");
    }

    @Override
    protected Control createContents(Composite parent) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(3, false));

        Group envGroup = new Group(container, SWT.NONE);
        envGroup.setText("Active Environment & Build Target");
        envGroup.setLayout(new GridLayout(1, false));
        envGroup.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));

        Label envStatus = new Label(envGroup, SWT.WRAP);
        envStatus.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        PythonEnvironment active = ConanCorePlugin.getDefault().getVenvManager().getActiveEnvironment(null).orElse(null);
        BuildTarget activeTarget = ConanCorePlugin.getDefault().getBuildTargetManager().getEffectiveTarget(null);
        String envStr = active == null
                ? "None configured"
                : active.getName() + " (Python " + active.getPythonVersion() + ", Conan "
                        + (active.getConanVersion().isBlank() ? "missing" : active.getConanVersion()) + ")";
        envStatus.setText("Python/Conan: " + envStr + "\nBuild Target: " + activeTarget.toString());

        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();

        new Label(container, SWT.NONE).setText("CONAN_HOME (optional):");
        conanHomeText = new Text(container, SWT.BORDER);
        conanHomeText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        conanHomeText.setText(prefs.get(ConanPreferenceConstants.PREF_CONAN_HOME, ""));
        Button browseHome = new Button(container, SWT.PUSH);
        browseHome.setText("Browse...");
        browseHome.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
            DirectoryDialog dlg = new DirectoryDialog(getShell());
            String dir = dlg.open();
            if (dir != null) {
                conanHomeText.setText(dir);
            }
        }));

        new Label(container, SWT.NONE).setText("Default Host Profile:");
        hostProfileText = new Text(container, SWT.BORDER);
        hostProfileText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        hostProfileText.setText(prefs.get(ConanPreferenceConstants.PREF_DEFAULT_HOST_PROFILE,
                ConanPreferenceConstants.DEFAULT_PROFILE));

        new Label(container, SWT.NONE).setText("Default Build Profile:");
        buildProfileText = new Text(container, SWT.BORDER);
        buildProfileText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        buildProfileText.setText(prefs.get(ConanPreferenceConstants.PREF_DEFAULT_BUILD_PROFILE,
                ConanPreferenceConstants.DEFAULT_PROFILE));

        new Label(container, SWT.NONE).setText("Default Build Mode (Ctrl-B):");
        buildModeCombo = new Combo(container, SWT.DROP_DOWN | SWT.READ_ONLY);
        buildModeCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        for (ConanBuildMode mode : ConanBuildMode.values()) {
            buildModeCombo.add(mode.getDisplayName());
        }
        ConanBuildMode savedMode = ConanBuildMode.fromString(prefs.get(
                ConanPreferenceConstants.PREF_DEFAULT_BUILD_MODE,
                ConanPreferenceConstants.DEFAULT_BUILD_MODE));
        buildModeCombo.setText(savedMode.getDisplayName());

        new Label(container, SWT.NONE).setText("Patch Version Auto-Increment:");
        versionBumpCombo = new Combo(container, SWT.DROP_DOWN | SWT.READ_ONLY);
        versionBumpCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        versionBumpCombo.setToolTipText(
                "Automatically increment the patch number in conanfile.py (e.g. 0.1.0 -> 0.1.1) on build and/or 'conan create'");
        for (ConanVersionBumpMode mode : ConanVersionBumpMode.values()) {
            versionBumpCombo.add(mode.getDisplayName());
        }
        ConanVersionBumpMode savedBump = ConanVersionBumpMode.fromString(prefs.get(
                ConanPreferenceConstants.PREF_DEFAULT_VERSION_BUMP_MODE,
                ConanPreferenceConstants.DEFAULT_VERSION_BUMP_MODE));
        versionBumpCombo.setText(savedBump.getDisplayName());

        new Label(container, SWT.NONE).setText("Default Build Policy (--build):");
        buildPolicyCombo = new Combo(container, SWT.DROP_DOWN);
        buildPolicyCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        buildPolicyCombo.setItems("missing", "never", "cascade", "outdated", "*");
        buildPolicyCombo.setText(prefs.get(ConanPreferenceConstants.PREF_DEFAULT_BUILD_POLICY,
                ConanPreferenceConstants.DEFAULT_BUILD_POLICY));

        new Label(container, SWT.NONE).setText("Default Output Folder:");
        outputFolderText = new Text(container, SWT.BORDER);
        outputFolderText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        outputFolderText.setText(prefs.get(ConanPreferenceConstants.PREF_DEFAULT_OUTPUT_FOLDER,
                ConanPreferenceConstants.DEFAULT_OUTPUT_FOLDER));

        new Label(container, SWT.NONE).setText("Extra CLI Arguments:");
        extraArgsText = new Text(container, SWT.BORDER);
        extraArgsText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        extraArgsText.setText(prefs.get(ConanPreferenceConstants.PREF_EXTRA_ARGS, ""));

        Group tcGroup = new Group(container, SWT.NONE);
        tcGroup.setText("Default CMake / Ninja / Compiler Toolchain");
        tcGroup.setLayout(new GridLayout(4, false));
        tcGroup.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));

        new Label(tcGroup, SWT.NONE).setText("CMake Generator:");
        cmakeGenCombo = new Combo(tcGroup, SWT.DROP_DOWN | SWT.READ_ONLY);
        cmakeGenCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        for (CMakeGeneratorKind k : CMakeGeneratorKind.values()) {
            cmakeGenCombo.add(k.getCmakeName());
        }
        cmakeGenCombo.setText(prefs.get(ConanPreferenceConstants.PREF_DEFAULT_CMAKE_GENERATOR, "Ninja"));

        new Label(tcGroup, SWT.NONE).setText("Build Type:");
        buildTypeCombo = new Combo(tcGroup, SWT.DROP_DOWN);
        buildTypeCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        buildTypeCombo.setItems("Debug", "Release", "RelWithDebInfo", "MinSizeRel");
        buildTypeCombo.setText(prefs.get(ConanPreferenceConstants.PREF_DEFAULT_BUILD_TYPE, "Debug"));

        new Label(tcGroup, SWT.NONE).setText("Compiler:");
        compilerCombo = new Combo(tcGroup, SWT.DROP_DOWN | SWT.READ_ONLY);
        compilerCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        compilerCombo.setItems("gcc", "clang");
        compilerCombo.setText(prefs.get(ConanPreferenceConstants.PREF_DEFAULT_COMPILER, "gcc"));

        new Label(tcGroup, SWT.NONE).setText("Version / C++ Std:");
        Composite verStd = new Composite(tcGroup, SWT.NONE);
        verStd.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        verStd.setLayout(new GridLayout(2, true));
        compilerVerText = new Text(verStd, SWT.BORDER);
        compilerVerText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        compilerVerText.setText(prefs.get(ConanPreferenceConstants.PREF_DEFAULT_COMPILER_VERSION, "13"));
        cppStdCombo = new Combo(verStd, SWT.DROP_DOWN);
        cppStdCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        cppStdCombo.setItems("gnu17", "17", "gnu20", "20", "gnu23", "23");
        cppStdCombo.setText(prefs.get(ConanPreferenceConstants.PREF_DEFAULT_CPPSTD, "gnu20"));

        autoInstallCheck = new Button(container, SWT.CHECK);
        autoInstallCheck.setText("Automatically run 'conan install' when recipe or profiles change");
        autoInstallCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));
        autoInstallCheck.setSelection(prefs.getBoolean(ConanPreferenceConstants.PREF_AUTO_INSTALL_ON_SAVE, true));

        runCmakeBuildCheck = new Button(container, SWT.CHECK);
        runCmakeBuildCheck.setText("Run CMake + Ninja build automatically after Conan install / C++ source changes");
        runCmakeBuildCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));
        runCmakeBuildCheck.setSelection(prefs.getBoolean(ConanPreferenceConstants.PREF_DEFAULT_RUN_CMAKE_BUILD, true));

        Group catalogGroup = new Group(container, SWT.NONE);
        catalogGroup.setText("Package Repository Catalog Updates");
        catalogGroup.setLayout(new GridLayout(3, false));
        catalogGroup.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));

        catalogAutoRefreshCheck = new Button(catalogGroup, SWT.CHECK);
        catalogAutoRefreshCheck.setText("Automatically collect Conan repository updates periodically");
        catalogAutoRefreshCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));
        boolean autoRefresh = prefs.getBoolean(ConanPreferenceConstants.PREF_CATALOG_AUTO_REFRESH_ENABLED, true);
        catalogAutoRefreshCheck.setSelection(autoRefresh);

        new Label(catalogGroup, SWT.NONE).setText("Refresh period (hours, 24 = once a day):");
        catalogRefreshPeriodSpinner = new Spinner(catalogGroup, SWT.BORDER);
        catalogRefreshPeriodSpinner.setMinimum(1);
        catalogRefreshPeriodSpinner.setMaximum(720);
        catalogRefreshPeriodSpinner.setIncrement(1);
        catalogRefreshPeriodSpinner.setPageIncrement(24);
        catalogRefreshPeriodSpinner.setSelection(prefs.getInt(
                ConanPreferenceConstants.PREF_CATALOG_REFRESH_PERIOD_HOURS,
                ConanPreferenceConstants.DEFAULT_CATALOG_REFRESH_PERIOD_HOURS));
        catalogRefreshPeriodSpinner.setEnabled(autoRefresh);
        catalogAutoRefreshCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(
                e -> catalogRefreshPeriodSpinner.setEnabled(catalogAutoRefreshCheck.getSelection())));

        Button refreshNowBtn = new Button(catalogGroup, SWT.PUSH);
        refreshNowBtn.setText("Refresh Now");
        refreshNowBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
            ConanPackageCatalogService catalog = ConanCorePlugin.getDefault().getPackageCatalogService();
            if (catalog != null) {
                refreshNowBtn.setEnabled(false);
                catalogLastRefreshLabel.setText("Refreshing Conan repositories...");
                Job job = Job.create("Refreshing Conan package catalog", monitor -> {
                    catalog.refreshAll(monitor);
                    Display.getDefault().asyncExec(() -> {
                        if (!refreshNowBtn.isDisposed()) {
                            refreshNowBtn.setEnabled(true);
                            updateLastRefreshLabel();
                        }
                    });
                    return Status.OK_STATUS;
                });
                job.setUser(true);
                job.schedule();
            }
        }));

        catalogLastRefreshLabel = new Label(catalogGroup, SWT.NONE);
        catalogLastRefreshLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));
        updateLastRefreshLabel();

        return container;
    }

    private void updateLastRefreshLabel() {
        ConanPackageCatalogService catalog = ConanCorePlugin.getDefault().getPackageCatalogService();
        long ts = catalog != null ? catalog.getLastRefreshEpochMs() : 0L;
        if (ts <= 0L) {
            catalogLastRefreshLabel.setText("Last repository refresh: Never");
        } else {
            String formatted = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                    .withZone(ZoneId.systemDefault())
                    .format(Instant.ofEpochMilli(ts));
            catalogLastRefreshLabel.setText("Last repository refresh: " + formatted);
        }
    }

    @Override
    protected void performDefaults() {
        conanHomeText.setText("");
        hostProfileText.setText(ConanPreferenceConstants.DEFAULT_PROFILE);
        buildProfileText.setText(ConanPreferenceConstants.DEFAULT_PROFILE);
        buildModeCombo.setText(ConanBuildMode.CONAN_BUILD.getDisplayName());
        versionBumpCombo.setText(ConanVersionBumpMode.OFF.getDisplayName());
        buildPolicyCombo.setText(ConanPreferenceConstants.DEFAULT_BUILD_POLICY);
        outputFolderText.setText(ConanPreferenceConstants.DEFAULT_OUTPUT_FOLDER);
        extraArgsText.setText("");
        cmakeGenCombo.setText("Ninja");
        buildTypeCombo.setText("Debug");
        compilerCombo.setText("gcc");
        compilerVerText.setText("13");
        cppStdCombo.setText("gnu20");
        autoInstallCheck.setSelection(true);
        runCmakeBuildCheck.setSelection(true);
        catalogAutoRefreshCheck.setSelection(true);
        catalogRefreshPeriodSpinner.setSelection(ConanPreferenceConstants.DEFAULT_CATALOG_REFRESH_PERIOD_HOURS);
        catalogRefreshPeriodSpinner.setEnabled(true);
        super.performDefaults();
    }

    @Override
    public boolean performOk() {
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        prefs.put(ConanPreferenceConstants.PREF_CONAN_HOME, conanHomeText.getText().trim());
        prefs.put(ConanPreferenceConstants.PREF_DEFAULT_HOST_PROFILE, hostProfileText.getText().trim());
        prefs.put(ConanPreferenceConstants.PREF_DEFAULT_BUILD_PROFILE, buildProfileText.getText().trim());
        prefs.put(ConanPreferenceConstants.PREF_DEFAULT_BUILD_MODE,
                ConanBuildMode.fromString(buildModeCombo.getText()).getId());
        prefs.put(ConanPreferenceConstants.PREF_DEFAULT_VERSION_BUMP_MODE,
                ConanVersionBumpMode.fromString(versionBumpCombo.getText()).getId());
        prefs.put(ConanPreferenceConstants.PREF_DEFAULT_BUILD_POLICY, buildPolicyCombo.getText().trim());
        prefs.put(ConanPreferenceConstants.PREF_DEFAULT_OUTPUT_FOLDER, outputFolderText.getText().trim());
        prefs.put(ConanPreferenceConstants.PREF_EXTRA_ARGS, extraArgsText.getText().trim());
        prefs.put(ConanPreferenceConstants.PREF_DEFAULT_CMAKE_GENERATOR, cmakeGenCombo.getText().trim());
        prefs.put(ConanPreferenceConstants.PREF_DEFAULT_BUILD_TYPE, buildTypeCombo.getText().trim());
        prefs.put(ConanPreferenceConstants.PREF_DEFAULT_COMPILER, compilerCombo.getText().trim());
        prefs.put(ConanPreferenceConstants.PREF_DEFAULT_COMPILER_VERSION, compilerVerText.getText().trim());
        prefs.put(ConanPreferenceConstants.PREF_DEFAULT_CPPSTD, cppStdCombo.getText().trim());
        prefs.putBoolean(ConanPreferenceConstants.PREF_AUTO_INSTALL_ON_SAVE, autoInstallCheck.getSelection());
        prefs.putBoolean(ConanPreferenceConstants.PREF_DEFAULT_RUN_CMAKE_BUILD, runCmakeBuildCheck.getSelection());
        prefs.putBoolean(ConanPreferenceConstants.PREF_CATALOG_AUTO_REFRESH_ENABLED, catalogAutoRefreshCheck.getSelection());
        prefs.putInt(ConanPreferenceConstants.PREF_CATALOG_REFRESH_PERIOD_HOURS, catalogRefreshPeriodSpinner.getSelection());
        ConanPreferenceStore.flush(prefs);
        ConanPackageCatalogService catalog = ConanCorePlugin.getDefault().getPackageCatalogService();
        if (catalog != null) {
            catalog.reschedulePeriodicRefresh();
        }
        return true;
    }
}
