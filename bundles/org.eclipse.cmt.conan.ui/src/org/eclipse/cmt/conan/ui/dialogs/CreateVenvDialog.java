package org.eclipse.cmt.conan.ui.dialogs;

import java.nio.file.Path;
import java.util.List;

import org.eclipse.cmt.conan.core.env.PythonEnvironment;
import org.eclipse.cmt.conan.core.env.PythonVenvManager;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

public class CreateVenvDialog extends TitleAreaDialog {

    private final List<PythonEnvironment> basePythons;

    private Text nameText;
    private Text locationText;
    private Combo basePythonCombo;
    private Button installConanCheck;

    private String venvName;
    private Path venvPath;
    private String basePythonExecutable;
    private boolean installConan;

    public CreateVenvDialog(Shell parentShell, List<PythonEnvironment> basePythons) {
        super(parentShell);
        this.basePythons = basePythons;
    }

    @Override
    public void create() {
        super.create();
        setTitle("Create Python Virtual Environment for Conan 2.x");
        setMessage("Creates an isolated Python venv and installs Conan 2.x via pip.");
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite container = new Composite(area, SWT.NONE);
        container.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        container.setLayout(new GridLayout(3, false));

        new Label(container, SWT.NONE).setText("Environment Name:");
        nameText = new Text(container, SWT.BORDER);
        nameText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        nameText.setText("conan2-default");

        new Label(container, SWT.NONE).setText("Target Directory:");
        locationText = new Text(container, SWT.BORDER);
        locationText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        locationText.setText(PythonVenvManager.getDefaultVenvsRoot().resolve("conan2-default").toString());

        Button browseBtn = new Button(container, SWT.PUSH);
        browseBtn.setText("Browse...");
        browseBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
            DirectoryDialog dlg = new DirectoryDialog(getShell());
            dlg.setFilterPath(PythonVenvManager.getDefaultVenvsRoot().toString());
            String selected = dlg.open();
            if (selected != null) {
                locationText.setText(selected);
            }
        }));

        nameText.addModifyListener(e -> {
            String n = nameText.getText().trim().replaceAll("[^a-zA-Z0-9._-]", "-");
            if (!n.isEmpty()) {
                locationText.setText(PythonVenvManager.getDefaultVenvsRoot().resolve(n).toString());
            }
        });

        new Label(container, SWT.NONE).setText("Base Python:");
        basePythonCombo = new Combo(container, SWT.DROP_DOWN);
        basePythonCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        for (PythonEnvironment py : basePythons) {
            if (!py.getPythonExecutable().isBlank()) {
                basePythonCombo.add(py.getPythonExecutable());
            }
        }
        if (basePythonCombo.getItemCount() > 0) {
            basePythonCombo.select(0);
        } else {
            basePythonCombo.setText("python3");
        }

        new Label(container, SWT.NONE);
        installConanCheck = new Button(container, SWT.CHECK);
        installConanCheck.setText("Install Conan 2.x automatically via pip");
        installConanCheck.setSelection(true);
        installConanCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        return area;
    }

    @Override
    protected void okPressed() {
        String name = nameText.getText().trim();
        String loc = locationText.getText().trim();
        String basePy = basePythonCombo.getText().trim();
        if (name.isEmpty()) {
            setErrorMessage("Environment name is required.");
            return;
        }
        if (loc.isEmpty()) {
            setErrorMessage("Target directory is required.");
            return;
        }
        if (basePy.isEmpty()) {
            setErrorMessage("Base Python executable is required.");
            return;
        }
        this.venvName = name;
        this.venvPath = Path.of(loc);
        this.basePythonExecutable = basePy;
        this.installConan = installConanCheck.getSelection();
        super.okPressed();
    }

    public String getVenvName() {
        return venvName;
    }

    public Path getVenvPath() {
        return venvPath;
    }

    public String getBasePythonExecutable() {
        return basePythonExecutable;
    }

    public boolean isInstallConan() {
        return installConan;
    }
}
