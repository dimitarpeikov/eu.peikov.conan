package org.eclipse.cmt.conan.ui.dialogs;

import java.util.UUID;

import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Spinner;
import org.eclipse.swt.widgets.Text;

public class SshTargetDialog extends TitleAreaDialog {

    private final BuildTarget initial;

    private Text nameText;
    private Text hostText;
    private Spinner portSpinner;
    private Text userText;
    private Text identityText;
    private Text remoteWorkspaceText;
    private Text remoteVenvText;
    private Combo syncCombo;
    private Text extraSshText;

    private BuildTarget result;

    public SshTargetDialog(Shell parentShell, BuildTarget initial) {
        super(parentShell);
        this.initial = initial;
    }

    @Override
    public void create() {
        super.create();
        setTitle(initial == null ? "Add Remote SSH Build Machine" : "Edit Remote SSH Build Machine");
        setMessage("Configure SSH connection for remote Conan 2.x, CMake, Ninja, and GCC/Clang builds.");
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite c = new Composite(area, SWT.NONE);
        c.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        c.setLayout(new GridLayout(3, false));

        new Label(c, SWT.NONE).setText("Target Name:");
        nameText = new Text(c, SWT.BORDER);
        nameText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        nameText.setText(initial != null ? initial.getName() : "Linux Build Server");

        new Label(c, SWT.NONE).setText("SSH Host / Config Alias:");
        hostText = new Text(c, SWT.BORDER);
        hostText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        hostText.setText(initial != null ? initial.getSshHost() : "");

        new Label(c, SWT.NONE).setText("SSH Port:");
        portSpinner = new Spinner(c, SWT.BORDER);
        portSpinner.setMinimum(1);
        portSpinner.setMaximum(65535);
        portSpinner.setSelection(initial != null ? initial.getSshPort() : 22);
        portSpinner.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false, 2, 1));

        new Label(c, SWT.NONE).setText("Username (optional):");
        userText = new Text(c, SWT.BORDER);
        userText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        userText.setText(initial != null ? initial.getSshUser() : "");

        new Label(c, SWT.NONE).setText("SSH Identity Key (-i):");
        identityText = new Text(c, SWT.BORDER);
        identityText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        identityText.setText(initial != null ? initial.getIdentityFile() : "");
        Button browseKey = new Button(c, SWT.PUSH);
        browseKey.setText("Browse...");
        browseKey.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
            FileDialog fd = new FileDialog(getShell(), SWT.OPEN);
            fd.setFilterPath(System.getProperty("user.home") + "/.ssh");
            String path = fd.open();
            if (path != null) {
                identityText.setText(path);
            }
        }));

        new Label(c, SWT.NONE).setText("Remote Workspace Root:");
        remoteWorkspaceText = new Text(c, SWT.BORDER);
        remoteWorkspaceText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        remoteWorkspaceText.setText(initial != null ? initial.getRemoteWorkspaceRoot() : "~/conan-builds");

        new Label(c, SWT.NONE).setText("Remote Python Venv Path:");
        remoteVenvText = new Text(c, SWT.BORDER);
        remoteVenvText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        remoteVenvText.setText(initial != null ? initial.getRemoteVenvPath() : "~/.cmt-conan/venvs/conan2");

        new Label(c, SWT.NONE).setText("Source Sync Strategy:");
        syncCombo = new Combo(c, SWT.DROP_DOWN | SWT.READ_ONLY);
        syncCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        for (BuildTarget.SyncStrategy s : BuildTarget.SyncStrategy.values()) {
            syncCombo.add(s.getLabel());
        }
        BuildTarget.SyncStrategy currentSync = initial != null ? initial.getSyncStrategy() : BuildTarget.SyncStrategy.RSYNC;
        syncCombo.select(currentSync.ordinal());

        new Label(c, SWT.NONE).setText("Extra SSH Options:");
        extraSshText = new Text(c, SWT.BORDER);
        extraSshText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        extraSshText.setText(initial != null ? initial.getExtraSshOptions() : "");

        return area;
    }

    @Override
    protected void okPressed() {
        String name = nameText.getText().trim();
        String host = hostText.getText().trim();
        if (name.isEmpty()) {
            setErrorMessage("Target name is required.");
            return;
        }
        if (host.isEmpty()) {
            setErrorMessage("SSH host (hostname, IP, or ~/.ssh/config alias) is required.");
            return;
        }
        String id = initial != null ? initial.getId() : "ssh-" + UUID.randomUUID().toString().substring(0, 8);
        int syncIdx = Math.max(0, syncCombo.getSelectionIndex());
        result = new BuildTarget(
                id,
                name,
                BuildTarget.Kind.SSH_REMOTE,
                host,
                portSpinner.getSelection(),
                userText.getText().trim(),
                identityText.getText().trim(),
                remoteWorkspaceText.getText().trim(),
                remoteVenvText.getText().trim(),
                extraSshText.getText().trim(),
                BuildTarget.SyncStrategy.values()[syncIdx]);
        super.okPressed();
    }

    public BuildTarget getResult() {
        return result;
    }
}
