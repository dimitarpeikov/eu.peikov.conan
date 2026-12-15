package org.eclipse.cmt.conan.ui.preferences;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.profile.ConanProfile;
import org.eclipse.cmt.conan.core.profile.ConanProfileManager;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.preference.PreferencePage;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.ListViewer;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;

/**
 * Global Conan 2.x profiles management and inline profile editor.
 */
public class ConanProfilesPreferencePage extends PreferencePage implements IWorkbenchPreferencePage {

    private ConanProfileManager profileManager;
    private List<ConanProfile> profiles = new ArrayList<>();
    private ConanProfile currentProfile;

    private ListViewer listViewer;
    private Text editorText;
    private Label pathLabel;

    @Override
    public void init(IWorkbench workbench) {
        this.profileManager = ConanCorePlugin.getDefault().getProfileManager();
        setDescription("View, auto-detect, create, and edit global Conan 2.x profiles (~/.conan2/profiles).");
    }

    @Override
    protected Control createContents(Composite parent) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(1, false));

        Composite toolbar = new Composite(container, SWT.NONE);
        toolbar.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        toolbar.setLayout(new GridLayout(4, false));

        addBtn(toolbar, "New Profile...", this::handleNew);
        addBtn(toolbar, "Auto-Detect Default", this::handleAutoDetect);
        addBtn(toolbar, "Save Profile", this::handleSaveCurrent);
        addBtn(toolbar, "Delete", this::handleDelete);

        SashForm sash = new SashForm(container, SWT.HORIZONTAL);
        GridData sashData = new GridData(SWT.FILL, SWT.FILL, true, true);
        sashData.heightHint = 280;
        sash.setLayoutData(sashData);

        listViewer = new ListViewer(sash, SWT.BORDER | SWT.SINGLE | SWT.V_SCROLL);
        listViewer.setContentProvider(ArrayContentProvider.getInstance());
        listViewer.setLabelProvider(new LabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof ConanProfile p ? p.getName() : "";
            }
        });
        listViewer.addSelectionChangedListener(e -> {
            if (listViewer.getStructuredSelection().getFirstElement() instanceof ConanProfile p) {
                selectProfile(p);
            }
        });

        Composite right = new Composite(sash, SWT.NONE);
        right.setLayout(new GridLayout(1, false));

        pathLabel = new Label(right, SWT.NONE);
        pathLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        pathLabel.setText("Select or create a profile to edit:");

        editorText = new Text(right, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.H_SCROLL);
        editorText.setFont(JFaceResources.getTextFont());
        editorText.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        sash.setWeights(28, 72);
        reloadProfiles();
        return container;
    }

    private void addBtn(Composite parent, String text, Runnable action) {
        Button b = new Button(parent, SWT.PUSH);
        b.setText(text);
        b.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> action.run()));
    }

    private void reloadProfiles() {
        profiles = new ArrayList<>(profileManager.listGlobalProfiles());
        listViewer.setInput(profiles);
        if (!profiles.isEmpty()) {
            selectProfile(profiles.get(0));
        } else {
            currentProfile = null;
            pathLabel.setText("No global profiles found in " + profileManager.getGlobalProfilesDir());
            editorText.setText("");
        }
    }

    private void selectProfile(ConanProfile profile) {
        this.currentProfile = profile;
        pathLabel.setText("Profile: " + profile.getFilePath());
        editorText.setText(profile.getContent());
    }

    private void handleNew() {
        InputDialog dlg = new InputDialog(getShell(), "New Global Conan Profile",
                "Profile name (e.g. linux-gcc-debug):", "linux-release", null);
        if (dlg.open() != Window.OK || dlg.getValue().isBlank()) {
            return;
        }
        try {
            ConanProfile created = profileManager.saveGlobalProfile(
                    dlg.getValue().trim(),
                    ConanProfileManager.defaultProfileTemplate("Release"));
            reloadProfiles();
            selectProfile(created);
        } catch (IOException e) {
            MessageDialog.openError(getShell(), "Create Profile Failed", e.getMessage());
        }
    }

    private void handleAutoDetect() {
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Detect default Conan profile", monitor -> {
            try {
                profileManager.detectDefaultProfile(null, "default", monitor);
                Display.getDefault().asyncExec(() -> {
                    if (!editorText.isDisposed()) {
                        reloadProfiles();
                    }
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                Display.getDefault().asyncExec(() ->
                        MessageDialog.openError(getShell(), "Auto-Detect Failed", e.getMessage()));
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Profile detect failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void handleSaveCurrent() {
        if (currentProfile == null) {
            return;
        }
        try {
            ConanProfile saved = profileManager.saveGlobalProfile(currentProfile.getName(), editorText.getText());
            currentProfile.setContent(saved.getContent());
            setMessage("Saved profile '" + saved.getName() + "'", INFORMATION);
        } catch (IOException e) {
            MessageDialog.openError(getShell(), "Save Profile Failed", e.getMessage());
        }
    }

    private void handleDelete() {
        if (currentProfile == null) {
            return;
        }
        if (!MessageDialog.openQuestion(getShell(), "Delete Profile",
                "Delete global profile '" + currentProfile.getName() + "'?")) {
            return;
        }
        try {
            profileManager.deleteProfile(null, currentProfile);
            reloadProfiles();
        } catch (IOException e) {
            MessageDialog.openError(getShell(), "Delete Failed", e.getMessage());
        }
    }

    @Override
    public boolean performOk() {
        handleSaveCurrent();
        return true;
    }
}
