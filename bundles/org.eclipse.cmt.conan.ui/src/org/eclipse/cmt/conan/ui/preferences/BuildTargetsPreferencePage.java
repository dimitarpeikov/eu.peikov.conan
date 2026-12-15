package org.eclipse.cmt.conan.ui.preferences;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.target.BuildTargetManager;
import org.eclipse.cmt.conan.core.target.ToolchainProbeResult;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.cmt.conan.ui.dialogs.SshTargetDialog;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.preference.PreferencePage;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ColumnLabelProvider;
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
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;

/**
 * Preference page for managing Local and Remote SSH build targets (CMake, Ninja, GCC/Clang, Conan).
 */
public class BuildTargetsPreferencePage extends PreferencePage implements IWorkbenchPreferencePage {

    private BuildTargetManager targetManager;
    private List<BuildTarget> targets = new ArrayList<>();
    private String activeTargetId = BuildTarget.LOCAL_ID;

    private TableViewer tableViewer;
    private Text probeOutputText;

    @Override
    public void init(IWorkbench workbench) {
        this.targetManager = ConanCorePlugin.getDefault().getBuildTargetManager();
        setDescription("Configure Local and Remote SSH build machines for Conan 2.x, CMake, Ninja, GCC, and Clang.");
    }

    @Override
    protected Control createContents(Composite parent) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(2, false));

        tableViewer = new TableViewer(container, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table table = tableViewer.getTable();
        table.setHeaderVisible(true);
        table.setLinesVisible(true);
        GridData gd = new GridData(SWT.FILL, SWT.FILL, true, true);
        gd.heightHint = 170;
        table.setLayoutData(gd);

        createColumn("Active", 65, t -> t.getId().equals(activeTargetId) ? "● Active" : "");
        createColumn("Name", 145, BuildTarget::getName);
        createColumn("Type", 80, t -> t.isRemoteSsh() ? "SSH Remote" : "Local");
        createColumn("Destination", 170, t -> t.isRemoteSsh() ? t.getSshDestination() + ":" + t.getSshPort() : "localhost");
        createColumn("Sync", 100, t -> t.isRemoteSsh() ? t.getSyncStrategy().name() : "-");

        tableViewer.setContentProvider(ArrayContentProvider.getInstance());
        targets = new ArrayList<>(targetManager.getTargets());
        activeTargetId = targetManager.getActiveTargetId();
        tableViewer.setInput(targets);

        Composite btnBar = new Composite(container, SWT.NONE);
        btnBar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, false, false));
        btnBar.setLayout(new GridLayout(1, false));

        addBtn(btnBar, "Set Active", this::handleSetActive);
        addBtn(btnBar, "Add SSH Host...", this::handleAdd);
        addBtn(btnBar, "Edit...", this::handleEdit);
        addBtn(btnBar, "Remove", this::handleRemove);
        addBtn(btnBar, "Test & Probe Toolchain", this::handleProbe);
        addBtn(btnBar, "Setup Remote Venv + Conan", this::handleProvisionRemote);

        Group probeGroup = new Group(container, SWT.NONE);
        probeGroup.setText("Toolchain Probe Result (Python / Conan / CMake / Ninja / GCC / Clang / GDB / gdbserver)");
        probeGroup.setLayout(new GridLayout(1, false));
        GridData pgd = new GridData(SWT.FILL, SWT.FILL, true, false, 2, 1);
        pgd.heightHint = 125;
        probeGroup.setLayoutData(pgd);

        probeOutputText = new Text(probeGroup, SWT.BORDER | SWT.MULTI | SWT.READ_ONLY | SWT.V_SCROLL);
        probeOutputText.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        probeOutputText.setText("Select a Local or SSH target and click 'Test & Probe Toolchain' to inspect installed tools.");

        return container;
    }

    private void createColumn(String title, int width, java.util.function.Function<BuildTarget, String> fn) {
        TableViewerColumn col = new TableViewerColumn(tableViewer, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof BuildTarget t ? fn.apply(t) : "";
            }
        });
    }

    private void addBtn(Composite parent, String text, Runnable action) {
        Button b = new Button(parent, SWT.PUSH);
        b.setText(text);
        b.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        b.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> action.run()));
    }

    private BuildTarget getSelected() {
        return tableViewer.getStructuredSelection().getFirstElement() instanceof BuildTarget t ? t : null;
    }

    private void handleSetActive() {
        BuildTarget sel = getSelected();
        if (sel != null) {
            activeTargetId = sel.getId();
            tableViewer.refresh();
        }
    }

    private void handleAdd() {
        SshTargetDialog dlg = new SshTargetDialog(getShell(), null);
        if (dlg.open() == Window.OK && dlg.getResult() != null) {
            targets.add(dlg.getResult());
            tableViewer.setInput(targets);
        }
    }

    private void handleEdit() {
        BuildTarget sel = getSelected();
        if (sel == null || !sel.isRemoteSsh()) {
            MessageDialog.openInformation(getShell(), "Edit Target",
                    "Select an SSH Remote target to edit. Local Machine uses your local Python venv preferences.");
            return;
        }
        SshTargetDialog dlg = new SshTargetDialog(getShell(), sel);
        if (dlg.open() == Window.OK && dlg.getResult() != null) {
            int idx = targets.indexOf(sel);
            if (idx >= 0) {
                targets.set(idx, dlg.getResult());
                tableViewer.setInput(targets);
            }
        }
    }

    private void handleRemove() {
        BuildTarget sel = getSelected();
        if (sel == null || BuildTarget.LOCAL_ID.equals(sel.getId())) {
            return;
        }
        targets.remove(sel);
        if (sel.getId().equals(activeTargetId)) {
            activeTargetId = BuildTarget.LOCAL_ID;
        }
        tableViewer.setInput(targets);
    }

    private void handleProbe() {
        BuildTarget sel = getSelected();
        if (sel == null) {
            return;
        }
        probeOutputText.setText("Probing " + sel.getName() + "...");
        Job job = Job.create("Probing toolchain on " + sel.getName(), monitor -> {
            ToolchainProbeResult res = targetManager.probeToolchain(sel, monitor);
            Display.getDefault().asyncExec(() -> {
                if (!probeOutputText.isDisposed()) {
                    probeOutputText.setText(res.toSummary());
                }
            });
            return Status.OK_STATUS;
        });
        job.setUser(true);
        job.schedule();
    }

    private void handleProvisionRemote() {
        BuildTarget sel = getSelected();
        if (sel == null || !sel.isRemoteSsh()) {
            MessageDialog.openInformation(getShell(), "Setup Remote Venv",
                    "Select an SSH Remote target to create a Python venv and install Conan 2.x remotely.");
            return;
        }
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Provisioning Python venv + Conan 2.x on " + sel.getName(), monitor -> {
            try {
                ConanCommandResult res = targetManager.provisionRemoteVenvAndConan(sel, monitor);
                if (!res.isSuccess()) {
                    return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID,
                            "Remote provisioning failed: " + res.combinedOutput());
                }
                ToolchainProbeResult probe = targetManager.probeToolchain(sel, monitor);
                Display.getDefault().asyncExec(() -> {
                    if (!probeOutputText.isDisposed()) {
                        probeOutputText.setText("Remote venv + Conan provisioned!\n\n" + probe.toSummary());
                    }
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, e.getMessage(), e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    @Override
    public boolean performOk() {
        targetManager.saveTargets(targets);
        targetManager.setActiveTargetId(activeTargetId);
        return true;
    }
}
