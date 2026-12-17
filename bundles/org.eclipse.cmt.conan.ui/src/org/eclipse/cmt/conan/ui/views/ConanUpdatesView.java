package org.eclipse.cmt.conan.ui.views;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.cmt.conan.builder.ConanIncrementalBuilder;
import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.model.IConanWorkspaceListener;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.updates.ConanConflictDetector;
import org.eclipse.cmt.conan.core.updates.ConanDependencyConflict;
import org.eclipse.cmt.conan.core.updates.ConanDependencyConflict.ConstraintSource;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService.CatalogSnapshot;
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
import org.eclipse.jface.action.IAction;
import org.eclipse.jface.action.IMenuManager;
import org.eclipse.jface.action.IToolBarManager;
import org.eclipse.jface.action.MenuManager;
import org.eclipse.jface.action.Separator;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.TabFolder;
import org.eclipse.swt.widgets.TabItem;
import org.eclipse.swt.widgets.Table;
import org.eclipse.ui.ide.IDE;
import org.eclipse.ui.part.ViewPart;

/**
 * View that scans configured Conan registries for newer dependency versions, detects transitive
 * dependency version conflicts across workspace projects (and cached packages), and allows
 * upgrading or aligning project dependencies directly in conanfile.txt / conanfile.py.
 * <ul>
 *   <li>Reuses already-collected registry data from {@link ConanPackageCatalogService} and
 *       prior update checks to avoid redundant remote queries; offers explicit force-refresh
 *       from remotes in the ⋮ view menu</li>
 *   <li>Includes a dedicated <b>Version Conflicts</b> tab highlighting incompatible transitive
 *       version constraints and stale local cache recipes with one-click alignment actions</li>
 *   <li>Compact toolbar with <b>Refresh</b> and a single Eclipse View Menu (⋮)</li>
 * </ul>
 */
public class ConanUpdatesView extends ViewPart
        implements ConanPackageCatalogService.ICatalogListener, IConanWorkspaceListener {

    public static final String VIEW_ID = "org.eclipse.cmt.conan.ui.views.updates";

    private static final String UPDATES_TAB_TITLE = "Package Updates";
    private static final String CONFLICTS_TAB_TITLE = "Version Conflicts";
    private static final int TAB_UPDATES = 0;
    private static final int TAB_CONFLICTS = 1;

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private TabFolder tabFolder;
    private TabItem updatesTab;
    private TabItem conflictsTab;
    private TableViewer tableViewer;
    private TableViewer conflictsViewer;
    private Label statusLabel;

    private Color colorConflict;
    private Color colorCacheStale;

    private List<ConanPackageUpdate> allUpdates = new ArrayList<>();
    private List<ConanDependencyConflict> allConflicts = new ArrayList<>();
    private String selectedProjectFilter = ""; // empty = all workspace projects
    private boolean hasScannedOnce = false;

    @Override
    public void createPartControl(Composite parent) {
        Display display = parent.getDisplay();
        colorConflict = new Color(display, 200, 35, 35);
        colorCacheStale = new Color(display, 195, 115, 0);

        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(1, false));

        statusLabel = new Label(container, SWT.NONE);
        statusLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        statusLabel.setText("Click 'Refresh' to check configured Conan registries for package updates.");

        tabFolder = new TabFolder(container, SWT.NONE);
        tabFolder.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        // Tab 0: Package Updates
        updatesTab = new TabItem(tabFolder, SWT.NONE);
        updatesTab.setText(UPDATES_TAB_TITLE);
        tableViewer = new TableViewer(tabFolder, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI);
        Table table = tableViewer.getTable();
        table.setHeaderVisible(true);
        table.setLinesVisible(true);

        createUpdateColumn("Project", 130, u -> u.project().getName(), _ -> null);
        createUpdateColumn("Recipe", 175, u -> u.recipeFile() != null
                ? u.recipeFile().getProjectRelativePath().toString()
                : "", _ -> null);
        createUpdateColumn("Package", 140, u -> u.requirement().name(), _ -> null);
        createUpdateColumn("Current", 110, ConanPackageUpdate::currentVersion, _ -> null);
        createUpdateColumn("In-Range (B)", 95, u -> u.latestInRangeVersion() != null ? u.latestInRangeVersion() : "-",
                _ -> null);
        createUpdateColumn("Latest (A)", 95, ConanPackageUpdate::latestVersion, _ -> null);
        createUpdateColumn("Scope / Update", 195, this::formatUpdateScope,
                u -> isUpdateInvolvedInConflict(u) ? colorConflict : null);
        createUpdateColumn("Remote", 120, ConanPackageUpdate::sourceRemote, _ -> null);

        tableViewer.setContentProvider(ArrayContentProvider.getInstance());
        tableViewer.setInput(List.of());
        tableViewer.addDoubleClickListener(_ -> openSelectedRecipe());

        MenuManager contextMenuMgr = new MenuManager("#PopupMenu");
        contextMenuMgr.setRemoveAllWhenShown(true);
        contextMenuMgr.addMenuListener(this::fillContextMenu);
        Menu contextMenu = contextMenuMgr.createContextMenu(table);
        table.setMenu(contextMenu);
        updatesTab.setControl(table);

        // Tab 1: Version Conflicts
        conflictsTab = new TabItem(tabFolder, SWT.NONE);
        conflictsTab.setText(CONFLICTS_TAB_TITLE);
        conflictsViewer = new TableViewer(tabFolder, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table conflictsTable = conflictsViewer.getTable();
        conflictsTable.setHeaderVisible(true);
        conflictsTable.setLinesVisible(true);

        createConflictColumn("Affected Project", 145, ConanDependencyConflict::rootProjectName, _ -> null);
        createConflictColumn("Type", 130, ConanDependencyConflict::formatKindLabel,
                c -> c.kind() == ConanDependencyConflict.Kind.VERSION_CONFLICT ? colorConflict : colorCacheStale);
        createConflictColumn("Package", 110, ConanDependencyConflict::packageName, _ -> null);
        createConflictColumn("Conflicting Constraints", 330, ConanDependencyConflict::formatConstraintsSummary,
                c -> c.kind() == ConanDependencyConflict.Kind.VERSION_CONFLICT ? colorConflict : colorCacheStale);
        createConflictColumn("Suggested Fix", 170, ConanUpdatesView::formatSuggestedFix, _ -> null);
        createConflictColumn("Details", 340, ConanDependencyConflict::summary, _ -> null);

        conflictsViewer.setContentProvider(ArrayContentProvider.getInstance());
        conflictsViewer.setInput(List.of());
        conflictsViewer.addDoubleClickListener(_ -> openPrimaryConflictRecipe());

        MenuManager conflictMenuMgr = new MenuManager("#ConflictsPopupMenu");
        conflictMenuMgr.setRemoveAllWhenShown(true);
        conflictMenuMgr.addMenuListener(this::fillConflictsContextMenu);
        Menu conflictMenu = conflictMenuMgr.createContextMenu(conflictsTable);
        conflictsTable.setMenu(conflictMenu);
        conflictsTab.setControl(conflictsTable);

        contributeToolbarAndMenu();

        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null) {
            if (core.getPackageCatalogService() != null) {
                core.getPackageCatalogService().addListener(this);
            }
            if (core.getWorkspaceManager() != null) {
                core.getWorkspaceManager().addListener(this);
            }
            if (core.getUpdateService() != null && core.getUpdateService().hasCachedRegistryData()) {
                triggerCheckUpdates(null, false);
            } else {
                refreshConflictsOnlyAsync();
            }
        }
    }

    @Override
    public void dispose() {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null) {
            if (core.getPackageCatalogService() != null) {
                core.getPackageCatalogService().removeListener(this);
            }
            if (core.getWorkspaceManager() != null) {
                core.getWorkspaceManager().removeListener(this);
            }
        }
        if (colorConflict != null) {
            colorConflict.dispose();
        }
        if (colorCacheStale != null) {
            colorCacheStale.dispose();
        }
        super.dispose();
    }

    @Override
    public void onCatalogUpdated(CatalogSnapshot snapshot) {
        Display display = Display.getDefault();
        if (display == null || display.isDisposed()) {
            return;
        }
        display.asyncExec(() -> {
            if (tableViewer != null && !tableViewer.getTable().isDisposed()) {
                triggerCheckUpdates(resolveScopedProject(), false);
            }
        });
    }

    @Override
    public void onWorkspaceModelsChanged() {
        Display display = Display.getDefault();
        if (display == null || display.isDisposed()) {
            return;
        }
        display.asyncExec(() -> {
            ConanCorePlugin core = ConanCorePlugin.getDefault();
            if (tableViewer == null || tableViewer.getTable().isDisposed()
                    || core == null || core.getUpdateService() == null) {
                return;
            }
            if (core.getUpdateService().hasCachedRegistryData()) {
                triggerCheckUpdates(resolveScopedProject(), false);
            } else {
                refreshConflictsOnlyAsync();
            }
        });
    }

    private String formatUpdateScope(ConanPackageUpdate u) {
        String scope = switch (u.indication()) {
            case NEW_IN_RANGE -> "[B] In-Range";
            case NEW_OUTSIDE_RANGE -> "[A] Outside Range";
            case BOTH_IN_AND_OUTSIDE_RANGE -> "[A+B] In & Outside";
            case UP_TO_DATE -> "Up to date";
        };
        String base = scope + " (" + u.changeType().name() + ")";
        return isUpdateInvolvedInConflict(u) ? "[CONFLICT] " + base : base;
    }

    private static String formatSuggestedFix(ConanDependencyConflict c) {
        if (c.kind() == ConanDependencyConflict.Kind.CACHE_STALE_CONFLICT) {
            return "Run 'conan create'";
        }
        if (c.suggestedVersionSpec() != null && !c.suggestedVersionSpec().isBlank()) {
            return "Align to " + c.suggestedVersionSpec();
        }
        return "Align recipe versions";
    }

    private boolean isUpdateInvolvedInConflict(ConanPackageUpdate u) {
        if (u == null || u.project() == null || allConflicts.isEmpty()) {
            return false;
        }
        String projName = u.project().getName();
        String pkgName = u.requirement().name();
        for (ConanDependencyConflict c : allConflicts) {
            if (!pkgName.equalsIgnoreCase(c.packageName())) {
                continue;
            }
            if (projName.equalsIgnoreCase(c.rootProjectName())) {
                return true;
            }
            for (ConstraintSource src : c.constraints()) {
                if (projName.equalsIgnoreCase(src.ownerName())) {
                    return true;
                }
            }
        }
        return false;
    }

    private void createUpdateColumn(
            String title,
            int width,
            java.util.function.Function<ConanPackageUpdate, String> textFn,
            java.util.function.Function<ConanPackageUpdate, Color> colorFn) {
        TableViewerColumn col = new TableViewerColumn(tableViewer, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof ConanPackageUpdate u ? textFn.apply(u) : "";
            }

            @Override
            public Color getForeground(Object element) {
                return element instanceof ConanPackageUpdate u ? colorFn.apply(u) : null;
            }
        });
    }

    private void createConflictColumn(
            String title,
            int width,
            java.util.function.Function<ConanDependencyConflict, String> textFn,
            java.util.function.Function<ConanDependencyConflict, Color> colorFn) {
        TableViewerColumn col = new TableViewerColumn(conflictsViewer, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof ConanDependencyConflict c ? textFn.apply(c) : "";
            }

            @Override
            public Color getForeground(Object element) {
                return element instanceof ConanDependencyConflict c ? colorFn.apply(c) : null;
            }
        });
    }

    private void contributeToolbarAndMenu() {
        IToolBarManager toolbar = getViewSite().getActionBars().getToolBarManager();

        Action refreshAction = new Action("Refresh") {
            @Override
            public void run() {
                triggerCheckUpdates(resolveScopedProject(), false);
            }
        };
        refreshAction.setToolTipText(
                "Evaluate package updates and version conflicts using collected registry data (use ⋮ > Refresh from Remotes to force re-query)");
        toolbar.add(refreshAction);

        // Single Eclipse View Menu (⋮) holding scope, force-refresh, conflict, upgrade, and recipe actions
        IMenuManager viewMenu = getViewSite().getActionBars().getMenuManager();
        viewMenu.setRemoveAllWhenShown(true);
        viewMenu.addMenuListener(this::fillOptionsMenu);
        fillOptionsMenu(viewMenu);
    }

    private void fillOptionsMenu(IMenuManager manager) {
        List<ConanPackageUpdate> selected = getSelectedUpdates();
        List<ConanPackageUpdate> visible = getVisibleUpdates();
        ConanDependencyConflict selectedConflict = getSelectedConflict();

        // Project Scope submenu
        MenuManager projectScopeMenu = new MenuManager("Project Scope");
        Action allProjectsAction = new Action("All Workspace Projects", IAction.AS_RADIO_BUTTON) {
            @Override
            public void run() {
                if (isChecked()) {
                    selectedProjectFilter = "";
                    refreshTableView();
                }
            }
        };
        allProjectsAction.setChecked(selectedProjectFilter.isEmpty());
        projectScopeMenu.add(allProjectsAction);

        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null && core.getWorkspaceManager() != null) {
            for (IProject project : core.getWorkspaceManager().getConanProjects()) {
                String projName = project.getName();
                Action projAction = new Action(projName, IAction.AS_RADIO_BUTTON) {
                    @Override
                    public void run() {
                        if (isChecked()) {
                            selectedProjectFilter = projName;
                            refreshTableView();
                        }
                    }
                };
                projAction.setChecked(projName.equals(selectedProjectFilter));
                projectScopeMenu.add(projAction);
            }
        }
        manager.add(projectScopeMenu);

        manager.add(new Action("Check for Updates (All Projects)") {
            @Override
            public void run() {
                selectedProjectFilter = "";
                triggerCheckUpdates(null, false);
            }
        });

        manager.add(new Action("Refresh from Remotes (Force)") {
            @Override
            public void run() {
                triggerCheckUpdates(resolveScopedProject(), true);
            }
        });

        manager.add(new Separator());

        Action upgradeSelected = new Action("Upgrade Selected") {
            @Override
            public void run() {
                upgradeSelectedItems();
            }
        };
        upgradeSelected.setEnabled(!selected.isEmpty());
        manager.add(upgradeSelected);

        Action chooseVersion = new Action("Choose Version / Range...") {
            @Override
            public void run() {
                chooseVersionForSelected();
            }
        };
        chooseVersion.setEnabled(!selected.isEmpty());
        manager.add(chooseVersion);

        Action upgradeAll = new Action(selectedProjectFilter.isEmpty()
                ? "Upgrade All"
                : "Upgrade All (" + selectedProjectFilter + ")") {
            @Override
            public void run() {
                List<ConanPackageUpdate> targets = getVisibleUpdates();
                if (!targets.isEmpty()) {
                    applyUpgrades(targets, null);
                }
            }
        };
        upgradeAll.setEnabled(!visible.isEmpty());
        manager.add(upgradeAll);

        manager.add(new Separator());

        manager.add(new Action("Show Version Conflicts (" + getVisibleConflicts().size() + ")") {
            @Override
            public void run() {
                if (tabFolder != null && !tabFolder.isDisposed()) {
                    tabFolder.setSelection(TAB_CONFLICTS);
                }
            }
        });

        if (selectedConflict != null
                && selectedConflict.kind() == ConanDependencyConflict.Kind.VERSION_CONFLICT
                && !selectedConflict.getOutdatedWorkspaceConstraints().isEmpty()) {
            manager.add(new Action("Align Conflict to '" + selectedConflict.suggestedVersionSpec() + "'...") {
                @Override
                public void run() {
                    alignConflict(selectedConflict);
                }
            });
        }

        manager.add(new Separator());

        Action openRecipe = new Action("Open Recipe File") {
            @Override
            public void run() {
                if (tabFolder != null && !tabFolder.isDisposed() && tabFolder.getSelectionIndex() == TAB_CONFLICTS) {
                    openPrimaryConflictRecipe();
                } else {
                    openSelectedRecipe();
                }
            }
        };
        openRecipe.setEnabled(
                (!selected.isEmpty() && selected.get(0).recipeFile() != null && selected.get(0).recipeFile().exists())
                        || selectedConflict != null);
        manager.add(openRecipe);
    }

    private void fillContextMenu(IMenuManager manager) {
        List<ConanPackageUpdate> selected = getSelectedUpdates();
        if (!selected.isEmpty()) {
            manager.add(new Action("Upgrade Selected") {
                @Override
                public void run() {
                    upgradeSelectedItems();
                }
            });
            manager.add(new Action("Choose Version / Range...") {
                @Override
                public void run() {
                    chooseVersionForSelected();
                }
            });
            if (selected.get(0).recipeFile() != null && selected.get(0).recipeFile().exists()) {
                manager.add(new Action("Open Recipe File") {
                    @Override
                    public void run() {
                        openSelectedRecipe();
                    }
                });
            }
            if (isUpdateInvolvedInConflict(selected.get(0))) {
                manager.add(new Action("View Related Version Conflict") {
                    @Override
                    public void run() {
                        if (tabFolder != null && !tabFolder.isDisposed()) {
                            tabFolder.setSelection(TAB_CONFLICTS);
                        }
                    }
                });
            }
            manager.add(new Separator());
        }
        List<ConanPackageUpdate> visible = getVisibleUpdates();
        if (!visible.isEmpty()) {
            manager.add(new Action("Upgrade All") {
                @Override
                public void run() {
                    applyUpgrades(visible, null);
                }
            });
        }
        manager.add(new Action("Refresh Updates") {
            @Override
            public void run() {
                triggerCheckUpdates(resolveScopedProject(), false);
            }
        });
        manager.add(new Action("Refresh from Remotes (Force)") {
            @Override
            public void run() {
                triggerCheckUpdates(resolveScopedProject(), true);
            }
        });
    }

    private void fillConflictsContextMenu(IMenuManager manager) {
        ConanDependencyConflict conflict = getSelectedConflict();
        if (conflict != null) {
            if (conflict.kind() == ConanDependencyConflict.Kind.VERSION_CONFLICT
                    && !conflict.getOutdatedWorkspaceConstraints().isEmpty()) {
                manager.add(new Action("Align '" + conflict.packageName() + "' to '"
                        + conflict.suggestedVersionSpec() + "'...") {
                    @Override
                    public void run() {
                        alignConflict(conflict);
                    }
                });
            } else if (conflict.kind() == ConanDependencyConflict.Kind.CACHE_STALE_CONFLICT) {
                for (ConstraintSource src : conflict.constraints()) {
                    if (src.fromLocalCache() && src.project() != null) {
                        IProject proj = src.project();
                        manager.add(new Action("Run 'conan create .' on '" + proj.getName() + "' (Refresh Cache)") {
                            @Override
                            public void run() {
                                runConanCreateOnProjects(List.of(proj));
                            }
                        });
                    }
                }
            }

            Set<IFile> addedFiles = new LinkedHashSet<>();
            for (ConstraintSource src : conflict.constraints()) {
                if (src.recipeFile() != null && src.recipeFile().exists() && addedFiles.add(src.recipeFile())) {
                    IFile file = src.recipeFile();
                    String label = file.getProject().getName() + "/" + file.getProjectRelativePath();
                    manager.add(new Action("Open Recipe: " + label) {
                        @Override
                        public void run() {
                            openFileInEditor(file);
                        }
                    });
                }
            }
            manager.add(new Separator());
        }
        manager.add(new Action("Refresh") {
            @Override
            public void run() {
                triggerCheckUpdates(resolveScopedProject(), false);
            }
        });
    }

    private List<ConanPackageUpdate> getSelectedUpdates() {
        List<ConanPackageUpdate> items = new ArrayList<>();
        if (tableViewer == null || tableViewer.getTable().isDisposed()) {
            return items;
        }
        IStructuredSelection sel = tableViewer.getStructuredSelection();
        for (Object o : sel.toList()) {
            if (o instanceof ConanPackageUpdate u) {
                items.add(u);
            }
        }
        return items;
    }

    private ConanDependencyConflict getSelectedConflict() {
        if (conflictsViewer == null || conflictsViewer.getTable().isDisposed()) {
            return null;
        }
        Object first = conflictsViewer.getStructuredSelection().getFirstElement();
        return first instanceof ConanDependencyConflict c ? c : null;
    }

    private List<ConanPackageUpdate> getVisibleUpdates() {
        if (selectedProjectFilter.isEmpty()) {
            return new ArrayList<>(allUpdates);
        }
        List<ConanPackageUpdate> filtered = new ArrayList<>();
        for (ConanPackageUpdate u : allUpdates) {
            if (u.project() != null && selectedProjectFilter.equals(u.project().getName())) {
                filtered.add(u);
            }
        }
        return filtered;
    }

    private List<ConanDependencyConflict> getVisibleConflicts() {
        if (selectedProjectFilter.isEmpty()) {
            return new ArrayList<>(allConflicts);
        }
        List<ConanDependencyConflict> filtered = new ArrayList<>();
        for (ConanDependencyConflict c : allConflicts) {
            boolean matches = selectedProjectFilter.equalsIgnoreCase(c.rootProjectName())
                    || c.constraints().stream().anyMatch(s -> selectedProjectFilter.equalsIgnoreCase(s.ownerName()));
            if (matches) {
                filtered.add(c);
            }
        }
        return filtered;
    }

    private IProject resolveScopedProject() {
        if (selectedProjectFilter.isEmpty()) {
            return null;
        }
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getWorkspaceManager() == null) {
            return null;
        }
        for (IProject p : core.getWorkspaceManager().getConanProjects()) {
            if (selectedProjectFilter.equals(p.getName())) {
                return p;
            }
        }
        return null;
    }

    private void upgradeSelectedItems() {
        List<ConanPackageUpdate> items = getSelectedUpdates();
        if (items.isEmpty()) {
            MessageDialog.openInformation(getSite().getShell(), "Upgrade Selected",
                    "Select one or more package update rows to upgrade.");
            return;
        }
        applyUpgrades(items, null);
    }

    private void chooseVersionForSelected() {
        List<ConanPackageUpdate> items = getSelectedUpdates();
        if (items.isEmpty()) {
            MessageDialog.openInformation(getSite().getShell(), "Choose Version / Range",
                    "Select a package update row to choose its target version or range.");
            return;
        }
        ConanPackageUpdate update = items.get(0);
        ConanDependencyVersionDialog dlg = new ConanDependencyVersionDialog(
                getSite().getShell(),
                update.requirement().name(),
                update.currentVersion(),
                update.availableVersions());
        if (dlg.open() == Window.OK && !dlg.getSelectedVersionSpec().isBlank()) {
            applyUpgrades(List.of(update), dlg.getSelectedVersionSpec());
        }
    }

    private void openSelectedRecipe() {
        List<ConanPackageUpdate> items = getSelectedUpdates();
        if (items.isEmpty()) {
            return;
        }
        openFileInEditor(items.get(0).recipeFile());
    }

    private void openPrimaryConflictRecipe() {
        ConanDependencyConflict conflict = getSelectedConflict();
        if (conflict == null) {
            return;
        }
        List<ConstraintSource> outdated = conflict.getOutdatedWorkspaceConstraints();
        if (!outdated.isEmpty()) {
            openFileInEditor(outdated.get(0).recipeFile());
            return;
        }
        for (ConstraintSource src : conflict.constraints()) {
            if (src.recipeFile() != null && src.recipeFile().exists()) {
                openFileInEditor(src.recipeFile());
                return;
            }
        }
    }

    private void openFileInEditor(IFile file) {
        if (file != null && file.exists()) {
            try {
                IDE.openEditor(getSite().getPage(), file);
            } catch (Exception ignored) {
            }
        }
    }

    private void alignConflict(ConanDependencyConflict conflict) {
        List<ConstraintSource> outdated = conflict.getOutdatedWorkspaceConstraints();
        if (outdated.isEmpty() || conflict.suggestedVersionSpec() == null || conflict.suggestedVersionSpec().isBlank()) {
            return;
        }
        String owners = outdated.stream()
                .map(ConstraintSource::ownerName)
                .distinct()
                .collect(Collectors.joining(", "));
        boolean runCreate = MessageDialog.openQuestion(
                getSite().getShell(),
                "Align Conflicting Dependency Version",
                "Update '" + conflict.packageName() + "' to '" + conflict.suggestedVersionSpec()
                        + "' in " + outdated.size() + " recipe file(s) (" + owners + ")?\n\n"
                        + "Click Yes to also run 'conan create .' on updated dependency project(s) so "
                        + "downstream projects (" + conflict.rootProjectName() + ") resolve the new version immediately, "
                        + "or No to only update the recipe file(s).");

        ConanCorePlugin core = ConanCorePlugin.getDefault();
        ConanUpdateService updateService = core.getUpdateService();
        if (runCreate) {
            ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        }
        Job job = Job.create("Aligning '" + conflict.packageName() + "' version constraints", monitor -> {
            try {
                Set<IProject> projectsToCreate = new LinkedHashSet<>();
                for (ConstraintSource src : outdated) {
                    updateService.applyUpgrade(src.recipeFile(), src.requirement(), conflict.suggestedVersionSpec(), monitor);
                    if (runCreate && src.project() != null) {
                        projectsToCreate.add(src.project());
                    }
                }
                if (runCreate) {
                    List<IProject> orderedProjects = ConanConflictDetector.computeTopologicalProjects(
                            core.getWorkspaceManager().getAllModels(), projectsToCreate);
                    for (IProject proj : orderedProjects) {
                        if (monitor.isCanceled()) {
                            break;
                        }
                        core.getTestService().runConanCreateTestPackage(proj, monitor);
                    }
                }
                core.getWorkspaceManager().refreshLight();
                Display.getDefault().asyncExec(() -> {
                    if (tableViewer != null && !tableViewer.getTable().isDisposed()) {
                        triggerCheckUpdates(resolveScopedProject(), false);
                    }
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Failed aligning dependency conflict", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void runConanCreateOnProjects(List<IProject> projects) {
        if (projects == null || projects.isEmpty()) {
            return;
        }
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        Job job = Job.create("Running 'conan create .' to refresh local cache", monitor -> {
            try {
                List<IProject> ordered = ConanConflictDetector.computeTopologicalProjects(
                        core.getWorkspaceManager().getAllModels(), new LinkedHashSet<>(projects));
                for (IProject proj : ordered) {
                    if (monitor.isCanceled()) {
                        break;
                    }
                    core.getTestService().runConanCreateTestPackage(proj, monitor);
                }
                core.getWorkspaceManager().refreshLight();
                Display.getDefault().asyncExec(() -> {
                    if (tableViewer != null && !tableViewer.getTable().isDisposed()) {
                        triggerCheckUpdates(resolveScopedProject(), false);
                    }
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "conan create failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void refreshTableView() {
        if (tableViewer == null || tableViewer.getTable().isDisposed()) {
            return;
        }
        List<ConanPackageUpdate> visibleUpdates = getVisibleUpdates();
        List<ConanDependencyConflict> visibleConflicts = getVisibleConflicts();
        tableViewer.setInput(visibleUpdates);
        tableViewer.refresh(true);
        conflictsViewer.setInput(visibleConflicts);
        conflictsViewer.refresh(true);

        updatesTab.setText(visibleUpdates.isEmpty()
                ? UPDATES_TAB_TITLE
                : UPDATES_TAB_TITLE + " (" + visibleUpdates.size() + ")");
        conflictsTab.setText(visibleConflicts.isEmpty()
                ? CONFLICTS_TAB_TITLE
                : CONFLICTS_TAB_TITLE + " (" + visibleConflicts.size() + ")");

        ConanCorePlugin core = ConanCorePlugin.getDefault();
        long collectedTs = (core != null && core.getUpdateService() != null)
                ? core.getUpdateService().getLastCollectedEpochMs()
                : 0L;
        String collectedInfo = collectedTs > 0L
                ? " | Registry data: " + TIME_FMT.format(Instant.ofEpochMilli(collectedTs))
                : "";
        String conflictInfo = visibleConflicts.isEmpty()
                ? ""
                : " | ⚠ " + visibleConflicts.size() + " version conflict(s) detected (see '"
                        + CONFLICTS_TAB_TITLE + "' tab)";

        statusLabel.setForeground(visibleConflicts.isEmpty() ? null : colorConflict);

        if (!hasScannedOnce) {
            String scope = selectedProjectFilter.isEmpty() ? "" : " (Scope: " + selectedProjectFilter + ")";
            statusLabel.setText("Click 'Refresh' to check configured Conan registries for package updates"
                    + scope + "." + conflictInfo);
        } else if (visibleUpdates.isEmpty()) {
            String base = selectedProjectFilter.isEmpty()
                    ? "All checked Conan dependencies are up to date."
                    : "All checked Conan dependencies for '" + selectedProjectFilter + "' are up to date.";
            statusLabel.setText(base + conflictInfo + collectedInfo);
        } else {
            String scope = selectedProjectFilter.isEmpty()
                    ? ""
                    : " in '" + selectedProjectFilter + "'";
            statusLabel.setText(visibleUpdates.size() + " package update(s) available" + scope + "."
                    + conflictInfo + collectedInfo);
        }
    }

    private void refreshConflictsOnlyAsync() {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getWorkspaceManager() == null || core.getUpdateService() == null) {
            return;
        }
        List<ConanProjectModel> allModels = core.getWorkspaceManager().getAllModels();
        ConanUpdateService updateService = core.getUpdateService();
        Job job = Job.create("Checking Conan dependency conflicts", monitor -> {
            List<ConanDependencyConflict> conflicts = updateService.detectConflicts(allModels);
            Display.getDefault().asyncExec(() -> {
                if (tableViewer != null && !tableViewer.getTable().isDisposed()) {
                    allConflicts = new ArrayList<>(conflicts);
                    refreshTableView();
                }
            });
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    public void triggerCheckUpdates(IProject specificProject) {
        triggerCheckUpdates(specificProject, false);
    }

    public void triggerCheckUpdates(IProject specificProject, boolean forceRemoteRefresh) {
        selectedProjectFilter = specificProject != null ? specificProject.getName() : "";

        ConanCorePlugin core = ConanCorePlugin.getDefault();
        ConanWorkspaceManager wsMgr = core.getWorkspaceManager();
        ConanUpdateService updateService = core.getUpdateService();

        List<ConanProjectModel> allModels = wsMgr.getAllModels();
        List<ConanProjectModel> targets = specificProject != null
                ? List.of(wsMgr.buildLightModel(specificProject))
                : allModels;

        if (targets.isEmpty()) {
            if (statusLabel != null && !statusLabel.isDisposed()) {
                statusLabel.setText("No Conan projects found in workspace.");
            }
            return;
        }
        boolean willContactRemotes = forceRemoteRefresh || !updateService.hasCachedRegistryData();
        if (statusLabel != null && !statusLabel.isDisposed()) {
            statusLabel.setForeground(null);
            if (willContactRemotes) {
                statusLabel.setText(specificProject != null
                        ? "Scanning Conan registries for '" + specificProject.getName() + "'..."
                        : "Scanning Conan registries for package updates...");
            } else {
                statusLabel.setText("Evaluating package updates and conflicts from cached registry data...");
            }
        }
        if (willContactRemotes) {
            ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        }

        Job job = Job.create(
                forceRemoteRefresh ? "Refreshing Conan package updates from remotes" : "Checking Conan package updates",
                monitor -> {
                    List<ConanPackageUpdate> found = new ArrayList<>(
                            updateService.checkUpdates(targets, forceRemoteRefresh, monitor));
                    List<ConanDependencyConflict> conflicts = new ArrayList<>(
                            updateService.detectConflicts(allModels));
                    Display.getDefault().asyncExec(() -> {
                        if (tableViewer != null && !tableViewer.getTable().isDisposed()) {
                            hasScannedOnce = true;
                            allUpdates = found;
                            allConflicts = conflicts;
                            refreshTableView();
                        }
                    });
                    return Status.OK_STATUS;
                });
        job.setUser(willContactRemotes);
        job.schedule();
    }

    private void applyUpgrades(List<ConanPackageUpdate> upgrades, String overrideVersion) {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        List<ConanProjectModel> allModels = core.getWorkspaceManager().getAllModels();

        // Pre-upgrade what-if impact analysis across the full workspace dependency graph
        List<ConanConflictDetector.ProposedUpgrade> proposed = new ArrayList<>();
        for (ConanPackageUpdate u : upgrades) {
            if (u.project() != null && !ConanWorkspaceManager.isTestPackageRecipe(u.recipeFile())) {
                String target = overrideVersion != null ? overrideVersion : u.latestVersion();
                proposed.add(new ConanConflictDetector.ProposedUpgrade(
                        u.project().getName(), u.requirement().name(), target));
            }
        }
        ConanConflictDetector.UpgradeImpact impact = ConanConflictDetector.simulateWorkspaceUpgrades(
                allModels, proposed, core.getPackageCatalogService());

        List<ConstraintSource> extraAlignments = new ArrayList<>();
        Map<ConstraintSource, String> extraAlignmentSpecs = new LinkedHashMap<>();
        if (impact.hasConflicts()) {
            StringBuilder msg = new StringBuilder();
            msg.append("Applying this upgrade will introduce ")
                    .append(impact.resultingConflicts().size())
                    .append(" dependency version conflict(s) in the workspace graph:\n\n");
            int shown = 0;
            for (ConanDependencyConflict c : impact.resultingConflicts()) {
                if (shown++ < 5) {
                    msg.append("• ").append(c.summary()).append('\n');
                }
            }
            if (impact.resultingConflicts().size() > 5) {
                msg.append("• ... and ").append(impact.resultingConflicts().size() - 5).append(" more\n");
            }

            boolean canAutoAlign = !impact.additionalImpactedConstraints().isEmpty();
            String[] buttons;
            if (canAutoAlign) {
                String impactedOwners = impact.additionalImpactedConstraints().stream()
                        .map(ConstraintSource::ownerName)
                        .distinct()
                        .collect(Collectors.joining(", "));
                msg.append("\nImpacted workspace project(s): ").append(impactedOwners)
                        .append("\nYou can align all impacted workspace recipes together now to keep the composition compatible.");
                buttons = new String[] { "Upgrade & Align All (" + impact.additionalImpactedConstraints().size() + " extra)",
                        "Upgrade Selected Only", "Cancel" };
            } else {
                buttons = new String[] { "Upgrade Selected Only", "Cancel" };
            }

            MessageDialog impactDlg = new MessageDialog(
                    getSite().getShell(),
                    "Dependency Graph Impact Warning",
                    null,
                    msg.toString(),
                    MessageDialog.WARNING,
                    buttons,
                    0);
            int choice = impactDlg.open();
            if (canAutoAlign) {
                if (choice == 2 || choice < 0) {
                    return;
                }
                if (choice == 0) {
                    for (ConanDependencyConflict c : impact.resultingConflicts()) {
                        for (ConstraintSource src : c.constraints()) {
                            if (impact.additionalImpactedConstraints().contains(src)
                                    && src.isEditableWorkspaceRecipe()
                                    && c.suggestedVersionSpec() != null
                                    && !c.suggestedVersionSpec().isBlank()) {
                                extraAlignments.add(src);
                                extraAlignmentSpecs.put(src, c.suggestedVersionSpec());
                            }
                        }
                    }
                }
            } else if (choice == 1 || choice < 0) {
                return;
            }
        }

        int totalChanges = upgrades.size() + extraAlignments.size();
        boolean runAfter = MessageDialog.openQuestion(
                getSite().getShell(),
                "Upgrade Conan Dependencies",
                "Upgrade " + totalChanges + " dependency reference(s) in recipe file(s)?\n"
                        + "Click Yes to also run 'conan create' (for upstream workspace libraries in dependency order) / "
                        + "'conan install' (main recipes) / 'conan test' (test_package) afterwards, "
                        + "or No to only update the recipe files.");

        ConanUpdateService updateService = core.getUpdateService();
        if (runAfter) {
            ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        }
        Job job = Job.create("Upgrading Conan dependencies", monitor -> {
            try {
                Map<IProject, IFile> mainRecipesToInstall = new LinkedHashMap<>();
                Set<IProject> testPackageProjectsToTest = new LinkedHashSet<>();
                Set<IProject> libraryProjectsToCreate = new LinkedHashSet<>();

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
                for (ConstraintSource src : extraAlignments) {
                    String alignedSpec = extraAlignmentSpecs.get(src);
                    if (alignedSpec != null && !alignedSpec.isBlank()) {
                        updateService.applyUpgrade(src.recipeFile(), src.requirement(), alignedSpec, monitor);
                        if (runAfter && src.project() != null) {
                            libraryProjectsToCreate.add(src.project());
                        }
                    }
                }
                if (runAfter) {
                    List<ConanProjectModel> freshModels = core.getWorkspaceManager().getAllModels();
                    // Rebuild upstream workspace libraries first in bottom-up topological order
                    List<IProject> orderedCreates = ConanConflictDetector.computeTopologicalProjects(
                            freshModels, libraryProjectsToCreate);
                    for (IProject proj : orderedCreates) {
                        if (monitor.isCanceled()) {
                            break;
                        }
                        core.getTestService().runConanCreateTestPackage(proj, monitor);
                    }
                    // Then install main recipes in topological order
                    List<IProject> orderedInstalls = ConanConflictDetector.computeTopologicalProjects(
                            freshModels, mainRecipesToInstall.keySet());
                    for (IProject proj : orderedInstalls) {
                        if (monitor.isCanceled()) {
                            break;
                        }
                        if (libraryProjectsToCreate.contains(proj)) {
                            continue;
                        }
                        var cfg = ConanPreferenceStore.loadProjectConfig(proj);
                        ConanIncrementalBuilder.runConanInstall(proj, mainRecipesToInstall.get(proj), cfg, monitor);
                    }
                    for (IProject proj : testPackageProjectsToTest) {
                        if (monitor.isCanceled()) {
                            break;
                        }
                        ConanProjectModel model = core.getWorkspaceManager().getModel(proj);
                        core.getTestService().runConanTestOnly(proj, model, monitor);
                    }
                }
                core.getWorkspaceManager().refreshLight();
                List<ConanDependencyConflict> updatedConflicts = new ArrayList<>(
                        updateService.detectConflicts(core.getWorkspaceManager().getAllModels()));
                Display.getDefault().asyncExec(() -> {
                    if (tableViewer != null && !tableViewer.getTable().isDisposed()) {
                        allUpdates.removeAll(upgrades);
                        allConflicts = updatedConflicts;
                        refreshTableView();
                        statusLabel.setText("Upgraded " + totalChanges + " dependency reference(s)."
                                + (updatedConflicts.isEmpty()
                                        ? ""
                                        : " | ⚠ " + updatedConflicts.size() + " version conflict(s) remaining."));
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
        if (tabFolder != null && !tabFolder.isDisposed()) {
            tabFolder.setFocus();
        }
    }
}
