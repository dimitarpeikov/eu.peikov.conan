package org.eclipse.cmt.conan.ui.preferences;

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
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.InputDialog;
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
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Table;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;

public class ConanRemotesPreferencePage extends PreferencePage implements IWorkbenchPreferencePage {

    private ConanRemoteManager remoteManager;
    private ConanPublishService publishService;
    private LocalConanRegistryService localRegistryService;
    private List<ConanRemote> remotes = new ArrayList<>();
    private TableViewer tableViewer;
    private Label localServerStatusLabel;
    private Button toggleLocalServerBtn;

    @Override
    public void init(IWorkbench workbench) {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        this.remoteManager = core.getRemoteManager();
        this.publishService = core.getPublishService();
        this.localRegistryService = core.getLocalRegistryService();
        setDescription("Configure Conan 2.x remote registries: ConanCenter, Local Conan Registry (conan_server), "
                + "Sonatype Nexus 3, or Artifactory for consuming and pushing packages.");
    }

    @Override
    protected Control createContents(Composite parent) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(2, false));

        localServerStatusLabel = new Label(container, SWT.NONE);
        localServerStatusLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        tableViewer = new TableViewer(container, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table table = tableViewer.getTable();
        table.setHeaderVisible(true);
        table.setLinesVisible(true);
        GridData gd = new GridData(SWT.FILL, SWT.FILL, true, true);
        gd.heightHint = 220;
        table.setLayoutData(gd);

        createColumn("Name", 115, ConanRemote::getName);
        createColumn("Type", 130, r -> r.getRegistryType().getDisplayName());
        createColumn("URL", 230, ConanRemote::getUrl);
        createColumn("Push", 50, r -> r.isAllowPush() ? "Yes" : "No");
        createColumn("User", 80, ConanRemote::getUsername);
        createColumn("SSL", 45, r -> r.isVerifySsl() ? "Yes" : "No");
        createColumn("Enabled", 65, r -> r.isEnabled() ? "On" : "Off");

        tableViewer.setContentProvider(ArrayContentProvider.getInstance());
        remotes = new ArrayList<>(remoteManager.getGlobalRemotes());
        tableViewer.setInput(remotes);

        Composite btnBar = new Composite(container, SWT.NONE);
        btnBar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, false, false));
        btnBar.setLayout(new GridLayout(1, false));

        addBtn(btnBar, "Add Remote...", this::handleAdd);
        addBtn(btnBar, "Add Nexus 3...", this::handleAddNexus);
        addBtn(btnBar, "Add Local Registry", this::handleAddLocalRegistry);
        addBtn(btnBar, "Edit...", this::handleEdit);
        addBtn(btnBar, "Toggle Enable", this::handleToggle);
        addBtn(btnBar, "Login / Test Auth...", this::handleLogin);
        addBtn(btnBar, "Browse Packages...", this::handleBrowsePackages);
        addBtn(btnBar, "Remove", this::handleRemove);
        toggleLocalServerBtn = addBtn(btnBar, "Start Local conan_server", this::handleToggleLocalServer);
        addBtn(btnBar, "Import from Conan CLI", this::handleImportFromCli);
        addBtn(btnBar, "Sync to Conan CLI", this::handleSyncToCli);

        updateLocalServerStatus();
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

    private Button addBtn(Composite parent, String text, Runnable action) {
        Button b = new Button(parent, SWT.PUSH);
        b.setText(text);
        b.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        b.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> action.run()));
        return b;
    }

    private void updateLocalServerStatus() {
        boolean running = localRegistryService.isRunning();
        localServerStatusLabel.setText(running
                ? "Local Conan Registry (conan_server): RUNNING on http://"
                        + localRegistryService.getActiveHost() + ":" + localRegistryService.getActivePort()
                : "Local Conan Registry (conan_server): stopped");
        toggleLocalServerBtn.setText(running ? "Stop Local conan_server" : "Start Local conan_server");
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

        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Authenticating to " + sel.getName(), monitor -> {
            try {
                ConanCommandResult res = publishService.loginRemote(null, sel, username, password, monitor);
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

    private void handleBrowsePackages() {
        ConanRemote sel = getSelected();
        if (sel == null) {
            MessageDialog.openInformation(getShell(), "Browse Remote Packages", "Select a remote registry first.");
            return;
        }
        InputDialog patternDlg = new InputDialog(
                getShell(),
                "Browse Packages in " + sel.getName(),
                "Package query pattern (e.g. */*, mylib/*):",
                "*/*",
                null);
        if (patternDlg.open() != Window.OK) {
            return;
        }
        String pattern = patternDlg.getValue().trim();
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Listing packages in " + sel.getName(), monitor -> {
            try {
                List<String> refs = publishService.listRemotePackageReferences(null, sel, pattern, monitor);
                Display.getDefault().asyncExec(() -> {
                    if (refs.isEmpty()) {
                        MessageDialog.openInformation(getShell(), "Remote Packages (" + sel.getName() + ")",
                                "No packages matching '" + pattern + "' found in '" + sel.getName() + "'.");
                    } else {
                        String body = refs.size() <= 40
                                ? String.join("\n", refs)
                                : String.join("\n", refs.subList(0, 40)) + "\n... (" + refs.size() + " total)";
                        MessageDialog.openInformation(getShell(),
                                "Remote Packages in " + sel.getName() + " (" + refs.size() + ")",
                                body);
                    }
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                Display.getDefault().asyncExec(() ->
                        MessageDialog.openError(getShell(), "Browse Packages Failed", e.getMessage()));
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Browse packages failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void handleToggleLocalServer() {
        if (localRegistryService.isRunning()) {
            localRegistryService.stopLocalServer();
            updateLocalServerStatus();
            return;
        }
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Starting Local Conan Registry (conan_server)", monitor -> {
            try {
                localRegistryService.startLocalServer(
                        LocalConanRegistryService.DEFAULT_HOST,
                        LocalConanRegistryService.DEFAULT_PORT,
                        LocalConanRegistryService.DEFAULT_USER,
                        LocalConanRegistryService.DEFAULT_PASSWORD,
                        monitor);
                Display.getDefault().asyncExec(() -> {
                    if (!tableViewer.getTable().isDisposed()) {
                        boolean hasLocal = remotes.stream()
                                .anyMatch(r -> r.getRegistryType() == ConanRemote.RegistryType.LOCAL_CONAN_SERVER);
                        if (!hasLocal) {
                            remotes.add(ConanRemote.localConanServerPreset(
                                    LocalConanRegistryService.DEFAULT_HOST,
                                    LocalConanRegistryService.DEFAULT_PORT,
                                    LocalConanRegistryService.DEFAULT_USER));
                            tableViewer.setInput(remotes);
                        }
                        updateLocalServerStatus();
                    }
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                Display.getDefault().asyncExec(() ->
                        MessageDialog.openError(getShell(), "Local Conan Registry", e.getMessage()));
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Failed starting conan_server", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void handleRemove() {
        ConanRemote sel = getSelected();
        if (sel != null) {
            remotes.remove(sel);
            tableViewer.setInput(remotes);
        }
    }

    private void handleImportFromCli() {
        Job job = Job.create("Fetch Conan remotes", monitor -> {
            try {
                List<ConanRemote> fetched = remoteManager.fetchFromConanCli(null, monitor);
                Display.getDefault().asyncExec(() -> {
                    if (!tableViewer.getTable().isDisposed()) {
                        remotes = new ArrayList<>(fetched);
                        tableViewer.setInput(remotes);
                    }
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                Display.getDefault().asyncExec(() ->
                        MessageDialog.openError(getShell(), "Import Remotes Failed", e.getMessage()));
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Import remotes failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void handleSyncToCli() {
        List<ConanRemote> snapshot = new ArrayList<>(remotes);
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Sync remotes to Conan CLI", monitor -> {
            try {
                remoteManager.syncRemotesToConanCli(null, snapshot, monitor);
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

    @Override
    protected void performDefaults() {
        remotes = new ArrayList<>(List.of(ConanRemote.conanCenterDefault()));
        tableViewer.setInput(remotes);
        super.performDefaults();
    }

    @Override
    public boolean performOk() {
        remoteManager.saveGlobalRemotes(remotes);
        return true;
    }
}
