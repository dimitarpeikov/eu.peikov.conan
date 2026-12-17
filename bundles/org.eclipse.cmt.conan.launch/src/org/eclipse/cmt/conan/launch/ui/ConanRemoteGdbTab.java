package org.eclipse.cmt.conan.launch.ui;

import org.eclipse.cmt.conan.launch.ConanLaunchConstants;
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
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Spinner;
import org.eclipse.swt.widgets.Text;

/**
 * Launch Configuration Tab for Local and Remote SSH GDB Debugging (gdbserver + SSH -L tunnel + CDT DSF-GDB).
 */
public class ConanRemoteGdbTab extends AbstractLaunchConfigurationTab {

    private Text gdbExecutableText;
    private Text gdbserverExecutableText;
    private Spinner gdbserverPortSpinner;
    private Button sshTunnelCheck;
    private Spinner localTunnelPortSpinner;
    private Button fetchBinaryCheck;
    private Button autoSubstitutePathCheck;
    private Button stopAtMainCheck;
    private Text extraGdbCommandsText;

    @Override
    public void createControl(Composite parent) {
        Composite c = new Composite(parent, SWT.NONE);
        c.setLayout(new GridLayout(1, false));
        setControl(c);

        ModifyListener dirty = _ -> updateLaunchConfigurationDialog();

        Group gdbGroup = new Group(c, SWT.NONE);
        gdbGroup.setText("GDB Client & Remote gdbserver Configuration");
        gdbGroup.setLayout(new GridLayout(2, false));
        gdbGroup.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        new Label(gdbGroup, SWT.NONE).setText("Local GDB Debugger:");
        gdbExecutableText = new Text(gdbGroup, SWT.BORDER);
        gdbExecutableText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        gdbExecutableText.setMessage("gdb, gdb-multiarch, or aarch64-linux-gnu-gdb");
        gdbExecutableText.addModifyListener(dirty);

        new Label(gdbGroup, SWT.NONE).setText("Remote gdbserver:");
        gdbserverExecutableText = new Text(gdbGroup, SWT.BORDER);
        gdbserverExecutableText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        gdbserverExecutableText.addModifyListener(dirty);

        new Label(gdbGroup, SWT.NONE).setText("Remote gdbserver Port:");
        gdbserverPortSpinner = new Spinner(gdbGroup, SWT.BORDER);
        gdbserverPortSpinner.setMinimum(1024);
        gdbserverPortSpinner.setMaximum(65535);
        gdbserverPortSpinner.addModifyListener(dirty);

        sshTunnelCheck = new Button(gdbGroup, SWT.CHECK);
        sshTunnelCheck.setText("Tunnel GDB connection securely over SSH (-L localPort:127.0.0.1:remotePort)");
        sshTunnelCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        sshTunnelCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> {
            localTunnelPortSpinner.setEnabled(sshTunnelCheck.getSelection());
            updateLaunchConfigurationDialog();
        }));

        new Label(gdbGroup, SWT.NONE).setText("Local SSH Tunnel Port:");
        localTunnelPortSpinner = new Spinner(gdbGroup, SWT.BORDER);
        localTunnelPortSpinner.setMinimum(1024);
        localTunnelPortSpinner.setMaximum(65535);
        localTunnelPortSpinner.addModifyListener(dirty);

        Group optGroup = new Group(c, SWT.NONE);
        optGroup.setText("Symbols, Source Mapping & Startup");
        optGroup.setLayout(new GridLayout(1, false));
        optGroup.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        fetchBinaryCheck = new Button(optGroup, SWT.CHECK);
        fetchBinaryCheck.setText("Fetch remote debug binary via SCP for local DWARF symbols");
        fetchBinaryCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> updateLaunchConfigurationDialog()));

        autoSubstitutePathCheck = new Button(optGroup, SWT.CHECK);
        autoSubstitutePathCheck.setText("Auto-configure GDB 'set substitute-path' (remote build path -> local workspace)");
        autoSubstitutePathCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> updateLaunchConfigurationDialog()));

        stopAtMainCheck = new Button(optGroup, SWT.CHECK);
        stopAtMainCheck.setText("Stop on startup at: main");
        stopAtMainCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> updateLaunchConfigurationDialog()));

        new Label(optGroup, SWT.NONE).setText("Additional GDB Init Commands (one per line):");
        extraGdbCommandsText = new Text(optGroup, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL);
        GridData gd = new GridData(SWT.FILL, SWT.FILL, true, true);
        gd.heightHint = 90;
        extraGdbCommandsText.setLayoutData(gd);
        extraGdbCommandsText.addModifyListener(dirty);
    }

    @Override
    public void setDefaults(ILaunchConfigurationWorkingCopy configuration) {
        configuration.setAttribute(ConanLaunchConstants.ATTR_GDB_EXECUTABLE, ConanLaunchConstants.DEFAULT_GDB);
        configuration.setAttribute(ConanLaunchConstants.ATTR_GDBSERVER_EXECUTABLE, ConanLaunchConstants.DEFAULT_GDBSERVER);
        configuration.setAttribute(ConanLaunchConstants.ATTR_GDBSERVER_PORT, ConanLaunchConstants.DEFAULT_GDB_PORT);
        configuration.setAttribute(ConanLaunchConstants.ATTR_USE_SSH_TUNNEL, true);
        configuration.setAttribute(ConanLaunchConstants.ATTR_LOCAL_TUNNEL_PORT, ConanLaunchConstants.DEFAULT_GDB_PORT);
        configuration.setAttribute(ConanLaunchConstants.ATTR_FETCH_REMOTE_BINARY, true);
        configuration.setAttribute(ConanLaunchConstants.ATTR_AUTO_SUBSTITUTE_PATH, true);
        configuration.setAttribute(ConanLaunchConstants.ATTR_STOP_AT_MAIN, true);
        configuration.setAttribute(ConanLaunchConstants.ATTR_EXTRA_GDB_COMMANDS, "");
    }

    @Override
    public void initializeFrom(ILaunchConfiguration configuration) {
        try {
            gdbExecutableText.setText(configuration.getAttribute(
                    ConanLaunchConstants.ATTR_GDB_EXECUTABLE, ConanLaunchConstants.DEFAULT_GDB));
            gdbserverExecutableText.setText(configuration.getAttribute(
                    ConanLaunchConstants.ATTR_GDBSERVER_EXECUTABLE, ConanLaunchConstants.DEFAULT_GDBSERVER));
            gdbserverPortSpinner.setSelection(configuration.getAttribute(
                    ConanLaunchConstants.ATTR_GDBSERVER_PORT, ConanLaunchConstants.DEFAULT_GDB_PORT));
            boolean tunnel = configuration.getAttribute(ConanLaunchConstants.ATTR_USE_SSH_TUNNEL, true);
            sshTunnelCheck.setSelection(tunnel);
            localTunnelPortSpinner.setSelection(configuration.getAttribute(
                    ConanLaunchConstants.ATTR_LOCAL_TUNNEL_PORT, ConanLaunchConstants.DEFAULT_GDB_PORT));
            localTunnelPortSpinner.setEnabled(tunnel);
            fetchBinaryCheck.setSelection(configuration.getAttribute(ConanLaunchConstants.ATTR_FETCH_REMOTE_BINARY, true));
            autoSubstitutePathCheck.setSelection(configuration.getAttribute(ConanLaunchConstants.ATTR_AUTO_SUBSTITUTE_PATH, true));
            stopAtMainCheck.setSelection(configuration.getAttribute(ConanLaunchConstants.ATTR_STOP_AT_MAIN, true));
            extraGdbCommandsText.setText(configuration.getAttribute(ConanLaunchConstants.ATTR_EXTRA_GDB_COMMANDS, ""));
        } catch (CoreException ignored) {
        }
    }

    @Override
    public void performApply(ILaunchConfigurationWorkingCopy configuration) {
        configuration.setAttribute(ConanLaunchConstants.ATTR_GDB_EXECUTABLE, gdbExecutableText.getText().trim());
        configuration.setAttribute(ConanLaunchConstants.ATTR_GDBSERVER_EXECUTABLE, gdbserverExecutableText.getText().trim());
        configuration.setAttribute(ConanLaunchConstants.ATTR_GDBSERVER_PORT, gdbserverPortSpinner.getSelection());
        configuration.setAttribute(ConanLaunchConstants.ATTR_USE_SSH_TUNNEL, sshTunnelCheck.getSelection());
        configuration.setAttribute(ConanLaunchConstants.ATTR_LOCAL_TUNNEL_PORT, localTunnelPortSpinner.getSelection());
        configuration.setAttribute(ConanLaunchConstants.ATTR_FETCH_REMOTE_BINARY, fetchBinaryCheck.getSelection());
        configuration.setAttribute(ConanLaunchConstants.ATTR_AUTO_SUBSTITUTE_PATH, autoSubstitutePathCheck.getSelection());
        configuration.setAttribute(ConanLaunchConstants.ATTR_STOP_AT_MAIN, stopAtMainCheck.getSelection());
        configuration.setAttribute(ConanLaunchConstants.ATTR_EXTRA_GDB_COMMANDS, extraGdbCommandsText.getText());
    }

    @Override
    public String getName() {
        return "Debugger (GDB)";
    }
}
