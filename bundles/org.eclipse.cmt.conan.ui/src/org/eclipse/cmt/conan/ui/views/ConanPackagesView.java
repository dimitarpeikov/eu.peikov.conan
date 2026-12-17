package org.eclipse.cmt.conan.ui.views;

import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.IConanWorkspaceListener;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService.CatalogSnapshot;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService.PackageMetadata;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService.PackageWorkspaceStatus;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService.ProjectRequirementUsage;
import org.eclipse.cmt.conan.core.updates.ConanVersionRange;
import org.eclipse.cmt.conan.core.updates.SemVer;
import org.eclipse.cmt.conan.editors.assist.ConanDependencyVersionDialog;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.core.filesystem.EFS;
import org.eclipse.core.filesystem.IFileStore;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.IAction;
import org.eclipse.jface.action.IMenuManager;
import org.eclipse.jface.action.IToolBarManager;
import org.eclipse.jface.action.MenuManager;
import org.eclipse.jface.action.Separator;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.jface.viewers.TreeViewerColumn;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.program.Program;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Link;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.ui.dialogs.PreferencesUtil;
import org.eclipse.ui.ide.IDE;
import org.eclipse.ui.part.ViewPart;

/**
 * Eclipse view listing the complete set of Conan packages and versions across configured
 * repositories and the local Conan cache.
 * <ul>
 *   <li>Supports grouping by <b>Repository</b> or by <b>Package Name</b></li>
 *   <li>Includes a <b>Project dependencies only</b> filter (for all workspace projects or a single project)</li>
 *   <li>Shows two distinct update indications relative to project ranges:
 *       <b>(B) In-Range Update</b> vs <b>(A) New Release Outside Project Range</b></li>
 *   <li>Compact toolbar with <b>Refresh</b> and a <b>...</b> dropdown menu containing organized sub-items</li>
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
            Map<String, List<String>> reposForPkg,
            PackageWorkspaceStatus status) implements TreeNode {
    }

    private record VersionNode(
            String packageName,
            String version,
            String repos,
            String versionTag,
            ConanVersionRange.UpdateIndication highlight) implements TreeNode {
    }

    private SashForm sashForm;
    private TreeViewer treeViewer;
    private Text filterText;
    private Button projectDepsOnlyCheck;
    private Composite detailsPanel;
    private Label detailsHeaderLabel;
    private Text detailsDescriptionText;
    private Link detailsMetaLink;
    private Label statusLabel;

    private GroupingMode groupingMode = GroupingMode.BY_REPOSITORY;
    private boolean projectDepsOnly = false;
    private boolean updatesOnly = false;
    private boolean showDetailsPanel = true;
    private String selectedProjectFilter = ""; // empty = all workspace projects
    private String activeDetailsPackage = "";
    private final Set<String> inFlightMetadataFetches = ConcurrentHashMap.newKeySet();

    private Color colorInRange;
    private Color colorOutsideRange;
    private Color colorUpToDate;
    private Font boldFont;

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
        GridLayout fl = new GridLayout(2, false);
        fl.marginWidth = 0;
        fl.marginHeight = 0;
        filterBar.setLayout(fl);

        filterText = new Text(filterBar, SWT.BORDER | SWT.SEARCH | SWT.ICON_CANCEL);
        filterText.setMessage("Filter packages, versions, or repositories...");
        filterText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        filterText.addModifyListener(_ -> rebuildTree());

        projectDepsOnlyCheck = new Button(filterBar, SWT.CHECK);
        projectDepsOnlyCheck.setText("Project dependencies only");
        projectDepsOnlyCheck.setToolTipText("Filter the repository package list to dependencies declared by workspace Conan projects");
        projectDepsOnlyCheck.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> {
            projectDepsOnly = projectDepsOnlyCheck.getSelection();
            rebuildTree();
        }));

        // Split pane: packages tree (top) + package description panel (bottom)
        sashForm = new SashForm(container, SWT.VERTICAL);
        sashForm.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        // Tree table
        treeViewer = new TreeViewer(sashForm, SWT.BORDER | SWT.FULL_SELECTION | SWT.V_SCROLL | SWT.H_SCROLL);
        Tree tree = treeViewer.getTree();
        tree.setHeaderVisible(true);
        tree.setLinesVisible(true);

        createColumns();

        // Bottom package description & metadata panel
        detailsPanel = new Composite(sashForm, SWT.BORDER);
        detailsPanel.setLayout(new GridLayout(1, false));

        detailsHeaderLabel = new Label(detailsPanel, SWT.NONE);
        detailsHeaderLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        FontData[] fd = detailsHeaderLabel.getFont().getFontData();
        for (FontData f : fd) {
            f.setStyle(f.getStyle() | SWT.BOLD);
        }
        boldFont = new Font(display, fd);
        detailsHeaderLabel.setFont(boldFont);
        detailsHeaderLabel.setText("Package Description");

        detailsDescriptionText = new Text(detailsPanel, SWT.MULTI | SWT.WRAP | SWT.READ_ONLY | SWT.V_SCROLL);
        detailsDescriptionText.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        detailsDescriptionText.setText("Select a package to view its description, license, homepage, and topics.");

        detailsMetaLink = new Link(detailsPanel, SWT.NONE);
        detailsMetaLink.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        detailsMetaLink.setText("");
        detailsMetaLink.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
            if (e.text != null && (e.text.startsWith("http://") || e.text.startsWith("https://"))) {
                try {
                    URI.create(e.text);
                    Program.launch(e.text);
                } catch (Exception ignored) {
                }
            }
        }));

        sashForm.setWeights(76, 24);

        // Lazy VersionNode creation keeps 1,700+ package catalogs instantaneous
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
                    return buildVersionNodes(p.packageName(), p.allVersions(), p.reposForPkg(), p.status().usages()).toArray();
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
                    return !p.allVersions().isEmpty();
                }
                return false;
            }
        });

        treeViewer.addSelectionChangedListener(_ -> updateDetailsForSelection());

        treeViewer.addDoubleClickListener(_ -> {
            Object sel = treeViewer.getStructuredSelection().getFirstElement();
            if (sel instanceof PackageNode pkgNode && pkgNode.status().isUsedInWorkspace()) {
                openVersionUpdateDialogForPackage(pkgNode);
            } else if (sel instanceof VersionNode vn) {
                openPackageRecipe(vn.packageName(), vn.version(), vn.repos());
            }
        });

        // Right-click context menu on tree
        MenuManager contextMenuMgr = new MenuManager("#PopupMenu");
        contextMenuMgr.setRemoveAllWhenShown(true);
        contextMenuMgr.addMenuListener(this::fillTreeContextMenu);
        Menu contextMenu = contextMenuMgr.createContextMenu(tree);
        tree.setMenu(contextMenu);

        // Status bar
        statusLabel = new Label(container, SWT.NONE);
        statusLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        contributeToolbarAndMenu();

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
        repoCol.getColumn().setWidth(130);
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

        TreeViewerColumn descCol = new TreeViewerColumn(treeViewer, SWT.NONE);
        descCol.getColumn().setText("Description");
        descCol.getColumn().setWidth(300);
        descCol.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                if (element instanceof PackageNode p) {
                    return lookupCachedMetadata(p.packageName()).description();
                }
                return "";
            }
        });
    }

    private PackageMetadata lookupCachedMetadata(String packageName) {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getPackageCatalogService() == null) {
            return PackageMetadata.empty();
        }
        return core.getPackageCatalogService().getSnapshot().getMetadata(packageName);
    }

    private void updateDetailsForSelection() {
        if (detailsHeaderLabel == null || detailsHeaderLabel.isDisposed()) {
            return;
        }
        Object sel = treeViewer.getStructuredSelection().getFirstElement();
        String pkgName = null;
        String version = "";
        String preferredRemote = "";

        if (sel instanceof PackageNode p) {
            pkgName = p.packageName();
            version = p.allVersions().isEmpty() ? "" : p.allVersions().get(0);
            preferredRemote = p.reposForPkg().keySet().stream()
                    .filter(r -> !ConanPackageCatalogService.LOCAL_CACHE_REPO.equals(r))
                    .findFirst().orElse("");
        } else if (sel instanceof VersionNode v) {
            pkgName = v.packageName();
            version = v.version();
            preferredRemote = v.repos().split(",")[0].trim();
        }

        if (pkgName == null || pkgName.isBlank()) {
            activeDetailsPackage = "";
            detailsHeaderLabel.setText("Package Description");
            detailsDescriptionText.setText("Select a package to view its description, license, homepage, and topics.");
            detailsMetaLink.setText("");
            return;
        }

        activeDetailsPackage = pkgName;
        PackageMetadata meta = lookupCachedMetadata(pkgName);
        if (!meta.isEmpty()) {
            renderDetailsPanel(pkgName, version, meta);
            return;
        }

        detailsHeaderLabel.setText(version.isEmpty() ? pkgName : pkgName + "/" + version);
        detailsDescriptionText.setText("Loading package description from Conan repository...");
        detailsMetaLink.setText("");
        triggerMetadataFetch(pkgName, version, preferredRemote);
    }

    private void renderDetailsPanel(String pkgName, String version, PackageMetadata meta) {
        if (detailsHeaderLabel == null || detailsHeaderLabel.isDisposed()) {
            return;
        }
        StringBuilder header = new StringBuilder(version.isEmpty() ? pkgName : pkgName + "/" + version);
        List<String> badges = new ArrayList<>();
        if (!meta.packageType().isBlank()) {
            badges.add(meta.packageType());
        }
        if (!meta.license().isBlank()) {
            badges.add(meta.license());
        }
        if (!badges.isEmpty()) {
            header.append("  [").append(String.join(" • ", badges)).append(']');
        }
        detailsHeaderLabel.setText(header.toString());

        detailsDescriptionText.setText(meta.description().isBlank()
                ? "(No description provided in recipe)"
                : meta.description());

        List<String> metaParts = new ArrayList<>();
        String linkUrl = !meta.homepage().isBlank() ? meta.homepage() : meta.url();
        if (!linkUrl.isBlank()) {
            metaParts.add("Homepage: <a href=\"" + linkUrl + "\">" + linkUrl + "</a>");
        }
        if (!meta.topics().isEmpty()) {
            metaParts.add("Topics: " + String.join(", ", meta.topics()));
        }
        detailsMetaLink.setText(String.join("   |   ", metaParts));
        detailsPanel.layout(true, true);
    }

    private void triggerMetadataFetch(String pkgName, String version, String preferredRemote) {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getPackageCatalogService() == null || pkgName == null || pkgName.isBlank()) {
            return;
        }
        String key = pkgName.toLowerCase();
        if (!inFlightMetadataFetches.add(key)) {
            return;
        }
        ConanPackageCatalogService catalog = core.getPackageCatalogService();
        Job job = Job.create("Fetching Conan package description: " + pkgName, monitor -> {
            try {
                PackageMetadata fetched = catalog.fetchPackageMetadata(pkgName, version, preferredRemote, monitor);
                Display.getDefault().asyncExec(() -> {
                    if (detailsHeaderLabel == null || detailsHeaderLabel.isDisposed()) {
                        return;
                    }
                    if (pkgName.equalsIgnoreCase(activeDetailsPackage)) {
                        if (fetched.isEmpty()) {
                            detailsDescriptionText.setText("(Description unavailable — recipe could not be inspected)");
                        } else {
                            renderDetailsPanel(pkgName, version, fetched);
                        }
                    }
                });
            } finally {
                inFlightMetadataFetches.remove(key);
            }
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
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

    private void contributeToolbarAndMenu() {
        IToolBarManager toolbar = getViewSite().getActionBars().getToolBarManager();

        Action refreshAction = new Action("Refresh") {
            @Override
            public void run() {
                triggerManualRefresh();
            }
        };
        refreshAction.setToolTipText("Collect complete Conan package list from all enabled repositories");
        toolbar.add(refreshAction);

        // Single Eclipse View Menu (⋮) holding grouping, filters, search, update, and schedule sub-items
        IMenuManager viewMenu = getViewSite().getActionBars().getMenuManager();
        viewMenu.setRemoveAllWhenShown(true);
        viewMenu.addMenuListener(this::fillOptionsMenu);
        fillOptionsMenu(viewMenu);
    }

    private void fillOptionsMenu(IMenuManager manager) {
        // Group By submenu
        MenuManager groupMenu = new MenuManager("Group By");
        Action groupByRepoAction = new Action("Repository", IAction.AS_RADIO_BUTTON) {
            @Override
            public void run() {
                if (isChecked()) {
                    groupingMode = GroupingMode.BY_REPOSITORY;
                    rebuildTree();
                }
            }
        };
        groupByRepoAction.setChecked(groupingMode == GroupingMode.BY_REPOSITORY);
        groupMenu.add(groupByRepoAction);

        Action groupByPkgAction = new Action("Package Name", IAction.AS_RADIO_BUTTON) {
            @Override
            public void run() {
                if (isChecked()) {
                    groupingMode = GroupingMode.BY_PACKAGE;
                    rebuildTree();
                }
            }
        };
        groupByPkgAction.setChecked(groupingMode == GroupingMode.BY_PACKAGE);
        groupMenu.add(groupByPkgAction);
        manager.add(groupMenu);

        // Filter submenu
        MenuManager filterMenu = new MenuManager("Filter");
        Action projDepsAction = new Action("Project Dependencies Only", IAction.AS_CHECK_BOX) {
            @Override
            public void run() {
                projectDepsOnly = isChecked();
                if (projectDepsOnlyCheck != null && !projectDepsOnlyCheck.isDisposed()) {
                    projectDepsOnlyCheck.setSelection(projectDepsOnly);
                }
                rebuildTree();
            }
        };
        projDepsAction.setChecked(projectDepsOnly);
        filterMenu.add(projDepsAction);

        Action updatesOnlyAction = new Action("Updates Only (In-Range or Outside Range)", IAction.AS_CHECK_BOX) {
            @Override
            public void run() {
                updatesOnly = isChecked();
                rebuildTree();
            }
        };
        updatesOnlyAction.setChecked(updatesOnly);
        filterMenu.add(updatesOnlyAction);

        // Project Scope submenu
        MenuManager projectScopeMenu = new MenuManager("Project Scope");
        Action allProjectsAction = new Action("All Workspace Projects", IAction.AS_RADIO_BUTTON) {
            @Override
            public void run() {
                if (isChecked()) {
                    selectedProjectFilter = "";
                    rebuildTree();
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
                            projectDepsOnly = true;
                            if (projectDepsOnlyCheck != null && !projectDepsOnlyCheck.isDisposed()) {
                                projectDepsOnlyCheck.setSelection(true);
                            }
                            rebuildTree();
                        }
                    }
                };
                projAction.setChecked(projName.equals(selectedProjectFilter));
                projectScopeMenu.add(projAction);
            }
        }
        filterMenu.add(projectScopeMenu);
        manager.add(filterMenu);

        manager.add(new Separator());

        manager.add(new Action("Search Remote...") {
            @Override
            public void run() {
                InputDialog dlg = new InputDialog(
                        getSite().getShell(),
                        "Search Conan Repositories",
                        "Enter a package name or wildcard pattern to query (e.g. fmt, boost*, spdlog):",
                        "",
                        val -> val == null || val.isBlank() ? "Enter a package name or pattern" : null);
                if (dlg.open() == Window.OK) {
                    triggerPackageSearch(dlg.getValue().trim());
                }
            }
        });

        manager.add(new Action("Update Selected Package Version...") {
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
        });

        manager.add(new Separator());

        Action showDescAction = new Action("Show Description Panel", IAction.AS_CHECK_BOX) {
            @Override
            public void run() {
                showDetailsPanel = isChecked();
                if (sashForm != null && !sashForm.isDisposed()) {
                    sashForm.setMaximizedControl(showDetailsPanel ? null : treeViewer.getTree());
                }
            }
        };
        showDescAction.setChecked(showDetailsPanel);
        manager.add(showDescAction);

        manager.add(new Action("Refresh Schedule Settings...") {
            @Override
            public void run() {
                PreferencesUtil.createPreferenceDialogOn(
                        getSite().getShell(),
                        "org.eclipse.cmt.conan.ui.preferences.main",
                        null,
                        null).open();
                updateStatusBar(0);
            }
        });
    }

    private void fillTreeContextMenu(IMenuManager manager) {
        Object sel = treeViewer.getStructuredSelection().getFirstElement();
        if (sel instanceof PackageNode pkgNode) {
            String latestVer = pkgNode.allVersions().isEmpty() ? "" : pkgNode.allVersions().get(0);
            String preferredRemote = pkgNode.reposForPkg().keySet().stream()
                    .filter(r -> !ConanPackageCatalogService.LOCAL_CACHE_REPO.equals(r))
                    .findFirst().orElse("");
            manager.add(new Action("Open Recipe File") {
                @Override
                public void run() {
                    openPackageRecipe(pkgNode.packageName(), latestVer, pkgNode.repoSummary());
                }
            });
            manager.add(new Action("Fetch Package Description") {
                @Override
                public void run() {
                    triggerMetadataFetch(pkgNode.packageName(), latestVer, preferredRemote);
                }
            });
            if (pkgNode.status().isUsedInWorkspace()) {
                manager.add(new Action("Update '" + pkgNode.packageName() + "' Version / Range...") {
                    @Override
                    public void run() {
                        openVersionUpdateDialogForPackage(pkgNode);
                    }
                });
                List<ProjectRequirementUsage> usages = pkgNode.status().usages();
                if (!usages.isEmpty() && usages.get(0).recipeFile() != null && usages.get(0).recipeFile().exists()) {
                    String projLabel = usages.get(0).project() != null
                            ? usages.get(0).project().getName()
                            : usages.get(0).recipeFile().getName();
                    manager.add(new Action("Open Referencing Project Recipe (" + projLabel + ")") {
                        @Override
                        public void run() {
                            openWorkspaceFile(usages.get(0).recipeFile());
                        }
                    });
                }
            }
            manager.add(new Separator());
        } else if (sel instanceof VersionNode vn) {
            manager.add(new Action("Open Recipe File") {
                @Override
                public void run() {
                    openPackageRecipe(vn.packageName(), vn.version(), vn.repos());
                }
            });
            manager.add(new Separator());
        }
        manager.add(new Action("Refresh Repositories") {
            @Override
            public void run() {
                triggerManualRefresh();
            }
        });
    }

    public void triggerManualRefresh() {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getPackageCatalogService() == null) {
            return;
        }
        statusLabel.setText("Collecting complete package list from configured Conan repositories...");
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
        Map<String, List<ProjectRequirementUsage>> workspaceUsages = filterUsagesByProject(
                catalog.collectWorkspaceUsages(), selectedProjectFilter);

        String filter = filterText != null ? filterText.getText().trim().toLowerCase() : "";

        List<TreeNode> roots = new ArrayList<>();
        int visiblePackageCount = 0;

        if (groupingMode == GroupingMode.BY_REPOSITORY) {
            for (Map.Entry<String, Map<String, List<String>>> repoEntry : snap.packagesByRepository().entrySet()) {
                String repoName = repoEntry.getKey();
                List<PackageNode> pkgNodes = new ArrayList<>();
                for (Map.Entry<String, List<String>> pkgEntry : repoEntry.getValue().entrySet()) {
                    String pkgName = pkgEntry.getKey();
                    List<String> versions = pkgEntry.getValue();
                    List<ProjectRequirementUsage> usages = workspaceUsages.getOrDefault(pkgName, List.of());
                    PackageWorkspaceStatus status = ConanPackageCatalogService.evaluatePackageWorkspaceStatus(versions, usages);
                    if (!matchesFilters(repoName, pkgName, versions, status, filter, projectDepsOnly, updatesOnly)) {
                        continue;
                    }
                    Map<String, List<String>> singleRepoMap = Map.of(repoName, versions);
                    pkgNodes.add(new PackageNode(pkgName, repoName, versions, singleRepoMap, status));
                    visiblePackageCount++;
                }
                if (!pkgNodes.isEmpty() || (filter.isEmpty() && !projectDepsOnly && !updatesOnly)) {
                    roots.add(new RepoNode(repoName, pkgNodes));
                }
            }
        } else {
            Map<String, Map<String, List<String>>> byPkg = snap.packagesByName();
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
                if (!matchesFilters(repoSummary, pkgName, sortedVersions, status, filter, projectDepsOnly, updatesOnly)) {
                    continue;
                }
                roots.add(new PackageNode(pkgName, repoSummary, sortedVersions, reposForPkg, status));
                visiblePackageCount++;
            }
        }

        treeViewer.getTree().setRedraw(false);
        try {
            treeViewer.setInput(roots);
            if (groupingMode == GroupingMode.BY_REPOSITORY) {
                treeViewer.expandToLevel(visiblePackageCount <= 25 ? 2 : 1);
            }
        } finally {
            treeViewer.getTree().setRedraw(true);
        }
        updateStatusBar(visiblePackageCount);
    }

    public static Map<String, List<ProjectRequirementUsage>> filterUsagesByProject(
            Map<String, List<ProjectRequirementUsage>> allUsages,
            String projectName) {
        if (projectName == null || projectName.isBlank() || allUsages == null) {
            return allUsages != null ? allUsages : Map.of();
        }
        Map<String, List<ProjectRequirementUsage>> filtered = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Map.Entry<String, List<ProjectRequirementUsage>> entry : allUsages.entrySet()) {
            List<ProjectRequirementUsage> matching = entry.getValue().stream()
                    .filter(u -> u.project() != null && projectName.equals(u.project().getName()))
                    .toList();
            if (!matching.isEmpty()) {
                filtered.put(entry.getKey(), matching);
            }
        }
        return filtered;
    }

    private static boolean matchesFilters(
            String repoName,
            String pkgName,
            List<String> versions,
            PackageWorkspaceStatus status,
            String filter,
            boolean projectDepsOnly,
            boolean updatesOnly) {
        if (projectDepsOnly && !status.isUsedInWorkspace()) {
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
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null && core.getPackageCatalogService() != null) {
            PackageMetadata meta = core.getPackageCatalogService().getSnapshot().getMetadata(pkgName);
            if (!meta.description().isBlank() && meta.description().toLowerCase().contains(filter)) {
                return true;
            }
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
        List<VersionNode> nodes = new ArrayList<>(sortedVersions.size());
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

    private void openPackageRecipe(String packageName, String version, String preferredRemotes) {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core == null || core.getPackageCatalogService() == null || packageName == null || packageName.isBlank()) {
            return;
        }
        String ref = (version != null && !version.isBlank())
                ? packageName + "/" + version
                : packageName;
        if (statusLabel != null && !statusLabel.isDisposed()) {
            statusLabel.setText("Locating recipe file for '" + ref + "'...");
        }
        ConanPackageCatalogService catalog = core.getPackageCatalogService();
        Job job = Job.create("Opening Conan recipe: " + ref, monitor -> {
            Optional<Path> recipeOpt = catalog.resolvePackageRecipeFile(packageName, version, preferredRemotes, monitor);
            Display.getDefault().asyncExec(() -> {
                if (getSite() == null || getSite().getPage() == null) {
                    return;
                }
                if (recipeOpt.isEmpty()) {
                    if (statusLabel != null && !statusLabel.isDisposed()) {
                        statusLabel.setText("Recipe file for '" + ref + "' could not be found.");
                    }
                    MessageDialog.openInformation(
                            getSite().getShell(),
                            "Open Recipe File",
                            "Could not locate or download the recipe file for '" + ref + "'.\n"
                                    + "Ensure the package exists in your local Conan cache or an enabled remote repository.");
                    return;
                }
                Path recipePath = recipeOpt.get();
                try {
                    openRecipePathInEditor(recipePath);
                    if (statusLabel != null && !statusLabel.isDisposed()) {
                        statusLabel.setText("Opened recipe for '" + ref + "': " + recipePath);
                    }
                } catch (Exception e) {
                    MessageDialog.openError(
                            getSite().getShell(),
                            "Open Recipe File Failed",
                            "Could not open '" + recipePath + "': " + e.getMessage());
                }
            });
            return Status.OK_STATUS;
        });
        job.setUser(true);
        job.schedule();
    }

    private void openRecipePathInEditor(Path recipePath) throws Exception {
        URI uri = recipePath.toAbsolutePath().normalize().toUri();
        IFile[] wsFiles = ResourcesPlugin.getWorkspace().getRoot().findFilesForLocationURI(uri);
        for (IFile wsFile : wsFiles) {
            if (wsFile != null && wsFile.exists()) {
                IDE.openEditor(getSite().getPage(), wsFile);
                return;
            }
        }
        IFileStore fileStore = EFS.getLocalFileSystem().getStore(uri);
        IDE.openEditorOnFileStore(getSite().getPage(), fileStore);
    }

    private void openWorkspaceFile(IFile file) {
        if (file != null && file.exists()) {
            try {
                IDE.openEditor(getSite().getPage(), file);
            } catch (Exception ignored) {
            }
        }
    }

    private void updateStatusBar(int visibleEntries) {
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
        int totalPkgCount = snap.getAllPackageNames().size();
        long ts = catalog.getLastRefreshEpochMs();
        String timeStr = ts <= 0L
                ? "Never (click 'Refresh')"
                : DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                        .withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochMilli(ts));
        String schedStr = catalog.isAutoRefreshEnabled()
                ? "every " + catalog.getRefreshPeriodHours() + "h"
                : "manual";
        String scopeStr = projectDepsOnly
                ? (selectedProjectFilter.isEmpty() ? " | Filter: Project deps" : " | Filter: " + selectedProjectFilter)
                : "";
        statusLabel.setText("Showing " + visibleEntries + " of " + totalPkgCount + " package(s) across "
                + repoCount + " repo(s)" + scopeStr + " | Refreshed: " + timeStr + " | Schedule: " + schedStr);
    }

    @Override
    public void onCatalogUpdated(CatalogSnapshot snapshot) {
        Display.getDefault().asyncExec(this::rebuildTree);
    }

    @Override
    public void onPackageMetadataUpdated(String packageName, PackageMetadata metadata) {
        Display.getDefault().asyncExec(() -> {
            if (treeViewer != null && !treeViewer.getTree().isDisposed()) {
                treeViewer.refresh(true);
            }
            if (packageName != null && packageName.equalsIgnoreCase(activeDetailsPackage)) {
                updateDetailsForSelection();
            }
        });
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
        if (boldFont != null) {
            boldFont.dispose();
        }
        super.dispose();
    }
}
