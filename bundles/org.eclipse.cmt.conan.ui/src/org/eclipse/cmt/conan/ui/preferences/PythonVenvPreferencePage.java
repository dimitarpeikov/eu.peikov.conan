package org.eclipse.cmt.conan.ui.preferences;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.env.PythonEnvironment;
import org.eclipse.cmt.conan.core.env.PythonVenvManager;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.cmt.conan.ui.dialogs.CreateVenvDialog;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.preference.PreferencePage;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Table;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;

/**
 * Global preference page for managing Python installations and virtual environments (venv)
 * for Conan 2.x execution, including creating venvs and installing Conan via pip.
 */
public class PythonVenvPreferencePage extends PreferencePage implements IWorkbenchPreferencePage {

    private PythonVenvManager venvManager;
    private List<PythonEnvironment> environments = new ArrayList<>();
    private String activeEnvId = "";

    private TableViewer tableViewer;
    private Label statusLabel;

    @Override
    public void init(IWorkbench workbench) {
        this.venvManager = ConanCorePlugin.getDefault().getVenvManager();
        setDescription("Manage Python installations and virtual environments (venv) for Conan 2.x. "
                + "Python 3 and venv are required to run Conan in an isolated environment.");
    }

    @Override
    protected Control createContents(Composite parent) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(2, false));

        statusLabel = new Label(container, SWT.WRAP);
        statusLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        tableViewer = new TableViewer(container, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table table = tableViewer.getTable();
        table.setHeaderVisible(true);
        table.setLinesVisible(true);
        GridData gd = new GridData(SWT.FILL, SWT.FILL, true, true);
        gd.heightHint = 220;
        table.setLayoutData(gd);

        createColumn("Active", 60, env -> env.getId().equals(activeEnvId) ? "● Active" : "");
        createColumn("Name", 160, PythonEnvironment::getName);
        createColumn("Type", 65, env -> env.isVirtualEnv() ? "venv" : "system");
        createColumn("Python", 80, PythonEnvironment::getPythonVersion);
        createColumn("Conan", 90, env -> env.getConanVersion().isBlank() ? "Not installed" : env.getConanVersion());
        createColumn("Location", 240, env -> env.isVirtualEnv() ? env.getVenvRoot() : env.getPythonExecutable());

        tableViewer.setContentProvider(ArrayContentProvider.getInstance());

        Composite btnBar = new Composite(container, SWT.NONE);
        btnBar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, false, false));
        btnBar.setLayout(new GridLayout(1, false));

        addButton(btnBar, "Set Active", this::handleSetActive);
        addButton(btnBar, "Create New Venv...", this::handleCreateVenv);
        addButton(btnBar, "Install / Upgrade Conan", this::handleInstallConan);
        addButton(btnBar, "Add Existing Venv...", this::handleAddExistingVenv);
        addButton(btnBar, "Auto-Detect", this::handleAutoDetect);
        addButton(btnBar, "Remove", this::handleRemove);

        reloadData();
        return container;
    }

    private void createColumn(String title, int width, java.util.function.Function<PythonEnvironment, String> extractor) {
        TableViewerColumn col = new TableViewerColumn(tableViewer, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof PythonEnvironment env ? extractor.apply(env) : "";
            }
        });
    }

    private void addButton(Composite parent, String text, Runnable action) {
        Button btn = new Button(parent, SWT.PUSH);
        btn.setText(text);
        btn.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        btn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> action.run()));
    }

    private void reloadData() {
        environments = new ArrayList<>(venvManager.getEnvironments());
        activeEnvId = venvManager.getActiveEnvironmentId();
        tableViewer.setInput(environments);
        updateStatusBanner();
    }

    private void updateStatusBanner() {
        boolean hasPython = environments.stream().anyMatch(PythonEnvironment::hasValidPython);
        boolean hasVenvSupport = environments.stream()
                .filter(PythonEnvironment::hasValidPython)
                .anyMatch(e -> venvManager.isVenvModuleAvailable(e.getPythonExecutable()));
        boolean hasConan = environments.stream().anyMatch(PythonEnvironment::hasValidConan);

        StringBuilder sb = new StringBuilder("Dependency Check: ");
        sb.append(hasPython ? "[OK] Python found" : "[MISSING] Python 3 not found");
        sb.append(" | ");
        sb.append(hasVenvSupport ? "[OK] venv module ready" : "[WARN] python3-venv not detected");
        sb.append(" | ");
        sb.append(hasConan ? "[OK] Conan ready" : "[ACTION] Install Conan 2.x in a venv");
        statusLabel.setText(sb.toString());
    }

    private PythonEnvironment getSelected() {
        IStructuredSelection sel = tableViewer.getStructuredSelection();
        return sel.getFirstElement() instanceof PythonEnvironment env ? env : null;
    }

    private void handleSetActive() {
        PythonEnvironment sel = getSelected();
        if (sel != null) {
            activeEnvId = sel.getId();
            tableViewer.refresh();
        }
    }

    private void handleCreateVenv() {
        CreateVenvDialog dlg = new CreateVenvDialog(getShell(), environments);
        if (dlg.open() != Window.OK) {
            return;
        }
        String basePy = dlg.getBasePythonExecutable();
        Path target = dlg.getVenvPath();
        String name = dlg.getVenvName();
        boolean installConan = dlg.isInstallConan();

        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Create Python venv '" + name + "'", monitor -> {
            try {
                venvManager.createVenv(basePy, target, name, installConan, monitor);
                Display.getDefault().asyncExec(() -> {
                    if (!tableViewer.getTable().isDisposed()) {
                        reloadData();
                    }
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                Display.getDefault().asyncExec(() ->
                        MessageDialog.openError(getShell(), "Create Venv Failed", e.getMessage()));
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Create venv failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void handleInstallConan() {
        PythonEnvironment sel = getSelected();
        if (sel == null || !sel.isVirtualEnv() || sel.getVenvRoot().isBlank()) {
            MessageDialog.openInformation(getShell(), "Install Conan",
                    "Select a Python virtual environment (venv) row to install or upgrade Conan 2.x.");
            return;
        }
        Path venvRoot = Path.of(sel.getVenvRoot());
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Install/Upgrade Conan in " + sel.getName(), monitor -> {
            try {
                venvManager.installOrUpgradeConan(venvRoot, monitor);
                Display.getDefault().asyncExec(() -> {
                    if (!tableViewer.getTable().isDisposed()) {
                        reloadData();
                    }
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                Display.getDefault().asyncExec(() ->
                        MessageDialog.openError(getShell(), "Conan Install Failed", e.getMessage()));
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Conan pip install failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void handleAddExistingVenv() {
        DirectoryDialog dlg = new DirectoryDialog(getShell());
        dlg.setMessage("Select root directory of an existing Python virtual environment (containing bin/ or Scripts/)");
        String dir = dlg.open();
        if (dir == null) {
            return;
        }
        Path path = Path.of(dir);
        venvManager.inspectVenv(path, "Venv (" + path.getFileName() + ")").ifPresentOrElse(env -> {
            environments.removeIf(e -> e.getPythonExecutable().equals(env.getPythonExecutable()));
            environments.add(env);
            if (activeEnvId.isBlank()) {
                activeEnvId = env.getId();
            }
            tableViewer.setInput(environments);
            updateStatusBanner();
        }, () -> MessageDialog.openWarning(getShell(), "Invalid Virtual Environment",
                "Could not find a Python executable under " + dir));
    }

    private void handleAutoDetect() {
        List<PythonEnvironment> discovered = venvManager.discoverEnvironments();
        for (PythonEnvironment env : discovered) {
            boolean exists = environments.stream()
                    .anyMatch(e -> e.getPythonExecutable().equals(env.getPythonExecutable()));
            if (!exists) {
                environments.add(env);
            }
        }
        tableViewer.setInput(environments);
        updateStatusBanner();
    }

    private void handleRemove() {
        PythonEnvironment sel = getSelected();
        if (sel != null) {
            environments.remove(sel);
            if (sel.getId().equals(activeEnvId)) {
                activeEnvId = environments.isEmpty() ? "" : environments.get(0).getId();
            }
            tableViewer.setInput(environments);
        }
    }

    @Override
    public boolean performOk() {
        venvManager.saveEnvironments(environments);
        venvManager.setActiveEnvironmentId(activeEnvId);
        return true;
    }
}
