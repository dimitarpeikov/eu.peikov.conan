package org.eclipse.cmt.conan.ui.views;

import java.util.List;

import org.eclipse.cmt.conan.builder.ConanIncrementalBuilder;
import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.ConanDependencyNode;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.model.IConanWorkspaceListener;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.cmt.conan.ui.handlers.PushConanPackageHandler;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.IToolBarManager;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IViewPart;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.dialogs.PreferencesUtil;
import org.eclipse.ui.ide.IDE;
import org.eclipse.ui.part.ViewPart;

/**
 * View displaying all Conan projects in the workspace and their resolved dependency trees.
 */
public class ConanDependenciesView extends ViewPart implements IConanWorkspaceListener {

    public static final String VIEW_ID = "org.eclipse.cmt.conan.ui.views.dependencies";

    private TreeViewer treeViewer;
    private ConanWorkspaceManager workspaceManager;

    @Override
    public void createPartControl(Composite parent) {
        workspaceManager = ConanCorePlugin.getDefault().getWorkspaceManager();
        treeViewer = new TreeViewer(parent, SWT.MULTI | SWT.H_SCROLL | SWT.V_SCROLL | SWT.BORDER);
        treeViewer.setContentProvider(new DependencyTreeContentProvider());
        treeViewer.setLabelProvider(new DependencyTreeLabelProvider());
        treeViewer.setInput(workspaceManager.getAllModels());

        treeViewer.addDoubleClickListener(event -> {
            Object first = treeViewer.getStructuredSelection().getFirstElement();
            if (first instanceof ConanProjectModel model && model.getRecipeFile() != null) {
                try {
                    IDE.openEditor(getSite().getPage(), model.getRecipeFile());
                } catch (Exception ignored) {
                }
            }
        });

        contributeToolbar();
        workspaceManager.addListener(this);
    }

    private void contributeToolbar() {
        IToolBarManager mgr = getViewSite().getActionBars().getToolBarManager();

        Action refreshAction = new Action("Resolve Graph (Conan CLI)") {
            @Override
            public void run() {
                resolveSelectedOrAll();
            }
        };
        refreshAction.setToolTipText("Resolve full Conan dependency graph via 'conan graph info'");
        mgr.add(refreshAction);

        Action installAction = new Action("Conan Install") {
            @Override
            public void run() {
                ConanProjectModel model = getSelectedModel();
                if (model != null) {
                    runInstall(model);
                }
            }
        };
        installAction.setToolTipText("Run 'conan install' for selected project");
        mgr.add(installAction);

        Action pushAction = new Action("Push Package...") {
            @Override
            public void run() {
                ConanProjectModel model = getSelectedModel();
                if (model != null) {
                    PushConanPackageHandler.openPushDialog(getSite().getShell(), model.getProject());
                }
            }
        };
        pushAction.setToolTipText("Push/upload Conan package to Local Registry or Sonatype Nexus");
        mgr.add(pushAction);

        Action updatesAction = new Action("Check Updates") {
            @Override
            public void run() {
                ConanProjectModel model = getSelectedModel();
                try {
                    IWorkbenchPage page = getSite().getPage();
                    IViewPart view = page.showView(ConanUpdatesView.VIEW_ID);
                    if (view instanceof ConanUpdatesView updatesView) {
                        updatesView.triggerCheckUpdates(model != null ? model.getProject() : null);
                    }
                } catch (Exception ignored) {
                }
            }
        };
        updatesAction.setToolTipText("Check Conan registries for package updates");
        mgr.add(updatesAction);

        Action settingsAction = new Action("Project Settings") {
            @Override
            public void run() {
                ConanProjectModel model = getSelectedModel();
                if (model != null) {
                    PreferencesUtil.createPropertyDialogOn(
                            getSite().getShell(),
                            model.getProject(),
                            "org.eclipse.cmt.conan.ui.properties.main",
                            null,
                            null).open();
                }
            }
        };
        settingsAction.setToolTipText("Open Conan C++ settings for selected project");
        mgr.add(settingsAction);
    }

    private ConanProjectModel getSelectedModel() {
        Object sel = treeViewer.getStructuredSelection().getFirstElement();
        if (sel instanceof ConanProjectModel m) {
            return m;
        }
        return null;
    }

    private void resolveSelectedOrAll() {
        ConanProjectModel selected = getSelectedModel();
        List<IProject> targets = selected != null
                ? List.of(selected.getProject())
                : workspaceManager.getConanProjects();
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Resolving Conan dependency graphs", monitor -> {
            for (IProject p : targets) {
                if (monitor.isCanceled()) {
                    break;
                }
                workspaceManager.resolveDependencyGraph(p, monitor);
            }
            return Status.OK_STATUS;
        });
        job.setUser(true);
        job.schedule();
    }

    private void runInstall(ConanProjectModel model) {
        IProject project = model.getProject();
        IFile recipe = model.getRecipeFile();
        if (recipe == null) {
            return;
        }
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Conan install (" + project.getName() + ")", monitor -> {
            try {
                ConanIncrementalBuilder.runConanInstall(project, recipe, model.getConfig(), monitor);
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Conan install failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    @Override
    public void onWorkspaceModelsChanged() {
        Display.getDefault().asyncExec(() -> {
            if (treeViewer != null && !treeViewer.getControl().isDisposed()) {
                treeViewer.setInput(workspaceManager.getAllModels());
                treeViewer.expandToLevel(2);
            }
        });
    }

    @Override
    public void setFocus() {
        if (treeViewer != null) {
            treeViewer.getControl().setFocus();
        }
    }

    @Override
    public void dispose() {
        if (workspaceManager != null) {
            workspaceManager.removeListener(this);
        }
        super.dispose();
    }

    private static final class DependencyTreeContentProvider implements ITreeContentProvider {
        @Override
        public Object[] getElements(Object inputElement) {
            if (inputElement instanceof List<?> list) {
                return list.toArray();
            }
            return new Object[0];
        }

        @Override
        public Object[] getChildren(Object parentElement) {
            if (parentElement instanceof ConanProjectModel model && model.getDependencyRoot() != null) {
                return model.getDependencyRoot().getChildren().toArray();
            }
            if (parentElement instanceof ConanDependencyNode node) {
                return node.getChildren().toArray();
            }
            return new Object[0];
        }

        @Override
        public Object getParent(Object element) {
            return null;
        }

        @Override
        public boolean hasChildren(Object element) {
            return getChildren(element).length > 0;
        }
    }

    private static final class DependencyTreeLabelProvider extends LabelProvider {
        @Override
        public String getText(Object element) {
            if (element instanceof ConanProjectModel model) {
                String recipeName = model.getRecipeFile() != null ? model.getRecipeFile().getName() : "no recipe";
                String profile = model.getConfig() != null ? model.getConfig().hostProfile() : "default";
                String graphState = model.isGraphResolvedFromCli() ? "resolved" : "declared";
                return model.getProject().getName() + "  [" + recipeName + " | profile: " + profile + " | " + graphState + "]";
            }
            if (element instanceof ConanDependencyNode node) {
                return node.toString() + " (" + node.getContext() + ")";
            }
            return super.getText(element);
        }
    }
}
