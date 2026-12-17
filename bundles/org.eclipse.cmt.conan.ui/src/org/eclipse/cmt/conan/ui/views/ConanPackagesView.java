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
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.IConanWorkspaceListener;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService.CatalogSnapshot;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService.PackageWorkspaceStatus;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService.ProjectRequirementUsage;
import org.eclipse.cmt.conan.core.updates.ConanVersionRange;
import org.eclipse.cmt.conan.core.updates.SemVer;
import org.eclipse.cmt.conan.editors.assist.ConanDependencyVersionDialog;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.IAction;
import org.eclipse.jface.action.IToolBarManager;
import org.eclipse.jface.action.Separator;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.jface.viewers.TreeViewerColumn;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.ui.dialogs.PreferencesUtil;
import org.eclipse.ui.ide.IDE;
import org.eclipse.ui.part.ViewPart;

/**
 * Eclipse view listing Conan packages and versions across configured repositories and the local cache.
 * <ul>
 *   <li>Supports grouping by <b>Repository</b> or by <b>Package Name</b></li>
 *   <li>Shows two distinct update indications relative to workspace project ranges:
 *       <b>(B) In-Range Update</b> vs <b>(A) New Release Outside Project Range</b></li>
 *   <li>Supports manual refresh button and scheduled automatic refresh (configured in Preferences &gt; Conan C++)</li>
 * </ul>
 */
public class ConanPackagesView extends ViewPart
        implements ConanPackageCatalogService.ICatalogListener, IConanWorkspaceListener {

    public static final String VIEW_ID = "org.eclipse.cmt.conan.ui.views.packages";

    public enum GroupingMode {
        BY_REPOSITORY,
        BY_PACKAGE
    }

    private sealed interface TreeNode permits RepoNode, PackageNode, VersionNode {
    }

    private record RepoNode(String repoName, List<PackageNode> packages) implements TreeNode {
    }

    private record PackageNode(
            String packageName,
            String repoSummary,
            List<String> allVersions,
            PackageWorkspaceStatus status,
            List<VersionNode> versionNodes) implements TreeNode {
    }

    private record VersionNode(
            String packageName,
            String version,
            String repos,
            String versionTag,
            ConanVersionRange.UpdateIndication highlight) implements TreeNode {
    }

    private TreeViewer treeViewer;
    private Text filterText;
    private Button workspaceOnlyCheck;
    private Button updatesOnlyCheck;
    private Label statusLabel;

    private GroupingMode groupingMode = GroupingMode.BY_REPOSITORY;
    private Color colorInRange;
    private Color colorOutsideRange;
    private Color colorUpToDate;

    @Override
    public void createPartControl(Composite parent) {
        Display display = parent.getDisplay();
        colorInRange = new Color(display, 0, 145, 110);       // Teal/green for Indication B (In-Range update)
        colorOutsideRange = new Color(display, 215, 105, 0);  // Amber/orange for Indication A (Outside-Range release)
        colorUpToDate = new Color(display, 95, 130, 95);

        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(1, false));

        // Top filter bar
        Composite filterBar = new Composite(container, SWT.NONE);
        filterBar.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        GridLayout fl = new GridLayout(3, false);
        fl.marginWidth = 0;
        fl.marginHeight = 0;
        filterBar.setLayout(fl);

        filterText = new Text(filterBar, SWT.BORDER | SWT.SEARCH | SWT.ICON_CANCEL);
        filterText.setMessage("Filter packages, versions, or repositories...");
        filterText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        filterText.addModifyListener(e -> rebuildTree());

        workspaceOnlyCheck = new Button(filterBar, SWT.CHECK);
        workspaceOnlyCheck.setText("Workspace only");
        workspaceOnlyCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> rebuildTree()));

        updatesOnlyCheck = new Button(filterBar, SWT.CHECK);
        updatesOnlyCheck.setText("Updates only");
        updatesOnlyCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> rebuildTree()));

        // Tree table
        treeViewer = new TreeViewer(container, SWT.BORDER | SWT.FULL_SELECTION | SWT.V_SCROLL | SWT.H_SCROLL);
        Tree tree = treeViewer.getTree();
        tree.setHeaderVisible(true);
        tree.setLinesVisible(true);
        tree.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        createColumns();

        treeViewer.setContentProvider(new ITreeContentProvider() {
            @Override
            public Object[] getElements(Object inputElement) {
                return inputElement instanceof List<?> list ? list.toArray() : new Object[0];
            }

            @Override
            public Object[] getChildren(Object parentElement) {
                if (parentElement instanceof RepoNode r) {
                    return r.packages().toArray();
                }
                if (parentElement instanceof PackageNode p) {
                    return p.versionNodes().toArray();
                }
                return new Object[0];
            }

            @Override
            public Object getParent(Object element) {
                return null;
            }

            @Override
            public boolean hasChildren(Object element) {
                if (element instanceof RepoNode r) {
                    return !r.packages().isEmpty();
                }
                if (element instanceof PackageNode p) {
                    return !p.versionNodes().isEmpty();
                }
                return false;
            }
        });

        treeViewer.addDoubleClickListener(event -> {
            Object sel = treeViewer.getStructuredSelection().getFirstElement();
            if (sel instanceof PackageNode pkgNode && pkgNode.status().isUsedInWorkspace()) {
                openVersionUpdateDialogForPackage(pkgNode);
            } else if (sel instanceof VersionNode vn) {
                openRecipeForPackage(vn.packageName());
            }
        });

        // Status bar
        statusLabel = new Label(container, SWT.NONE);
        statusLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        contributeToolbar();

        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null) {
            if (core.getPackageCatalogService() != null) {
                core.getPackageCatalogService().addListener(this);
            }
            if (core.getWorkspaceManager() != null) {
                core.getWorkspaceManager().addListener(this);
            }
        }

        rebuildTree();
    }

    private void createColumns() {
        TreeViewerColumn nameCol = new TreeViewerColumn(treeViewer, SWT.NONE);
        nameCol.getColumn().setText("Package / Repository / Version");
        nameCol.getColumn().setWidth(230);
        nameCol.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                if (element instanceof RepoNode r) {
                    return r.repoName() + " (" + r.packages().size() + ")";
                }
                if (element instanceof PackageNode p) {
                    return p.packageName();
                }
                if (element instanceof VersionNode v) {
                    return v.version();
                }
                return "";
            }
        });

        TreeViewerColumn versionsCol = new TreeViewerColumn(treeViewer, SWT.NONE);
        versionsCol.getColumn().setText("Latest / Count");
        versionsCol.getColumn().setWidth(145);
        versionsCol.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                if (element instanceof PackageNode p) {
                    String latest = p.allVersions().isEmpty() ? "-" : p.allVersions().get(0);
                    return latest + " (" + p.allVersions().size() + " ver)";
                }
                if (element instanceof VersionNode v) {
                    return v.versionTag();
                }
                return "";
            }

            @Override
            public Color getForeground(Object element) {
                if (element instanceof VersionNode v) {
                    return colorForIndication(v.highlight());
                }
                return null;
            }
        });

        TreeViewerColumn usageCol = new TreeViewerColumn(treeViewer, SWT.NONE);
        usageCol.getColumn().setText("Workspace Project Range");
        usageCol.getColumn().setWidth(210);
        usageCol.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                if (element instanceof PackageNode p && p.status().isUsedInWorkspace()) {
                    return p.status().usages().stream()
                            .map(u -> u.project().getName() + ": " + u.requirement().version())
                            .collect(Collectors.joining(", "));
                }
                return "";
            }
        });

        TreeViewerColumn statusCol = new TreeViewerColumn(treeViewer, SWT.NONE);
        statusCol.getColumn().setText("Update Indication (B: In-Range / A: Outside Range)");
        statusCol.getColumn().setWidth(290);
        statusCol.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                if (element instanceof PackageNode p) {
                    return formatUpdateIndication(p.status());
                }
                return "";
            }

            @Override
            public Color getForeground(Object element) {
                if (element instanceof PackageNode p && p.status().isUsedInWorkspace()) {
                    return colorForIndication(p.status().indication());
                }
                return null;
            }
        });

        TreeViewerColumn repoCol = new TreeViewerColumn(treeViewer, SWT.NONE);
        repoCol.getColumn().setText("Repository");
        repoCol.getColumn().setWidth(140);
        repoCol.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                if (element instanceof RepoNode r) {
                    return r.repoName();
                }
                if (element instanceof PackageNode p) {
                    return p.repoSummary();
                }
                if (element instanceof VersionNode v) {
                    return v.repos();
                }
                return "";
            }
        });
    }

    private Color colorForIndication(ConanVersionRange.UpdateIndication indication) {
        if (indication == null) {
            return null;
        }
        return switch (indication) {
            case NEW_IN_RANGE -> colorInRange;
            case NEW_OUTSIDE_RANGE, BOTH_IN_AND_OUTSIDE_RANGE -> colorOutsideRange;
            case UP_TO_DATE -> colorUpToDate;
        };
    }

    public static String formatUpdateIndication(PackageWorkspaceStatus status) {
        if (status == null || !status.isUsedInWorkspace()) {
            return "";
        }
        return switch (status.indication()) {
            case UP_TO_DATE -> "Up to date";
            case NEW_IN_RANGE -> "[B] New in range: " + nonNull(status.latestInRange());
            case NEW_OUTSIDE_RANGE -> "[A] New release (outside range): " + nonNull(status.latestOverall());
            case BOTH_IN_AND_OUTSIDE_RANGE ->
                    "[B] In range: " + nonNull(status.latestInRange())
                            + "  |  [A] New release: " + nonNull(status.latestOverall());
        };
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }

    private void contributeToolbar() {
        IToolBarManager mgr = getViewSite().getActionBars().getToolBarManager();

        Action refreshAction = new Action("Refresh Repositories") {
            @Override
            public void run() {
                triggerManualRefresh();
            }
        };
        refreshAction.setToolTipText("Collect latest Conan packages and versions from all enabled repositories");
        mgr.add(refreshAction);

        Action searchAction = new Action("Search Remote...") {
            @Override
            public void run() {
                InputDialog dlg = new InputDialog(
                        getSite().getShell(),
                        "Search Conan Repositories",
                        "Enter a package name or wildcard pattern to query (e.g. fmt, boost*, spdlog):",
                        "fmt",
                        val -> val == null || val.isBlank() ? "Enter a package name or pattern" : null);
                if (dlg.open() == Window.OK) {
                    triggerPackageSearch(dlg.getValue().trim());
                }
            }
        };
        searchAction.setToolTipText("Query configured Conan remotes for a specific package or wildcard");
        mgr.add(searchAction);

        mgr.add(new Separator());

        Action groupByRepoAction = new Action("Group by Repository", IAction.AS_RADIO_BUTTON) {
            @Override
            public void run() {
                if (isChecked()) {
                    groupingMode = GroupingMode.BY_REPOSITORY;
                    rebuildTree();
                }
            }
        };
        groupByRepoAction.setChecked(true);
        mgr.add(groupByRepoAction);

        Action groupByPkgAction = new Action("Group by Package", IAction.AS_RADIO_BUTTON) {
            @Override
            public void run() {
                if (isChecked()) {
                    groupingMode = GroupingMode.BY_PACKAGE;
                    rebuildTree();
                }
            }
        };
        mgr.add(groupByPkgAction);

        mgr.add(new Separator());

        Action updateDepAction = new Action("Update Version...") {
            @Override
            public void run() {
                Object sel = treeViewer.getStructuredSelection().getFirstElement();
                if (sel instanceof PackageNode pkgNode) {
                    openVersionUpdateDialogForPackage(pkgNode);
                } else {
                    MessageDialog.openInformation(getSite().getShell(), "Update Package Version",
                            "Select a package used by a workspace project to update its version or range.");
                }
            }
        };
        mgr.add(updateDepAction);

        Action settingsAction = new Action("Schedule...") {
            @Override
            public void run() {
                PreferencesUtil.createPreferenceDialogOn(
                        getSite().getShell(),
                        "org.eclipse.cmt.conan.ui.preferences.main",
                        null,
                        null).open();
                updateStatusBar();
            }
        };
        settingsAction.setToolTipText("Configure automatic repository refresh schedule (default: every 24h)");
        mgr.add(settingsAction);
    }

    public void triggerManualRefresh() {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getPackageCatalogService() == null) {
            return;
        }
        statusLabel.setText("Refreshing Conan package repositories...");
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        ConanPackageCatalogService catalog = core.getPackageCatalogService();

        Job job = Job.create("Refreshing Conan package repositories", monitor -> {
            catalog.refreshAll(monitor);
            return Status.OK_STATUS;
        });
        job.setUser(true);
        job.schedule();
    }

    private void triggerPackageSearch(String pattern) {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getPackageCatalogService() == null) {
            return;
        }
        statusLabel.setText("Searching Conan repositories for '" + pattern + "'...");
        ConanPackageCatalogService catalog = core.getPackageCatalogService();

        Job job = Job.create("Searching Conan repositories for " + pattern, monitor -> {
            catalog.queryAndCachePackageVersions(pattern, monitor);
            return Status.OK_STATUS;
        });
        job.setUser(true);
        job.schedule();
    }

    private void rebuildTree() {
        if (treeViewer == null || treeViewer.getTree().isDisposed()) {
            return;
        }
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getPackageCatalogService() == null) {
            return;
        }
        ConanPackageCatalogService catalog = core.getPackageCatalogService();
        CatalogSnapshot snap = catalog.getSnapshot();
        Map<String, List<ProjectRequirementUsage>> workspaceUsages = catalog.collectWorkspaceUsages();

        String filter = filterText != null ? filterText.getText().trim().toLowerCase() : "";
        boolean workspaceOnly = workspaceOnlyCheck != null && workspaceOnlyCheck.getSelection();
        boolean updatesOnly = updatesOnlyCheck != null && updatesOnlyCheck.getSelection();

        List<TreeNode> roots = new ArrayList<>();
        if (groupingMode == GroupingMode.BY_REPOSITORY) {
            for (Map.Entry<String, Map<String, List<String>>> repoEntry : snap.packagesByRepository().entrySet()) {
                String repoName = repoEntry.getKey();
                List<PackageNode> pkgNodes = new ArrayList<>();
                for (Map.Entry<String, List<String>> pkgEntry : repoEntry.getValue().entrySet()) {
                    String pkgName = pkgEntry.getKey();
                    List<String> versions = pkgEntry.getValue();
                    List<ProjectRequirementUsage> usages = workspaceUsages.getOrDefault(pkgName, List.of());
                    PackageWorkspaceStatus status = ConanPackageCatalogService.evaluatePackageWorkspaceStatus(versions, usages);
                    if (!matchesFilters(repoName, pkgName, versions, status, filter, workspaceOnly, updatesOnly)) {
                        continue;
                    }
                    Map<String, List<String>> singleRepoMap = Map.of(repoName, versions);
                    List<VersionNode> versionNodes = buildVersionNodes(pkgName, versions, singleRepoMap, usages);
                    pkgNodes.add(new PackageNode(pkgName, repoName, versions, status, versionNodes));
                }
                if (!pkgNodes.isEmpty()) {
                    roots.add(new RepoNode(repoName, pkgNodes));
                }
            }
        } else {
            Map<String, Map<String, List<String>>> byPkg = snap.packagesByName();
            // Also include workspace-declared packages that haven't been fetched yet
            Map<String, Map<String, List<String>>> combined = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            combined.putAll(byPkg);
            for (String wsPkg : workspaceUsages.keySet()) {
                combined.putIfAbsent(wsPkg, Map.of());
            }

            for (Map.Entry<String, Map<String, List<String>>> pkgEntry : combined.entrySet()) {
                String pkgName = pkgEntry.getKey();
                Map<String, List<String>> reposForPkg = pkgEntry.getValue();
                Set<String> merged = new LinkedHashSet<>();
                for (List<String> vers : reposForPkg.values()) {
                    merged.addAll(vers);
                }
                List<String> sortedVersions = ConanVersionRange.sortVersionStringsDescending(new ArrayList<>(merged));
                String repoSummary = reposForPkg.isEmpty() ? "(not cached)" : String.join(", ", reposForPkg.keySet());
                List<ProjectRequirementUsage> usages = workspaceUsages.getOrDefault(pkgName, List.of());
                PackageWorkspaceStatus status = ConanPackageCatalogService.evaluatePackageWorkspaceStatus(sortedVersions, usages);
                if (!matchesFilters(repoSummary, pkgName, sortedVersions, status, filter, workspaceOnly, updatesOnly)) {
                    continue;
                }
                List<VersionNode> versionNodes = buildVersionNodes(pkgName, sortedVersions, reposForPkg, usages);
                roots.add(new PackageNode(pkgName, repoSummary, sortedVersions, status, versionNodes));
            }
        }

        treeViewer.setInput(roots);
        if (groupingMode == GroupingMode.BY_REPOSITORY) {
            treeViewer.expandToLevel(2);
        }
        updateStatusBar();
    }

    private static boolean matchesFilters(
            String repoName,
            String pkgName,
            List<String> versions,
            PackageWorkspaceStatus status,
            String filter,
            boolean workspaceOnly,
            boolean updatesOnly) {
        if (workspaceOnly && !status.isUsedInWorkspace()) {
            return false;
        }
        if (updatesOnly && (!status.isUsedInWorkspace()
                || status.indication() == ConanVersionRange.UpdateIndication.UP_TO_DATE)) {
            return false;
        }
        if (filter.isEmpty()) {
            return true;
        }
        if (pkgName.toLowerCase().contains(filter) || repoName.toLowerCase().contains(filter)) {
            return true;
        }
        for (String v : versions) {
            if (v.toLowerCase().contains(filter)) {
                return true;
            }
        }
        return false;
    }

    private static List<VersionNode> buildVersionNodes(
            String pkgName,
            List<String> sortedVersions,
            Map<String, List<String>> reposForPkg,
            List<ProjectRequirementUsage> usages) {
        List<VersionNode> nodes = new ArrayList<>();
        for (String ver : sortedVersions) {
            List<String> providingRepos = new ArrayList<>();
            for (Map.Entry<String, List<String>> re : reposForPkg.entrySet()) {
                if (re.getValue().contains(ver)) {
                    providingRepos.add(re.getKey());
                }
            }
            String tag = "";
            ConanVersionRange.UpdateIndication highlight = null;

            if (usages != null && !usages.isEmpty()) {
                SemVer sv = SemVer.parse(ver);
                boolean inAnyRange = false;
                boolean newerOutside = false;
                boolean newerInRange = false;
                for (ProjectRequirementUsage u : usages) {
                    ConanVersionRange r = ConanVersionRange.parse(u.requirement().version());
                    if (r.matches(sv)) {
                        inAnyRange = true;
                        SemVer inst = SemVer.parse(u.installedVersion());
                        SemVer ref = inst != null ? inst : r.getLowerBound();
                        if (r.isRange() && sv != null && ref != null && sv.compareTo(ref) > 0) {
                            newerInRange = true;
                        }
                    } else if (sv != null && !sv.isPreRelease()) {
                        SemVer bound = r.getUpperBound() != null ? r.getUpperBound()
                                : (r.getExactVersion() != null ? r.getExactVersion() : r.getLowerBound());
                        if (bound != null && sv.compareTo(bound) >= 0) {
                            newerOutside = true;
                        }
                    }
                }
                if (newerInRange) {
                    tag = "[B] Newer in range";
                    highlight = ConanVersionRange.UpdateIndication.NEW_IN_RANGE;
                } else if (inAnyRange) {
                    tag = "Matches project range";
                    highlight = ConanVersionRange.UpdateIndication.UP_TO_DATE;
                } else if (newerOutside) {
                    tag = "[A] Newer (outside range)";
                    highlight = ConanVersionRange.UpdateIndication.NEW_OUTSIDE_RANGE;
                }
            }
            nodes.add(new VersionNode(pkgName, ver, String.join(", ", providingRepos), tag, highlight));
        }
        return nodes;
    }

    private void openVersionUpdateDialogForPackage(PackageNode pkgNode) {
        List<ProjectRequirementUsage> usages = pkgNode.status().usages();
        String initialSpec = usages.isEmpty() ? "" : usages.get(0).requirement().version();
        ConanDependencyVersionDialog dlg = new ConanDependencyVersionDialog(
                getSite().getShell(),
                pkgNode.packageName(),
                initialSpec,
                pkgNode.allVersions());
        if (dlg.open() != Window.OK) {
            return;
        }
        String newVersionSpec = dlg.getSelectedVersionSpec();
        if (usages.isEmpty() || newVersionSpec.isBlank()) {
            return;
        }
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        Job job = Job.create("Updating " + pkgNode.packageName() + " version", monitor -> {
            try {
                for (ProjectRequirementUsage u : usages) {
                    core.getUpdateService().applyUpgrade(u.recipeFile(), u.requirement(), newVersionSpec, monitor);
                }
                core.getWorkspaceManager().refreshLight();
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Failed updating dependency", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void openRecipeForPackage(String packageName) {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getPackageCatalogService() == null) {
            return;
        }
        List<ProjectRequirementUsage> usages = core.getPackageCatalogService()
                .collectWorkspaceUsages()
                .getOrDefault(packageName, List.of());
        if (!usages.isEmpty() && usages.get(0).recipeFile() != null && usages.get(0).recipeFile().exists()) {
            try {
                IDE.openEditor(getSite().getPage(), usages.get(0).recipeFile());
            } catch (Exception ignored) {
            }
        }
    }

    private void updateStatusBar() {
        if (statusLabel == null || statusLabel.isDisposed()) {
            return;
        }
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getPackageCatalogService() == null) {
            return;
        }
        ConanPackageCatalogService catalog = core.getPackageCatalogService();
        CatalogSnapshot snap = catalog.getSnapshot();
        int repoCount = snap.packagesByRepository().size();
        int pkgCount = snap.getAllPackageNames().size();
        long ts = catalog.getLastRefreshEpochMs();
        String timeStr = ts <= 0L
                ? "Never (click 'Refresh Repositories')"
                : DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                        .withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochMilli(ts));
        String schedStr = catalog.isAutoRefreshEnabled()
                ? "every " + catalog.getRefreshPeriodHours() + "h"
                : "manual only";
        statusLabel.setText(pkgCount + " package(s) across " + repoCount + " repository(ies) | Last refresh: "
                + timeStr + " | Schedule: " + schedStr);
    }

    @Override
    public void onCatalogUpdated(CatalogSnapshot snapshot) {
        Display.getDefault().asyncExec(this::rebuildTree);
    }

    @Override
    public void onWorkspaceModelsChanged() {
        Display.getDefault().asyncExec(this::rebuildTree);
    }

    @Override
    public void setFocus() {
        if (treeViewer != null && !treeViewer.getTree().isDisposed()) {
            treeViewer.getControl().setFocus();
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
        if (colorInRange != null) {
            colorInRange.dispose();
        }
        if (colorOutsideRange != null) {
            colorOutsideRange.dispose();
        }
        if (colorUpToDate != null) {
            colorUpToDate.dispose();
        }
        super.dispose();
    }
}
