package org.eclipse.cmt.conan.ui.properties;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.remote.ConanPublishService;
import org.eclipse.cmt.conan.core.remote.ConanRemote;
import org.eclipse.cmt.conan.core.remote.ConanRemoteManager;
import org.eclipse.cmt.conan.core.remote.LocalConanRegistryService;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.cmt.conan.ui.dialogs.ConanRemoteDialog;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.dialogs.MessageDialog;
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
import org.eclipse.swt.widgets.Table;
import org.eclipse.ui.dialogs.PropertyPage;

public class ConanProjectRemotesPropertyPage extends PropertyPage {

    private ConanRemoteManager remoteManager;
    private ConanPublishService publishService;
    private Button overrideCheck;
    private TableViewer tableViewer;
    private Composite tableArea;
    private List<ConanRemote> remotes = new ArrayList<>();

    private IProject getProject() {
        return Adapters.adapt(getElement(), IProject.class);
    }

    @Override
    protected Control createContents(Composite parent) {
        IProject project = getProject();
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        remoteManager = core.getRemoteManager();
        publishService = core.getPublishService();

        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(1, false));

        overrideCheck = new Button(container, SWT.CHECK);
        overrideCheck.setText("Use project-specific Conan remote registries");
        boolean override = remoteManager.isProjectRemoteOverrideEnabled(project);
        overrideCheck.setSelection(override);

        tableArea = new Composite(container, SWT.NONE);
        tableArea.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        tableArea.setLayout(new GridLayout(2, false));

        tableViewer = new TableViewer(tableArea, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table table = tableViewer.getTable();
        table.setHeaderVisible(true);
        table.setLinesVisible(true);
        GridData gd = new GridData(SWT.FILL, SWT.FILL, true, true);
        gd.heightHint = 200;
        table.setLayoutData(gd);

        createColumn("Name", 110, ConanRemote::getName);
        createColumn("Type", 125, r -> r.getRegistryType().getDisplayName());
        createColumn("URL", 230, ConanRemote::getUrl);
        createColumn("Push", 50, r -> r.isAllowPush() ? "Yes" : "No");
        createColumn("SSL", 45, r -> r.isVerifySsl() ? "Yes" : "No");
        createColumn("Enabled", 60, r -> r.isEnabled() ? "On" : "Off");

        tableViewer.setContentProvider(ArrayContentProvider.getInstance());
        remotes = new ArrayList<>(remoteManager.getRawProjectRemotes(project));
        tableViewer.setInput(remotes);

        Composite btnBar = new Composite(tableArea, SWT.NONE);
        btnBar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, false, false));
        btnBar.setLayout(new GridLayout(1, false));

        addBtn(btnBar, "Add...", this::handleAdd);
        addBtn(btnBar, "Add Nexus 3...", this::handleAddNexus);
        addBtn(btnBar, "Add Local Registry", this::handleAddLocalRegistry);
        addBtn(btnBar, "Edit...", this::handleEdit);
        addBtn(btnBar, "Toggle Enable", this::handleToggle);
        addBtn(btnBar, "Login / Test Auth...", this::handleLogin);
        addBtn(btnBar, "Sync to Conan CLI", this::handleSyncToCli);
        addBtn(btnBar, "Remove", this::handleRemove);

        overrideCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(
                e -> setAreaEnabled(overrideCheck.getSelection())));
        setAreaEnabled(override);

        return container;
    }

    private void createColumn(String title, int width, java.util.function.Function<ConanRemote, String> fn) {
        TableViewerColumn col = new TableViewerColumn(tableViewer, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof ConanRemote r ? fn.apply(r) : "";
            }
        });
    }

    private void addBtn(Composite parent, String text, Runnable action) {
        Button b = new Button(parent, SWT.PUSH);
        b.setText(text);
        b.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        b.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> action.run()));
    }

    private void setAreaEnabled(boolean enabled) {
        tableViewer.getTable().setEnabled(enabled);
        for (Control c : tableArea.getChildren()) {
            if (c instanceof Composite comp) {
                for (Control child : comp.getChildren()) {
                    child.setEnabled(enabled);
                }
            }
        }
    }

    private ConanRemote getSelected() {
        return tableViewer.getStructuredSelection().getFirstElement() instanceof ConanRemote r ? r : null;
    }

    private void handleAdd() {
        ConanRemoteDialog dlg = new ConanRemoteDialog(getShell(), null);
        if (dlg.open() == Window.OK && dlg.getResult() != null) {
            remotes.add(dlg.getResult());
            tableViewer.setInput(remotes);
        }
    }

    private void handleAddNexus() {
        ConanRemote preset = ConanRemote.nexusPreset("nexus-conan", "https://nexus.example.com", "conan-hosted", "");
        ConanRemoteDialog dlg = new ConanRemoteDialog(getShell(), preset);
        if (dlg.open() == Window.OK && dlg.getResult() != null) {
            remotes.removeIf(r -> r.getName().equals(dlg.getResult().getName()));
            remotes.add(dlg.getResult());
            tableViewer.setInput(remotes);
        }
    }

    private void handleAddLocalRegistry() {
        ConanRemote local = ConanRemote.localConanServerPreset(
                LocalConanRegistryService.DEFAULT_HOST,
                LocalConanRegistryService.DEFAULT_PORT,
                LocalConanRegistryService.DEFAULT_USER);
        ConanRemoteDialog dlg = new ConanRemoteDialog(getShell(), local);
        if (dlg.open() == Window.OK && dlg.getResult() != null) {
            remotes.removeIf(r -> r.getName().equals(dlg.getResult().getName()));
            remotes.add(dlg.getResult());
            tableViewer.setInput(remotes);
        }
    }

    private void handleLogin() {
        ConanRemote sel = getSelected();
        if (sel == null) {
            MessageDialog.openInformation(getShell(), "Login to Remote", "Select a remote registry first.");
            return;
        }
        InputDialog userDlg = new InputDialog(getShell(), "Remote Registry Login (" + sel.getName() + ")",
                "Username for " + sel.getUrl() + ":", sel.getUsername(), null);
        if (userDlg.open() != Window.OK || userDlg.getValue().isBlank()) {
            return;
        }
        String username = userDlg.getValue().trim();
        InputDialog passDlg = new InputDialog(getShell(), "Remote Registry Password / Token",
                "Enter password or Nexus API token for '" + username + "':", "", null) {
            @Override
            protected int getInputTextStyle() {
                return SWT.SINGLE | SWT.BORDER | SWT.PASSWORD;
            }
        };
        if (passDlg.open() != Window.OK) {
            return;
        }
        String password = passDlg.getValue();
        sel.setUsername(username);
        tableViewer.refresh();

        IProject project = getProject();
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Authenticating to " + sel.getName(), monitor -> {
            try {
                ConanCommandResult res = publishService.loginRemote(project, sel, username, password, monitor);
                Display.getDefault().asyncExec(() -> {
                    if (res.isSuccess()) {
                        MessageDialog.openInformation(getShell(), "Login Succeeded",
                                "Successfully authenticated to '" + sel.getName() + "' as '" + username + "'.");
                    } else {
                        MessageDialog.openError(getShell(), "Login Failed",
                                "Authentication to '" + sel.getName() + "' failed. See Conan C++ Console.");
                    }
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                Display.getDefault().asyncExec(() ->
                        MessageDialog.openError(getShell(), "Login Error", e.getMessage()));
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Login failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void handleSyncToCli() {
        IProject project = getProject();
        List<ConanRemote> snapshot = new ArrayList<>(remotes);
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Sync project remotes to Conan CLI", monitor -> {
            try {
                remoteManager.syncRemotesToConanCli(project, snapshot, monitor);
                return Status.OK_STATUS;
            } catch (Exception e) {
                Display.getDefault().asyncExec(() ->
                        MessageDialog.openError(getShell(), "Sync Remotes Failed", e.getMessage()));
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Sync remotes failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void handleEdit() {
        ConanRemote sel = getSelected();
        if (sel == null) {
            return;
        }
        ConanRemoteDialog dlg = new ConanRemoteDialog(getShell(), sel);
        if (dlg.open() == Window.OK && dlg.getResult() != null) {
            int idx = remotes.indexOf(sel);
            if (idx >= 0) {
                remotes.set(idx, dlg.getResult());
                tableViewer.setInput(remotes);
            }
        }
    }

    private void handleToggle() {
        ConanRemote sel = getSelected();
        if (sel != null) {
            sel.setEnabled(!sel.isEnabled());
            tableViewer.refresh();
        }
    }

    private void handleRemove() {
        ConanRemote sel = getSelected();
        if (sel != null) {
            remotes.remove(sel);
            tableViewer.setInput(remotes);
        }
    }

    @Override
    public boolean performOk() {
        IProject project = getProject();
        if (project != null) {
            remoteManager.setProjectRemoteOverrideEnabled(project, overrideCheck.getSelection());
            remoteManager.saveProjectRemotes(project, remotes);
        }
        return true;
    }
}
