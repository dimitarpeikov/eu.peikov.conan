package org.eclipse.cmt.conan.ui.dialogs;

import java.util.List;

import org.eclipse.cmt.conan.core.remote.ConanPublishService;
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
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/**
 * Dialog for pushing (uploading) a Conan 2.x package to a Local Conan Registry or Sonatype Nexus 3 remote.
 */
public class PushPackageDialog extends TitleAreaDialog {

    private final String defaultPackageRef;
    private final List<ConanRemote> pushableRemotes;

    private Text packageRefText;
    private Text userChannelText;
    private Combo remoteCombo;
    private Button createAndUploadRadio;
    private Button cacheOnlyUploadRadio;
    private Button recipeOnlyRadio;
    private Button skipTestPackageCheck;
    private Button forceUploadCheck;
    private Text usernameText;
    private Text passwordText;

    private ConanPublishService.PublishOptions result;

    public PushPackageDialog(Shell parentShell, String defaultPackageRef, List<ConanRemote> pushableRemotes) {
        super(parentShell);
        this.defaultPackageRef = defaultPackageRef != null ? defaultPackageRef : "";
        this.pushableRemotes = pushableRemotes != null ? pushableRemotes : List.of();
    }

    @Override
    public void create() {
        super.create();
        setTitle("Push / Upload Conan Package to Registry");
        setMessage("Export or build your Conan 2.x package and push it to a Local Conan Registry or Sonatype Nexus 3 repository.");
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite c = new Composite(area, SWT.NONE);
        c.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        c.setLayout(new GridLayout(2, false));

        new Label(c, SWT.NONE).setText("Package Reference (name/version):");
        packageRefText = new Text(c, SWT.BORDER);
        packageRefText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        packageRefText.setText(defaultPackageRef);

        new Label(c, SWT.NONE).setText("User / Channel (optional):");
        userChannelText = new Text(c, SWT.BORDER);
        userChannelText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        userChannelText.setMessage("e.g. myorg/stable (leave empty for Conan 2.x default)");

        new Label(c, SWT.NONE).setText("Target Push Registry:");
        remoteCombo = new Combo(c, SWT.DROP_DOWN | SWT.READ_ONLY);
        remoteCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        for (ConanRemote r : pushableRemotes) {
            remoteCombo.add(r.getName() + " [" + r.getRegistryType().getDisplayName() + "] — " + r.getUrl());
        }
        if (remoteCombo.getItemCount() > 0) {
            remoteCombo.select(0);
        }

        Group modeGroup = new Group(c, SWT.NONE);
        modeGroup.setText("Publish Mode");
        modeGroup.setLayout(new GridLayout(1, false));
        modeGroup.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        createAndUploadRadio = new Button(modeGroup, SWT.RADIO);
        createAndUploadRadio.setText("Build package ('conan create') and upload recipe + binaries");
        createAndUploadRadio.setSelection(true);

        cacheOnlyUploadRadio = new Button(modeGroup, SWT.RADIO);
        cacheOnlyUploadRadio.setText("Upload existing package from Conan cache (already built / tested)");

        recipeOnlyRadio = new Button(modeGroup, SWT.RADIO);
        recipeOnlyRadio.setText("Export and upload recipe only (--only-recipe)");

        skipTestPackageCheck = new Button(modeGroup, SWT.CHECK);
        skipTestPackageCheck.setText("Skip test_package during 'conan create' (--test-folder=\"\")");

        forceUploadCheck = new Button(modeGroup, SWT.CHECK);
        forceUploadCheck.setText("Force overwrite if revision already exists (--force)");

        SelectionListener modeListener = SelectionListener.widgetSelectedAdapter(
                e -> skipTestPackageCheck.setEnabled(createAndUploadRadio.getSelection()));
        createAndUploadRadio.addSelectionListener(modeListener);
        cacheOnlyUploadRadio.addSelectionListener(modeListener);
        recipeOnlyRadio.addSelectionListener(modeListener);

        Group authGroup = new Group(c, SWT.NONE);
        authGroup.setText("Registry Authentication (Nexus / Local conan_server)");
        authGroup.setLayout(new GridLayout(2, false));
        authGroup.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        new Label(authGroup, SWT.NONE).setText("Username:");
        usernameText = new Text(authGroup, SWT.BORDER);
        usernameText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        new Label(authGroup, SWT.NONE).setText("Password / Nexus Token:");
        passwordText = new Text(authGroup, SWT.BORDER | SWT.PASSWORD);
        passwordText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        passwordText.setMessage("Leave blank if already logged in via Conan CLI");

        remoteCombo.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> syncUsernameFromRemote()));
        syncUsernameFromRemote();

        return area;
    }

    private void syncUsernameFromRemote() {
        int idx = remoteCombo.getSelectionIndex();
        if (idx >= 0 && idx < pushableRemotes.size()) {
            usernameText.setText(pushableRemotes.get(idx).getUsername());
        }
    }

    @Override
    protected void okPressed() {
        if (pushableRemotes.isEmpty()) {
            setErrorMessage("No push-enabled registries configured. Add a Local Conan Registry or Sonatype Nexus remote in Preferences > Conan C++ > Remote Registries.");
            return;
        }
        String pkgRef = packageRefText.getText().trim();
        if (pkgRef.isEmpty() || !pkgRef.contains("/")) {
            setErrorMessage("Package reference must be in 'name/version' format (e.g. mylib/0.1.0).");
            return;
        }
        int idx = remoteCombo.getSelectionIndex();
        ConanRemote target = pushableRemotes.get(Math.max(0, idx));
        boolean onlyRecipe = recipeOnlyRadio.getSelection();
        boolean runCreate = createAndUploadRadio.getSelection();
        result = new ConanPublishService.PublishOptions(
                pkgRef,
                userChannelText.getText().trim(),
                target,
                onlyRecipe,
                runCreate,
                skipTestPackageCheck.getSelection(),
                forceUploadCheck.getSelection(),
                usernameText.getText().trim(),
                passwordText.getText());
        super.okPressed();
    }

    public ConanPublishService.PublishOptions getResult() {
        return result;
    }
}
