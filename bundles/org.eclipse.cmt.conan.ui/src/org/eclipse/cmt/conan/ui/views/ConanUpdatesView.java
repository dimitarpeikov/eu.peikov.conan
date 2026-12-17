package org.eclipse.cmt.conan.ui.views;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.cmt.conan.builder.ConanIncrementalBuilder;
import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.updates.ConanPackageUpdate;
import org.eclipse.cmt.conan.core.updates.ConanUpdateService;
import org.eclipse.cmt.conan.editors.assist.ConanDependencyVersionDialog;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.IToolBarManager;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Table;
import org.eclipse.ui.ide.IDE;
import org.eclipse.ui.part.ViewPart;

/**
 * View that scans configured Conan registries for newer dependency versions and allows
 * upgrading selected or all project dependencies directly in conanfile.txt / conanfile.py.
 */
public class ConanUpdatesView extends ViewPart {

    public static final String VIEW_ID = "org.eclipse.cmt.conan.ui.views.updates";

    private TableViewer tableViewer;
    private Label statusLabel;
    private List<ConanPackageUpdate> currentUpdates = new ArrayList<>();

    @Override
    public void createPartControl(Composite parent) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(1, false));

        statusLabel = new Label(container, SWT.NONE);
        statusLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        statusLabel.setText("Click 'Check for Updates' to scan configured Conan registries.");

        tableViewer = new TableViewer(container, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI);
        Table table = tableViewer.getTable();
        table.setHeaderVisible(true);
        table.setLinesVisible(true);
        table.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        createColumn("Project", 130, u -> u.project().getName());
        createColumn("Recipe", 175, u -> u.recipeFile() != null
                ? u.recipeFile().getProjectRelativePath().toString()
                : "");
        createColumn("Package", 140, u -> u.requirement().name());
        createColumn("Current", 110, ConanPackageUpdate::currentVersion);
        createColumn("In-Range (B)", 95, u -> u.latestInRangeVersion() != null ? u.latestInRangeVersion() : "-");
        createColumn("Latest (A)", 95, ConanPackageUpdate::latestVersion);
        createColumn("Scope / Update", 145, u -> {
            String scope = switch (u.indication()) {
                case NEW_IN_RANGE -> "[B] In-Range";
                case NEW_OUTSIDE_RANGE -> "[A] Outside Range";
                case BOTH_IN_AND_OUTSIDE_RANGE -> "[A+B] In & Outside";
                case UP_TO_DATE -> "Up to date";
            };
            return scope + " (" + u.changeType().name() + ")";
        });
        createColumn("Remote", 120, ConanPackageUpdate::sourceRemote);

        tableViewer.setContentProvider(ArrayContentProvider.getInstance());
        tableViewer.setInput(currentUpdates);
        tableViewer.addDoubleClickListener(event -> {
            Object sel = tableViewer.getStructuredSelection().getFirstElement();
            if (sel instanceof ConanPackageUpdate u && u.recipeFile() != null && u.recipeFile().exists()) {
                try {
                    IDE.openEditor(getSite().getPage(), u.recipeFile());
                } catch (Exception ignored) {
                }
            }
        });

        contributeToolbar();
    }

    private void createColumn(String title, int width, java.util.function.Function<ConanPackageUpdate, String> fn) {
        TableViewerColumn col = new TableViewerColumn(tableViewer, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof ConanPackageUpdate u ? fn.apply(u) : "";
            }
        });
    }

    private void contributeToolbar() {
        IToolBarManager mgr = getViewSite().getActionBars().getToolBarManager();

        Action checkAction = new Action("Check for Updates") {
            @Override
            public void run() {
                triggerCheckUpdates(null);
            }
        };
        checkAction.setToolTipText("Check all workspace Conan projects against enabled registries");
        mgr.add(checkAction);

        Action upgradeSelected = new Action("Upgrade Selected") {
            @Override
            public void run() {
                IStructuredSelection sel = tableViewer.getStructuredSelection();
                List<ConanPackageUpdate> items = new ArrayList<>();
                for (Object o : sel.toList()) {
                    if (o instanceof ConanPackageUpdate u) {
                        items.add(u);
                    }
                }
                if (!items.isEmpty()) {
                    applyUpgrades(items, null);
                }
            }
        };
        mgr.add(upgradeSelected);

        Action chooseVersion = new Action("Choose Version / Range...") {
            @Override
            public void run() {
                Object first = tableViewer.getStructuredSelection().getFirstElement();
                if (!(first instanceof ConanPackageUpdate update)) {
                    return;
                }
                ConanDependencyVersionDialog dlg = new ConanDependencyVersionDialog(
                        getSite().getShell(),
                        update.requirement().name(),
                        update.currentVersion(),
                        update.availableVersions());
                if (dlg.open() == Window.OK && !dlg.getSelectedVersionSpec().isBlank()) {
                    applyUpgrades(List.of(update), dlg.getSelectedVersionSpec());
                }
            }
        };
        mgr.add(chooseVersion);

        Action upgradeAll = new Action("Upgrade All") {
            @Override
            public void run() {
                if (!currentUpdates.isEmpty()) {
                    applyUpgrades(new ArrayList<>(currentUpdates), null);
                }
            }
        };
        mgr.add(upgradeAll);
    }

    public void triggerCheckUpdates(IProject specificProject) {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        ConanWorkspaceManager wsMgr = core.getWorkspaceManager();
        ConanUpdateService updateService = core.getUpdateService();

        List<ConanProjectModel> targets = specificProject != null
                ? List.of(wsMgr.buildLightModel(specificProject))
                : wsMgr.getAllModels();

        if (targets.isEmpty()) {
            statusLabel.setText("No Conan projects found in workspace.");
            return;
        }
        statusLabel.setText("Scanning Conan registries for package updates...");
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();

        Job job = Job.create("Checking Conan package updates", monitor -> {
            List<ConanPackageUpdate> found = new ArrayList<>();
            for (ConanProjectModel model : targets) {
                if (monitor.isCanceled()) {
                    break;
                }
                found.addAll(updateService.checkUpdates(model, monitor));
            }
            Display.getDefault().asyncExec(() -> {
                if (!tableViewer.getTable().isDisposed()) {
                    currentUpdates = found;
                    tableViewer.setInput(currentUpdates);
                    statusLabel.setText(found.isEmpty()
                            ? "All checked Conan dependencies are up to date."
                            : found.size() + " package update(s) available.");
                }
            });
            return Status.OK_STATUS;
        });
        job.setUser(true);
        job.schedule();
    }

    private void applyUpgrades(List<ConanPackageUpdate> upgrades, String overrideVersion) {
        boolean runAfter = MessageDialog.openQuestion(
                getSite().getShell(),
                "Upgrade Conan Dependencies",
                "Upgrade " + upgrades.size() + " dependency reference(s) in recipe file(s)?\n"
                        + "Click Yes to also run 'conan install' (main recipe) / 'conan test' (test_package) afterwards, "
                        + "or No to only update the recipe files.");

        ConanCorePlugin core = ConanCorePlugin.getDefault();
        ConanUpdateService updateService = core.getUpdateService();
        Job job = Job.create("Upgrading Conan dependencies", monitor -> {
            try {
                Map<IProject, IFile> mainRecipesToInstall = new LinkedHashMap<>();
                Set<IProject> testPackageProjectsToTest = new LinkedHashSet<>();

                for (ConanPackageUpdate u : upgrades) {
                    String target = overrideVersion != null ? overrideVersion : u.latestVersion();
                    updateService.applyUpgrade(u.recipeFile(), u.requirement(), target, monitor);
                    if (runAfter && u.project() != null) {
                        if (ConanWorkspaceManager.isTestPackageRecipe(u.recipeFile())) {
                            testPackageProjectsToTest.add(u.project());
                        } else {
                            mainRecipesToInstall.putIfAbsent(u.project(), u.recipeFile());
                        }
                    }
                }
                if (runAfter) {
                    for (Map.Entry<IProject, IFile> entry : mainRecipesToInstall.entrySet()) {
                        var cfg = ConanPreferenceStore.loadProjectConfig(entry.getKey());
                        ConanIncrementalBuilder.runConanInstall(entry.getKey(), entry.getValue(), cfg, monitor);
                    }
                    for (IProject proj : testPackageProjectsToTest) {
                        ConanProjectModel model = core.getWorkspaceManager().getModel(proj);
                        core.getTestService().runConanTestOnly(proj, model, monitor);
                    }
                }
                core.getWorkspaceManager().refreshLight();
                Display.getDefault().asyncExec(() -> {
                    if (!tableViewer.getTable().isDisposed()) {
                        currentUpdates.removeAll(upgrades);
                        tableViewer.setInput(currentUpdates);
                        statusLabel.setText("Upgraded " + upgrades.size() + " dependency reference(s).");
                    }
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Upgrade failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    @Override
    public void setFocus() {
        if (tableViewer != null) {
            tableViewer.getControl().setFocus();
        }
    }
}
