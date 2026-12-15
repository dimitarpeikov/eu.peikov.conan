package org.eclipse.cmt.conan.ui.dialogs;

import org.eclipse.cmt.conan.core.remote.ConanRemote;
import org.eclipse.jface.dialogs.TitleAreaDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

public class ConanRemoteDialog extends TitleAreaDialog {

    private final ConanRemote initial;

    private Combo typeCombo;
    private Text nameText;
    private Text urlText;
    private Text usernameText;
    private Button allowPushButton;
    private Button verifySslButton;
    private Button enabledButton;

    private ConanRemote result;

    public ConanRemoteDialog(Shell parentShell, ConanRemote initial) {
        super(parentShell);
        this.initial = initial;
    }

    @Override
    public void create() {
        super.create();
        setTitle(initial == null ? "Add Conan Remote Registry" : "Edit Conan Remote Registry");
        setMessage("Configure ConanCenter, Local Conan Registry (conan_server / local folder), Sonatype Nexus 3, or Artifactory.");
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite container = new Composite(area, SWT.NONE);
        container.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        container.setLayout(new GridLayout(3, false));

        new Label(container, SWT.NONE).setText("Registry Type:");
        typeCombo = new Combo(container, SWT.DROP_DOWN | SWT.READ_ONLY);
        typeCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        for (ConanRemote.RegistryType t : ConanRemote.RegistryType.values()) {
            typeCombo.add(t.getDisplayName());
        }
        ConanRemote.RegistryType initialType = initial != null
                ? initial.getRegistryType()
                : ConanRemote.RegistryType.NEXUS;
        typeCombo.select(initialType.ordinal());

        new Label(container, SWT.NONE).setText("Remote Name:");
        nameText = new Text(container, SWT.BORDER);
        nameText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        nameText.setText(initial != null ? initial.getName() : "");

        new Label(container, SWT.NONE).setText("Registry URL / Path:");
        urlText = new Text(container, SWT.BORDER);
        urlText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        urlText.setText(initial != null ? initial.getUrl() : "https://nexus.example.com/repository/conan-hosted/");

        Button presetBtn = new Button(container, SWT.PUSH);
        presetBtn.setText("Fill Preset");
        presetBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> applyTypePreset()));

        new Label(container, SWT.NONE).setText("Username (optional):");
        usernameText = new Text(container, SWT.BORDER);
        usernameText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        usernameText.setText(initial != null ? initial.getUsername() : "");

        new Label(container, SWT.NONE);
        allowPushButton = new Button(container, SWT.CHECK);
        allowPushButton.setText("Allow pushing / uploading Conan packages to this registry");
        allowPushButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        allowPushButton.setSelection(initial != null ? initial.isAllowPush() : initialType.isDefaultAllowPush());

        new Label(container, SWT.NONE);
        verifySslButton = new Button(container, SWT.CHECK);
        verifySslButton.setText("Verify SSL certificate");
        verifySslButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        verifySslButton.setSelection(initial == null || initial.isVerifySsl());

        new Label(container, SWT.NONE);
        enabledButton = new Button(container, SWT.CHECK);
        enabledButton.setText("Enabled");
        enabledButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        enabledButton.setSelection(initial == null || initial.isEnabled());

        typeCombo.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
            ConanRemote.RegistryType selected = getSelectedType();
            allowPushButton.setSelection(selected.isDefaultAllowPush());
            if (selected == ConanRemote.RegistryType.LOCAL_CONAN_SERVER) {
                verifySslButton.setSelection(false);
            }
        }));

        return area;
    }

    private ConanRemote.RegistryType getSelectedType() {
        int idx = Math.max(0, typeCombo.getSelectionIndex());
        return ConanRemote.RegistryType.values()[idx];
    }

    private void applyTypePreset() {
        ConanRemote.RegistryType type = getSelectedType();
        switch (type) {
            case CONAN_CENTER -> {
                nameText.setText("conancenter");
                urlText.setText("https://center2.conan.io");
                verifySslButton.setSelection(true);
                allowPushButton.setSelection(false);
            }
            case LOCAL_CONAN_SERVER -> {
                nameText.setText("local-conan");
                urlText.setText("http://127.0.0.1:9300");
                usernameText.setText("demo");
                verifySslButton.setSelection(false);
                allowPushButton.setSelection(true);
            }
            case LOCAL_RECIPES_INDEX -> {
                nameText.setText("local-recipes");
                urlText.setText(System.getProperty("user.home") + "/conan-local-index");
                verifySslButton.setSelection(false);
                allowPushButton.setSelection(false);
            }
            case NEXUS -> {
                nameText.setText("nexus-conan");
                urlText.setText("https://nexus.example.com/repository/conan-hosted/");
                verifySslButton.setSelection(true);
                allowPushButton.setSelection(true);
            }
            case CUSTOM -> {
                nameText.setText("private-conan");
                urlText.setText("https://artifactory.example.com/artifactory/api/conan/conan-local");
                verifySslButton.setSelection(true);
                allowPushButton.setSelection(true);
            }
        }
    }

    @Override
    protected void okPressed() {
        String name = nameText.getText().trim();
        String url = urlText.getText().trim();
        ConanRemote.RegistryType type = getSelectedType();
        if (name.isEmpty()) {
            setErrorMessage("Remote name is required.");
            return;
        }
        if (url.isEmpty()) {
            setErrorMessage("Registry URL or local folder path is required.");
            return;
        }
        if (type != ConanRemote.RegistryType.LOCAL_RECIPES_INDEX
                && !url.startsWith("http://") && !url.startsWith("https://")) {
            setErrorMessage("Registry URL must start with http:// or https://");
            return;
        }
        result = new ConanRemote(
                name,
                url,
                verifySslButton.getSelection(),
                enabledButton.getSelection(),
                type,
                allowPushButton.getSelection(),
                usernameText.getText().trim());
        super.okPressed();
    }

    public ConanRemote getResult() {
        return result;
    }
}
