package org.eclipse.cmt.conan.ui.properties;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.profile.ConanProfile;
import org.eclipse.cmt.conan.core.profile.ConanProfileManager;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.dialogs.MessageDialog;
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
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.dialogs.PropertyPage;

/**
 * Per-project Conan profiles manager &amp; editor (.conan/profiles inside the project).
 */
public class ConanProjectProfilesPropertyPage extends PropertyPage {

    private ConanProfileManager profileManager;
    private List<ConanProfile> profiles = new ArrayList<>();
    private ConanProfile currentProfile;

    private ListViewer listViewer;
    private Text editorText;
    private Label infoLabel;

    private IProject getProject() {
        return Adapters.adapt(getElement(), IProject.class);
    }

    @Override
    protected Control createContents(Composite parent) {
        profileManager = ConanCorePlugin.getDefault().getProfileManager();

        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(1, false));

        Composite toolbar = new Composite(container, SWT.NONE);
        toolbar.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        toolbar.setLayout(new GridLayout(3, false));

        addBtn(toolbar, "New Project Profile...", this::handleNew);
        addBtn(toolbar, "Save Profile", this::handleSave);
        addBtn(toolbar, "Delete", this::handleDelete);

        SashForm sash = new SashForm(container, SWT.HORIZONTAL);
        GridData gd = new GridData(SWT.FILL, SWT.FILL, true, true);
        gd.heightHint = 260;
        sash.setLayoutData(gd);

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

        infoLabel = new Label(right, SWT.NONE);
        infoLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        infoLabel.setText("Project profiles are stored under .conan/profiles/");

        editorText = new Text(right, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.H_SCROLL);
        editorText.setFont(JFaceResources.getTextFont());
        editorText.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        sash.setWeights(30, 70);
        reload();
        return container;
    }

    private void addBtn(Composite parent, String text, Runnable action) {
        Button b = new Button(parent, SWT.PUSH);
        b.setText(text);
        b.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> action.run()));
    }

    private void reload() {
        IProject project = getProject();
        profiles = new ArrayList<>(profileManager.listProjectProfiles(project));
        listViewer.setInput(profiles);
        if (!profiles.isEmpty()) {
            selectProfile(profiles.get(0));
        } else {
            currentProfile = null;
            editorText.setText("");
            infoLabel.setText("No project-local profiles yet. Click 'New Project Profile...' to create one.");
        }
    }

    private void selectProfile(ConanProfile p) {
        currentProfile = p;
        infoLabel.setText("File: " + p.getFilePath());
        editorText.setText(p.getContent());
    }

    private void handleNew() {
        IProject project = getProject();
        if (project == null) {
            return;
        }
        InputDialog dlg = new InputDialog(getShell(), "New Project Conan Profile",
                "Profile name (stored in .conan/profiles/):", "debug", null);
        if (dlg.open() != Window.OK || dlg.getValue().isBlank()) {
            return;
        }
        try {
            String name = dlg.getValue().trim();
            String bt = name.toLowerCase().contains("debug") ? "Debug" : "Release";
            ConanProfile created = profileManager.saveProjectProfile(
                    project, name, ConanProfileManager.defaultProfileTemplate(bt));
            reload();
            selectProfile(created);
        } catch (IOException e) {
            MessageDialog.openError(getShell(), "Create Profile Failed", e.getMessage());
        }
    }

    private void handleSave() {
        IProject project = getProject();
        if (project == null || currentProfile == null) {
            return;
        }
        try {
            ConanProfile saved = profileManager.saveProjectProfile(
                    project, currentProfile.getName(), editorText.getText());
            currentProfile.setContent(saved.getContent());
            setMessage("Saved project profile '" + saved.getName() + "'", INFORMATION);
        } catch (IOException e) {
            MessageDialog.openError(getShell(), "Save Profile Failed", e.getMessage());
        }
    }

    private void handleDelete() {
        IProject project = getProject();
        if (project == null || currentProfile == null) {
            return;
        }
        if (!MessageDialog.openQuestion(getShell(), "Delete Project Profile",
                "Delete project profile '" + currentProfile.getName() + "'?")) {
            return;
        }
        try {
            profileManager.deleteProfile(project, currentProfile);
            reload();
        } catch (IOException e) {
            MessageDialog.openError(getShell(), "Delete Profile Failed", e.getMessage());
        }
    }

    @Override
    public boolean performOk() {
        handleSave();
        return true;
    }
}
