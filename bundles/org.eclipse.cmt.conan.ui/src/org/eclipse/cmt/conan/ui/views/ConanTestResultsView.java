package org.eclipse.cmt.conan.ui.views;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.model.IConanWorkspaceListener;
import org.eclipse.cmt.conan.core.testing.ConanBenchmarkResult;
import org.eclipse.cmt.conan.core.testing.ConanTestCaseResult;
import org.eclipse.cmt.conan.core.testing.ConanTestRunSummary;
import org.eclipse.cmt.conan.core.testing.ConanTestService;
import org.eclipse.cmt.conan.core.testing.ProjectTestResults;
import org.eclipse.cmt.conan.core.testing.TestPackageScaffolder;
import org.eclipse.cmt.conan.core.testing.WorkspaceTestReport;
import org.eclipse.cmt.conan.core.testing.WorkspaceTestReport.OverallStatus;
import org.eclipse.cmt.conan.core.testing.WorkspaceTestReport.ProjectBenchmarkEntry;
import org.eclipse.cmt.conan.core.testing.WorkspaceTestReport.ProjectReportEntry;
import org.eclipse.cmt.conan.core.testing.WorkspaceTestReport.ProjectTestCaseEntry;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.cmt.conan.ui.handlers.PushConanPackageHandler;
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
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.swt.SWT;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.TabFolder;
import org.eclipse.swt.widgets.TabItem;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.ide.IDE;
import org.eclipse.ui.part.ViewPart;

/**
 * View displaying GoogleTest / GMock unit tests, Conan test_package executions,
 * and Google Benchmark performance measurements (local or remote SSH).
 * <ul>
 *   <li>Includes an <b>All Projects Report</b> tab and an <b>All Projects</b> scope mode
 *       for viewing and running tests and benchmarks across every workspace Conan project</li>
 *   <li>Preserves the latest GTest/GMock and Google Benchmark runs independently per project
 *       and restores them automatically across Eclipse restarts</li>
 *   <li>Compact toolbar with <b>Refresh</b> and a single Eclipse View Menu (⋮) holding
 *       run, scope, scaffolding, push, report, and clear actions</li>
 * </ul>
 */
public class ConanTestResultsView extends ViewPart implements IConanWorkspaceListener {

    public static final String VIEW_ID = "org.eclipse.cmt.conan.ui.views.testResults";

    private static final String ALL_PROJECTS_LABEL = "All Projects";
    private static final String REPORT_TAB_TITLE = "All Projects Report";
    private static final String TESTS_TAB_TITLE = "GTest / GMock & test_package";
    private static final String BENCH_TAB_TITLE = "Google Benchmark";
    private static final String EMPTY_SUMMARY =
            "Run Conan test_package, GTest/GMock, or Google Benchmark from the ⋮ view menu or project context menu.";
    private static final DateTimeFormatter RUN_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private static final int TAB_REPORT = 0;
    private static final int TAB_TESTS = 1;
    private static final int TAB_BENCH = 2;

    private enum RunKind {
        GTEST("GTest / GMock", TAB_TESTS),
        BENCHMARK("Google Benchmarks", TAB_BENCH),
        CONAN_CREATE("conan create (test_package)", TAB_TESTS),
        CONAN_TEST("conan test (test_package)", TAB_TESTS);

        final String label;
        final int preferredTab;

        RunKind(String label, int preferredTab) {
            this.label = label;
            this.preferredTab = preferredTab;
        }
    }

    private Combo projectCombo;
    private Text filterText;
    private Label summaryLabel;
    private TableViewer reportViewer;
    private TableViewer testsViewer;
    private TableViewer benchViewer;
    private TabFolder tabFolder;
    private TabItem reportTab;
    private TabItem testsTab;
    private TabItem benchTab;

    private Color colorPass;
    private Color colorFail;
    private Color colorSkipped;
    private Color colorMuted;

    private List<IProject> conanProjects = List.of();
    private IProject activeProject; // null = All Projects

    @Override
    public void createPartControl(Composite parent) {
        Display display = parent.getDisplay();
        colorPass = new Color(display, 0, 140, 75);
        colorFail = new Color(display, 200, 35, 35);
        colorSkipped = new Color(display, 195, 115, 0);
        colorMuted = new Color(display, 130, 130, 130);

        Composite root = new Composite(parent, SWT.NONE);
        root.setLayout(new GridLayout(4, false));

        new Label(root, SWT.NONE).setText("Project:");
        projectCombo = new Combo(root, SWT.DROP_DOWN | SWT.READ_ONLY);
        projectCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        projectCombo.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> {
            int idx = projectCombo.getSelectionIndex();
            if (idx <= 0) {
                activeProject = null;
            } else if (idx - 1 < conanProjects.size()) {
                activeProject = conanProjects.get(idx - 1);
            }
            displayCurrentScope(null);
        }));

        new Label(root, SWT.NONE).setText("Filter:");
        filterText = new Text(root, SWT.BORDER);
        filterText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        filterText.setMessage("e.g. *Suite* (--gtest_filter / --benchmark_filter)");

        summaryLabel = new Label(root, SWT.NONE);
        summaryLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 4, 1));
        summaryLabel.setText(EMPTY_SUMMARY);

        tabFolder = new TabFolder(root, SWT.NONE);
        tabFolder.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true, 4, 1));

        // Tab 0: All Projects Report
        reportTab = new TabItem(tabFolder, SWT.NONE);
        reportTab.setText(REPORT_TAB_TITLE);
        reportViewer = new TableViewer(tabFolder, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table reportTable = reportViewer.getTable();
        reportTable.setHeaderVisible(true);
        reportTable.setLinesVisible(true);
        createReportColumns();
        reportViewer.setContentProvider(ArrayContentProvider.getInstance());
        reportViewer.addDoubleClickListener(_ -> openSelectedReportProject());
        attachContextMenu(reportTable, this::fillReportContextMenu);
        reportTab.setControl(reportTable);

        // Tab 1: GTest / GMock & test_package tests
        testsTab = new TabItem(tabFolder, SWT.NONE);
        testsTab.setText(TESTS_TAB_TITLE);
        testsViewer = new TableViewer(tabFolder, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table testsTable = testsViewer.getTable();
        testsTable.setHeaderVisible(true);
        testsTable.setLinesVisible(true);
        createTestColumns();
        testsViewer.setContentProvider(ArrayContentProvider.getInstance());
        testsViewer.addDoubleClickListener(_ -> openFailureLocation());
        attachContextMenu(testsTable, this::fillTestsContextMenu);
        testsTab.setControl(testsTable);

        // Tab 2: Google Benchmark
        benchTab = new TabItem(tabFolder, SWT.NONE);
        benchTab.setText(BENCH_TAB_TITLE);
        benchViewer = new TableViewer(tabFolder, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table benchTable = benchViewer.getTable();
        benchTable.setHeaderVisible(true);
        benchTable.setLinesVisible(true);
        createBenchColumns();
        benchViewer.setContentProvider(ArrayContentProvider.getInstance());
        attachContextMenu(benchTable, this::fillBenchContextMenu);
        benchTab.setControl(benchTable);

        contributeToolbarAndMenu();
        refreshProjectList(true);
        displayCurrentScope(TAB_REPORT);

        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null && core.getWorkspaceManager() != null) {
            core.getWorkspaceManager().addListener(this);
        }
    }

    private void createReportColumns() {
        createReportColumn("Project", 150, ProjectReportEntry::projectName, _ -> null);
        createReportColumn("Overall", 80, ProjectReportEntry::formatOverallStatus,
                e -> colorForOverallStatus(e.overallStatus()));
        createReportColumn("Tests", 160, ProjectReportEntry::formatTestsSummary,
                e -> e.hasTests() ? (e.testsPassed() ? colorPass : colorFail) : colorMuted);
        createReportColumn("Failed", 60,
                e -> e.hasTests() ? String.valueOf(e.failedTests()) : "-",
                e -> e.hasTests() && e.failedTests() > 0 ? colorFail : null);
        createReportColumn("Skipped", 65,
                e -> e.hasTests() ? String.valueOf(e.skippedTests()) : "-",
                e -> e.hasTests() && e.skippedTests() > 0 ? colorSkipped : null);
        createReportColumn("Last Test Run", 125,
                e -> e.lastTestRunEpochMs() > 0L ? formatTimestamp(e.lastTestRunEpochMs()) : "-",
                _ -> null);
        createReportColumn("Benchmarks", 110, ProjectReportEntry::formatBenchmarksSummary,
                e -> e.hasBenchmarks() ? (e.benchmarksPassed() ? colorPass : colorFail) : colorMuted);
        createReportColumn("Last Benchmark Run", 130,
                e -> e.lastBenchmarkRunEpochMs() > 0L ? formatTimestamp(e.lastBenchmarkRunEpochMs()) : "-",
                _ -> null);
    }

    private void createTestColumns() {
        createTestColumn("Project", 130, ProjectTestCaseEntry::projectName, _ -> null);
        createTestColumn("Status", 80, e -> e.testCase().status().name(),
                e -> colorForTestStatus(e.testCase().status()));
        createTestColumn("Suite", 150, e -> e.testCase().suiteName(), _ -> null);
        createTestColumn("Test Case", 190, e -> e.testCase().testName(), _ -> null);
        createTestColumn("Time (ms)", 75, e -> String.valueOf(e.testCase().durationMs()), _ -> null);
        createTestColumn("Details / Failure", 320, e -> e.testCase().failureMessage(), _ -> null);
    }

    private void createBenchColumns() {
        createBenchColumn("Project", 130, ProjectBenchmarkEntry::projectName);
        createBenchColumn("Benchmark", 240, e -> e.benchmark().name());
        createBenchColumn("Iterations", 95, e -> String.valueOf(e.benchmark().iterations()));
        createBenchColumn("Real Time", 100, e -> formatDouble(e.benchmark().realTime()) + " " + e.benchmark().timeUnit());
        createBenchColumn("CPU Time", 100, e -> formatDouble(e.benchmark().cpuTime()) + " " + e.benchmark().timeUnit());
        createBenchColumn("Items / sec", 110,
                e -> e.benchmark().itemsPerSecond() > 0 ? formatRate(e.benchmark().itemsPerSecond()) : "-");
        createBenchColumn("Bytes / sec", 110,
                e -> e.benchmark().bytesPerSecond() > 0 ? formatRate(e.benchmark().bytesPerSecond()) : "-");
    }

    private void attachContextMenu(Table table, org.eclipse.jface.action.IMenuListener listener) {
        MenuManager contextMenuMgr = new MenuManager("#PopupMenu");
        contextMenuMgr.setRemoveAllWhenShown(true);
        contextMenuMgr.addMenuListener(listener);
        Menu contextMenu = contextMenuMgr.createContextMenu(table);
        table.setMenu(contextMenu);
    }

    @Override
    public void dispose() {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null && core.getWorkspaceManager() != null) {
            core.getWorkspaceManager().removeListener(this);
        }
        if (colorPass != null) {
            colorPass.dispose();
        }
        if (colorFail != null) {
            colorFail.dispose();
        }
        if (colorSkipped != null) {
            colorSkipped.dispose();
        }
        if (colorMuted != null) {
            colorMuted.dispose();
        }
        super.dispose();
    }

    @Override
    public void onWorkspaceModelsChanged() {
        Display display = Display.getDefault();
        if (display == null || display.isDisposed()) {
            return;
        }
        display.asyncExec(() -> {
            if (projectCombo == null || projectCombo.isDisposed()) {
                return;
            }
            refreshProjectList(false);
            displayCurrentScope(null);
        });
    }

    private void contributeToolbarAndMenu() {
        IToolBarManager toolbar = getViewSite().getActionBars().getToolBarManager();

        Action refreshAction = new Action("Refresh") {
            @Override
            public void run() {
                refreshProjectList(false);
                displayCurrentScope(null);
            }
        };
        refreshAction.setToolTipText("Refresh workspace project list and saved test/benchmark results");
        toolbar.add(refreshAction);

        // Single Eclipse View Menu (⋮) holding run, scope, scaffolding, push, report, and clear actions
        IMenuManager viewMenu = getViewSite().getActionBars().getMenuManager();
        viewMenu.setRemoveAllWhenShown(true);
        viewMenu.addMenuListener(this::fillOptionsMenu);
        fillOptionsMenu(viewMenu);
    }

    private void fillOptionsMenu(IMenuManager manager) {
        IProject scopedProject = activeProject;
        String targetLabel = scopedProject != null ? scopedProject.getName() : ALL_PROJECTS_LABEL;

        // Run submenu (targets active project or All Projects)
        MenuManager runMenu = new MenuManager("Run (" + targetLabel + ")");
        runMenu.add(new Action("Run GTest / GMock") {
            @Override
            public void run() {
                if (scopedProject != null) {
                    runGTest(scopedProject);
                } else {
                    runForAllProjects(RunKind.GTEST);
                }
            }
        });
        runMenu.add(new Action("Run Google Benchmarks") {
            @Override
            public void run() {
                if (scopedProject != null) {
                    runBenchmarks(scopedProject);
                } else {
                    runForAllProjects(RunKind.BENCHMARK);
                }
            }
        });
        runMenu.add(new Separator());
        runMenu.add(new Action("conan create (test_package)") {
            @Override
            public void run() {
                if (scopedProject != null) {
                    runTestPackageCreate(scopedProject);
                } else {
                    runForAllProjects(RunKind.CONAN_CREATE);
                }
            }
        });
        runMenu.add(new Action("conan test (test_package only)") {
            @Override
            public void run() {
                if (scopedProject != null) {
                    runTestPackageOnly(scopedProject);
                } else {
                    runForAllProjects(RunKind.CONAN_TEST);
                }
            }
        });
        manager.add(runMenu);

        // Quick "Run All Projects" submenu when currently focused on a single project
        if (scopedProject != null) {
            MenuManager runAllMenu = new MenuManager("Run All Projects");
            runAllMenu.add(new Action("Run GTest / GMock (All Projects)") {
                @Override
                public void run() {
                    runForAllProjects(RunKind.GTEST);
                }
            });
            runAllMenu.add(new Action("Run Google Benchmarks (All Projects)") {
                @Override
                public void run() {
                    runForAllProjects(RunKind.BENCHMARK);
                }
            });
            runAllMenu.add(new Separator());
            runAllMenu.add(new Action("conan create (All Projects)") {
                @Override
                public void run() {
                    runForAllProjects(RunKind.CONAN_CREATE);
                }
            });
            runAllMenu.add(new Action("conan test (All Projects)") {
                @Override
                public void run() {
                    runForAllProjects(RunKind.CONAN_TEST);
                }
            });
            manager.add(runAllMenu);
        }

        // Project Scope submenu (synced with Project combo)
        MenuManager scopeMenu = new MenuManager("Project Scope");
        Action allProjectsAction = new Action(ALL_PROJECTS_LABEL, IAction.AS_RADIO_BUTTON) {
            @Override
            public void run() {
                if (isChecked()) {
                    selectAllProjects();
                    displayCurrentScope(null);
                }
            }
        };
        allProjectsAction.setChecked(activeProject == null);
        scopeMenu.add(allProjectsAction);

        for (IProject project : conanProjects) {
            Action projAction = new Action(project.getName(), IAction.AS_RADIO_BUTTON) {
                @Override
                public void run() {
                    if (isChecked()) {
                        selectProject(project);
                        displayCurrentScope(null);
                    }
                }
            };
            projAction.setChecked(activeProject != null && activeProject.equals(project));
            scopeMenu.add(projAction);
        }
        manager.add(scopeMenu);

        manager.add(new Separator());

        manager.add(new Action("Scaffold test_package/") {
            @Override
            public void run() {
                IProject p = resolveSingleTargetProject("Scaffold test_package/");
                if (p != null) {
                    scaffoldTestPackage(p);
                }
            }
        });

        manager.add(new Action("Push Package...") {
            @Override
            public void run() {
                IProject p = resolveSingleTargetProject("Push Package");
                if (p != null) {
                    PushConanPackageHandler.openPushDialog(getSite().getShell(), p);
                }
            }
        });

        manager.add(new Separator());

        manager.add(new Action("Show All Projects Report") {
            @Override
            public void run() {
                selectAllProjects();
                displayCurrentScope(TAB_REPORT);
            }
        });

        manager.add(new Action("Copy All-Projects Report (Markdown)") {
            @Override
            public void run() {
                copyMarkdownReportToClipboard();
            }
        });

        manager.add(new Separator());

        if (scopedProject != null) {
            manager.add(new Action("Clear Saved Results for '" + scopedProject.getName() + "'") {
                @Override
                public void run() {
                    ConanCorePlugin.getDefault().getTestService().clearProjectResults(scopedProject.getName());
                    displayCurrentScope(null);
                }
            });
        }
        manager.add(new Action("Clear Saved Results (All Projects)") {
            @Override
            public void run() {
                ConanCorePlugin.getDefault().getTestService().clearAllResults();
                displayCurrentScope(null);
            }
        });
    }

    private void fillReportContextMenu(IMenuManager manager) {
        Object sel = reportViewer.getStructuredSelection().getFirstElement();
        if (sel instanceof ProjectReportEntry entry) {
            IProject project = findProjectByName(entry.projectName());
            if (project != null) {
                manager.add(new Action("View '" + project.getName() + "' Tests / Benchmarks") {
                    @Override
                    public void run() {
                        openSelectedReportProject();
                    }
                });
                manager.add(new Separator());
                manager.add(new Action("Run GTest / GMock") {
                    @Override
                    public void run() {
                        runGTest(project);
                    }
                });
                manager.add(new Action("Run Google Benchmarks") {
                    @Override
                    public void run() {
                        runBenchmarks(project);
                    }
                });
                manager.add(new Action("conan create (test_package)") {
                    @Override
                    public void run() {
                        runTestPackageCreate(project);
                    }
                });
                manager.add(new Action("conan test (test_package only)") {
                    @Override
                    public void run() {
                        runTestPackageOnly(project);
                    }
                });
                manager.add(new Separator());
                manager.add(new Action("Scaffold test_package/") {
                    @Override
                    public void run() {
                        scaffoldTestPackage(project);
                    }
                });
                manager.add(new Action("Push Package...") {
                    @Override
                    public void run() {
                        PushConanPackageHandler.openPushDialog(getSite().getShell(), project);
                    }
                });
            }
            if (entry.hasAnyResults()) {
                manager.add(new Action("Clear Saved Results for '" + entry.projectName() + "'") {
                    @Override
                    public void run() {
                        ConanCorePlugin.getDefault().getTestService().clearProjectResults(entry.projectName());
                        displayCurrentScope(null);
                    }
                });
            }
            manager.add(new Separator());
        }
        manager.add(new Action("Run GTest / GMock (All Projects)") {
            @Override
            public void run() {
                runForAllProjects(RunKind.GTEST);
            }
        });
        manager.add(new Action("Run Google Benchmarks (All Projects)") {
            @Override
            public void run() {
                runForAllProjects(RunKind.BENCHMARK);
            }
        });
        manager.add(new Separator());
        manager.add(new Action("Copy All-Projects Report (Markdown)") {
            @Override
            public void run() {
                copyMarkdownReportToClipboard();
            }
        });
        manager.add(new Action("Refresh") {
            @Override
            public void run() {
                refreshProjectList(false);
                displayCurrentScope(null);
            }
        });
    }

    private void fillTestsContextMenu(IMenuManager manager) {
        Object sel = testsViewer.getStructuredSelection().getFirstElement();
        if (sel instanceof ProjectTestCaseEntry entry) {
            if (entry.testCase().filePath() != null && !entry.testCase().filePath().isBlank()) {
                manager.add(new Action("Open Failure Location") {
                    @Override
                    public void run() {
                        openFailureLocation();
                    }
                });
            }
            IProject project = findProjectByName(entry.projectName());
            if (project != null) {
                manager.add(new Action("Filter to Project '" + project.getName() + "'") {
                    @Override
                    public void run() {
                        selectProject(project);
                        displayCurrentScope(TAB_TESTS);
                    }
                });
                manager.add(new Action("Run GTest / GMock for '" + project.getName() + "'") {
                    @Override
                    public void run() {
                        runGTest(project);
                    }
                });
            }
            manager.add(new Separator());
        }
        if (activeProject != null) {
            manager.add(new Action("Show All Projects") {
                @Override
                public void run() {
                    selectAllProjects();
                    displayCurrentScope(TAB_TESTS);
                }
            });
        }
        manager.add(new Action("Run GTest / GMock (All Projects)") {
            @Override
            public void run() {
                runForAllProjects(RunKind.GTEST);
            }
        });
    }

    private void fillBenchContextMenu(IMenuManager manager) {
        Object sel = benchViewer.getStructuredSelection().getFirstElement();
        if (sel instanceof ProjectBenchmarkEntry entry) {
            IProject project = findProjectByName(entry.projectName());
            if (project != null) {
                manager.add(new Action("Filter to Project '" + project.getName() + "'") {
                    @Override
                    public void run() {
                        selectProject(project);
                        displayCurrentScope(TAB_BENCH);
                    }
                });
                manager.add(new Action("Run Google Benchmarks for '" + project.getName() + "'") {
                    @Override
                    public void run() {
                        runBenchmarks(project);
                    }
                });
            }
            manager.add(new Separator());
        }
        if (activeProject != null) {
            manager.add(new Action("Show All Projects") {
                @Override
                public void run() {
                    selectAllProjects();
                    displayCurrentScope(TAB_BENCH);
                }
            });
        }
        manager.add(new Action("Run Google Benchmarks (All Projects)") {
            @Override
            public void run() {
                runForAllProjects(RunKind.BENCHMARK);
            }
        });
    }

    public void runTestPackageCreate(IProject project) {
        selectProject(project);
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        setSummaryTextAsync("Running 'conan create .' (with test_package) for " + project.getName() + "...");
        Job job = Job.create("Conan create + test_package (" + project.getName() + ")", monitor -> {
            try {
                ConanTestService svc = ConanCorePlugin.getDefault().getTestService();
                ConanTestRunSummary summary = svc.runConanCreateTestPackage(project, monitor);
                int focusTab = (summary.testCases().isEmpty() && !summary.benchmarks().isEmpty())
                        ? TAB_BENCH
                        : TAB_TESTS;
                displayCurrentScope(focusTab);
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "conan create failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    public void runTestPackageOnly(IProject project) {
        selectProject(project);
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        setSummaryTextAsync("Running 'conan test test_package' for " + project.getName() + "...");
        Job job = Job.create("Conan test test_package (" + project.getName() + ")", monitor -> {
            try {
                ConanCorePlugin core = ConanCorePlugin.getDefault();
                ConanProjectModel model = core.getWorkspaceManager().getModel(project);
                ConanTestRunSummary summary = core.getTestService().runConanTestOnly(project, model, monitor);
                int focusTab = (summary.testCases().isEmpty() && !summary.benchmarks().isEmpty())
                        ? TAB_BENCH
                        : TAB_TESTS;
                displayCurrentScope(focusTab);
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "conan test failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    public void runGTest(IProject project) {
        selectProject(project);
        String filter = readFilterText();
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        setSummaryTextAsync("Running GTest / GMock for " + project.getName() + "...");
        Job job = Job.create("GTest / GMock (" + project.getName() + ")", monitor -> {
            try {
                ConanCorePlugin.getDefault().getTestService().runGTest(project, filter, monitor);
                displayCurrentScope(TAB_TESTS);
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "GTest run failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    public void runBenchmarks(IProject project) {
        selectProject(project);
        String filter = readFilterText();
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        setSummaryTextAsync("Running Google Benchmarks for " + project.getName() + "...");
        Job job = Job.create("Google Benchmark (" + project.getName() + ")", monitor -> {
            try {
                ConanCorePlugin.getDefault().getTestService().runGoogleBenchmark(project, filter, monitor);
                displayCurrentScope(TAB_BENCH);
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Benchmark run failed", e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void runForAllProjects(RunKind kind) {
        refreshProjectList(false);
        List<IProject> targets = new ArrayList<>(conanProjects);
        if (targets.isEmpty()) {
            setSummaryTextAsync("No Conan projects found in workspace.");
            return;
        }
        selectAllProjects();
        String filter = readFilterText();
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        setSummaryTextAsync("Running " + kind.label + " for all " + targets.size() + " Conan project(s)...");

        Job job = Job.create("Running " + kind.label + " (All Projects)", monitor -> {
            ConanCorePlugin core = ConanCorePlugin.getDefault();
            ConanTestService testService = core.getTestService();
            var console = ConanUiPlugin.getDefault().getConsoleManager();
            int skippedErrors = 0;

            for (int i = 0; i < targets.size(); i++) {
                if (monitor.isCanceled()) {
                    break;
                }
                IProject project = targets.get(i);
                setSummaryTextAsync(String.format("Running %s (%d/%d: %s)...",
                        kind.label, i + 1, targets.size(), project.getName()));
                console.onOutput("[Conan Tests] === " + kind.label + ": " + project.getName()
                        + " (" + (i + 1) + "/" + targets.size() + ") ===", false);
                try {
                    switch (kind) {
                        case GTEST -> testService.runGTest(project, filter, monitor);
                        case BENCHMARK -> testService.runGoogleBenchmark(project, filter, monitor);
                        case CONAN_CREATE -> testService.runConanCreateTestPackage(project, monitor);
                        case CONAN_TEST -> {
                            ConanProjectModel model = core.getWorkspaceManager().getModel(project);
                            testService.runConanTestOnly(project, model, monitor);
                        }
                    }
                } catch (Exception e) {
                    skippedErrors++;
                    console.onOutput("[Conan Tests] WARNING: " + project.getName() + ": " + e.getMessage(), true);
                }
                displayCurrentScope(null);
            }

            displayCurrentScope(TAB_REPORT);
            if (skippedErrors > 0) {
                console.onOutput("[Conan Tests] Finished all-projects run (" + skippedErrors
                        + " project(s) skipped or errored; see warnings above).", false);
            }
            return Status.OK_STATUS;
        });
        job.setUser(true);
        job.schedule();
    }

    public void scaffoldTestPackage(IProject project) {
        selectProject(project);
        try {
            TestPackageScaffolder.scaffoldTestPackage(project, project.getName(), true, true, null);
            MessageDialog.openInformation(getSite().getShell(), "test_package Scaffolded",
                    "Generated test_package/ with Conan 2.x conanfile.py, CMakeLists.txt, "
                            + "GoogleTest/GMock (src/test_main.cpp), and Google Benchmark (src/bench_main.cpp) in '"
                            + project.getName() + "'.");
        } catch (Exception e) {
            MessageDialog.openError(getSite().getShell(), "Scaffold Failed", e.getMessage());
        }
    }

    private WorkspaceTestReport buildWorkspaceReport() {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        List<String> workspaceNames = new ArrayList<>();
        if (core != null && core.getWorkspaceManager() != null) {
            for (IProject p : core.getWorkspaceManager().getConanProjects()) {
                workspaceNames.add(p.getName());
            }
        }
        Map<String, ProjectTestResults> stored = (core != null && core.getTestService() != null)
                ? core.getTestService().getAllProjectResults()
                : Map.of();
        return WorkspaceTestReport.build(workspaceNames, stored);
    }

    /**
     * Populates the All Projects Report tab as well as the GTest/GMock and Google Benchmark tabs
     * for either the active project or all workspace projects.
     *
     * @param focusTabIndex explicit tab index ({@code TAB_REPORT}, {@code TAB_TESTS}, {@code TAB_BENCH}),
     *                      or {@code null} to keep the current tab selection
     */
    private void displayCurrentScope(Integer focusTabIndex) {
        WorkspaceTestReport report = buildWorkspaceReport();
        IProject scopedProject = activeProject;
        ConanTestService testService = ConanCorePlugin.getDefault() != null
                ? ConanCorePlugin.getDefault().getTestService()
                : null;
        Optional<ProjectTestResults> singleOpt = (scopedProject != null && testService != null)
                ? testService.getProjectResults(scopedProject.getName())
                : Optional.empty();

        Display.getDefault().asyncExec(() -> {
            if (summaryLabel == null || summaryLabel.isDisposed()) {
                return;
            }

            // Always update the All Projects Report tab
            reportViewer.setInput(report.projects());
            reportTab.setText(report.totalProjects() == 0
                    ? REPORT_TAB_TITLE
                    : REPORT_TAB_TITLE + " (" + report.totalProjects() + ")");

            if (scopedProject == null) {
                List<ProjectTestCaseEntry> allTests = report.allTestCases();
                List<ProjectBenchmarkEntry> allBenches = report.allBenchmarks();
                testsViewer.setInput(allTests);
                benchViewer.setInput(allBenches);
                testsTab.setText(allTests.isEmpty()
                        ? TESTS_TAB_TITLE
                        : TESTS_TAB_TITLE + " (" + allTests.size() + ")");
                benchTab.setText(allBenches.isEmpty()
                        ? BENCH_TAB_TITLE
                        : BENCH_TAB_TITLE + " (" + allBenches.size() + ")");
                summaryLabel.setText(report.formatSummaryLine());
            } else if (singleOpt.isEmpty()) {
                testsViewer.setInput(List.of());
                benchViewer.setInput(List.of());
                testsTab.setText(TESTS_TAB_TITLE);
                benchTab.setText(BENCH_TAB_TITLE);
                summaryLabel.setText(scopedProject.getName() + " — " + EMPTY_SUMMARY);
            } else {
                ProjectTestResults results = singleOpt.get();
                List<ProjectTestCaseEntry> tests = results.testCases().stream()
                        .map(tc -> new ProjectTestCaseEntry(results.projectName(), tc))
                        .toList();
                List<ProjectBenchmarkEntry> benches = results.benchmarks().stream()
                        .map(b -> new ProjectBenchmarkEntry(results.projectName(), b))
                        .toList();
                testsViewer.setInput(tests);
                benchViewer.setInput(benches);
                testsTab.setText(results.lastTestRun() == null
                        ? TESTS_TAB_TITLE
                        : TESTS_TAB_TITLE + " (" + tests.size() + ")");
                benchTab.setText(results.lastBenchmarkRun() == null
                        ? BENCH_TAB_TITLE
                        : BENCH_TAB_TITLE + " (" + benches.size() + ")");
                summaryLabel.setText(formatCombinedSummary(results));
            }

            if (focusTabIndex != null && focusTabIndex >= 0 && focusTabIndex < tabFolder.getItemCount()) {
                tabFolder.setSelection(focusTabIndex);
            }
        });
    }

    private void openSelectedReportProject() {
        Object sel = reportViewer.getStructuredSelection().getFirstElement();
        if (!(sel instanceof ProjectReportEntry entry)) {
            return;
        }
        IProject project = findProjectByName(entry.projectName());
        if (project != null) {
            selectProject(project);
        }
        int targetTab = TAB_TESTS;
        if (entry.hasBenchmarks()
                && (!entry.hasTests() || entry.lastBenchmarkRunEpochMs() > entry.lastTestRunEpochMs())) {
            targetTab = TAB_BENCH;
        }
        displayCurrentScope(targetTab);
    }

    private void copyMarkdownReportToClipboard() {
        WorkspaceTestReport report = buildWorkspaceReport();
        String markdown = report.formatMarkdownReport(RUN_TIME_FMT);
        Clipboard cb = new Clipboard(getSite().getShell().getDisplay());
        try {
            cb.setContents(new Object[] { markdown }, new Transfer[] { TextTransfer.getInstance() });
        } finally {
            cb.dispose();
        }
        setSummaryTextAsync("Copied All-Projects Markdown report (" + report.totalProjects() + " project(s)) to clipboard.");
    }

    private static String formatCombinedSummary(ProjectTestResults results) {
        String testPart;
        if (results.lastTestRun() == null) {
            testPart = "Tests: not run";
        } else {
            ConanTestRunSummary tr = results.lastTestRun();
            String st = tr.isSuccess() ? "PASS" : "FAIL (exit " + tr.exitCode() + ")";
            String time = formatTimestamp(results.lastTestRunEpochMs());
            testPart = String.format("Tests: [%s] %d total (%d passed, %d failed, %d skipped)%s",
                    st,
                    tr.testCases().size(),
                    tr.passedCount(),
                    tr.failedCount(),
                    tr.skippedCount(),
                    time.isEmpty() ? "" : " @ " + time);
        }

        String benchPart;
        if (results.lastBenchmarkRun() == null) {
            benchPart = "Benchmarks: not run";
        } else {
            ConanTestRunSummary br = results.lastBenchmarkRun();
            String st = br.exitCode() == 0 ? "PASS" : "FAIL (exit " + br.exitCode() + ")";
            String time = formatTimestamp(results.lastBenchmarkRunEpochMs());
            benchPart = String.format("Benchmarks: [%s] %d%s",
                    st,
                    br.benchmarks().size(),
                    time.isEmpty() ? "" : " @ " + time);
        }

        return results.projectName() + " — " + testPart + " | " + benchPart;
    }

    private static String formatTimestamp(long epochMs) {
        if (epochMs <= 0L) {
            return "";
        }
        return RUN_TIME_FMT.format(Instant.ofEpochMilli(epochMs));
    }

    private void openFailureLocation() {
        Object sel = testsViewer.getStructuredSelection().getFirstElement();
        if (!(sel instanceof ProjectTestCaseEntry entry)) {
            return;
        }
        ConanTestCaseResult tc = entry.testCase();
        if (tc.filePath() == null || tc.filePath().isBlank()) {
            return;
        }
        IProject project = findProjectByName(entry.projectName());
        if (project == null) {
            return;
        }
        IFile file = project.getFile(tc.filePath());
        if (!file.exists()) {
            file = project.getFile("test_package/" + tc.filePath());
        }
        if (file.exists()) {
            try {
                IDE.openEditor(getSite().getPage(), file);
            } catch (Exception ignored) {
            }
        }
    }

    private void refreshProjectList(boolean defaultToAllProjects) {
        String preferredName = (!defaultToAllProjects && activeProject != null) ? activeProject.getName() : null;
        projectCombo.removeAll();
        projectCombo.add(ALL_PROJECTS_LABEL);
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        conanProjects = (core != null && core.getWorkspaceManager() != null)
                ? core.getWorkspaceManager().getConanProjects()
                : List.of();
        for (IProject p : conanProjects) {
            projectCombo.add(p.getName());
        }

        if (preferredName != null) {
            for (int i = 0; i < conanProjects.size(); i++) {
                if (conanProjects.get(i).getName().equals(preferredName)) {
                    activeProject = conanProjects.get(i);
                    projectCombo.select(i + 1);
                    return;
                }
            }
        }
        activeProject = null;
        projectCombo.select(0);
    }

    private void selectAllProjects() {
        this.activeProject = null;
        if (projectCombo != null && !projectCombo.isDisposed() && projectCombo.getItemCount() > 0) {
            projectCombo.select(0);
        }
    }

    private void selectProject(IProject project) {
        if (project == null) {
            selectAllProjects();
            return;
        }
        this.activeProject = project;
        if (projectCombo == null || projectCombo.isDisposed()) {
            return;
        }
        refreshProjectList(false);
        for (int i = 0; i < conanProjects.size(); i++) {
            if (conanProjects.get(i).equals(project)) {
                this.activeProject = conanProjects.get(i);
                projectCombo.select(i + 1);
                return;
            }
        }
        // Keep explicitly requested project active even if not yet listed in Conan nature projects
        this.activeProject = project;
    }

    private IProject resolveSingleTargetProject(String actionTitle) {
        if (activeProject != null) {
            return activeProject;
        }
        if (reportViewer != null && !reportViewer.getTable().isDisposed()) {
            Object sel = reportViewer.getStructuredSelection().getFirstElement();
            if (sel instanceof ProjectReportEntry entry) {
                IProject fromRow = findProjectByName(entry.projectName());
                if (fromRow != null) {
                    return fromRow;
                }
            }
        }
        if (conanProjects.size() == 1) {
            return conanProjects.get(0);
        }
        MessageDialog.openInformation(getSite().getShell(), actionTitle,
                "Select a specific project in the Project selector or in the All Projects Report tab first.");
        return null;
    }

    private IProject findProjectByName(String projectName) {
        if (projectName == null || projectName.isBlank()) {
            return null;
        }
        for (IProject p : conanProjects) {
            if (projectName.equals(p.getName())) {
                return p;
            }
        }
        IProject wsProject = ResourcesPlugin.getWorkspace().getRoot().getProject(projectName);
        return (wsProject != null && wsProject.exists() && wsProject.isOpen()) ? wsProject : null;
    }

    private String readFilterText() {
        return filterText != null && !filterText.isDisposed() ? filterText.getText().trim() : "";
    }

    private void setSummaryTextAsync(String text) {
        Display display = Display.getDefault();
        if (display == null || display.isDisposed()) {
            return;
        }
        display.asyncExec(() -> {
            if (summaryLabel != null && !summaryLabel.isDisposed()) {
                summaryLabel.setText(text);
            }
        });
    }

    private Color colorForOverallStatus(OverallStatus status) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case PASS -> colorPass;
            case FAIL -> colorFail;
            case NOT_RUN -> colorMuted;
        };
    }

    private Color colorForTestStatus(ConanTestCaseResult.Status status) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case PASSED -> colorPass;
            case FAILED -> colorFail;
            case SKIPPED -> colorSkipped;
        };
    }

    private void createReportColumn(
            String title,
            int width,
            java.util.function.Function<ProjectReportEntry, String> textFn,
            java.util.function.Function<ProjectReportEntry, Color> colorFn) {
        TableViewerColumn col = new TableViewerColumn(reportViewer, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof ProjectReportEntry e ? textFn.apply(e) : "";
            }

            @Override
            public Color getForeground(Object element) {
                return element instanceof ProjectReportEntry e ? colorFn.apply(e) : null;
            }
        });
    }

    private void createTestColumn(
            String title,
            int width,
            java.util.function.Function<ProjectTestCaseEntry, String> textFn,
            java.util.function.Function<ProjectTestCaseEntry, Color> colorFn) {
        TableViewerColumn col = new TableViewerColumn(testsViewer, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof ProjectTestCaseEntry e ? textFn.apply(e) : "";
            }

            @Override
            public Color getForeground(Object element) {
                return element instanceof ProjectTestCaseEntry e ? colorFn.apply(e) : null;
            }
        });
    }

    private void createBenchColumn(
            String title,
            int width,
            java.util.function.Function<ProjectBenchmarkEntry, String> fn) {
        TableViewerColumn col = new TableViewerColumn(benchViewer, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof ProjectBenchmarkEntry e ? fn.apply(e) : "";
            }
        });
    }

    private static String formatDouble(double val) {
        return String.format("%.2f", val);
    }

    private static String formatRate(double val) {
        if (val >= 1_000_000_000.0) {
            return String.format("%.2f G/s", val / 1_000_000_000.0);
        }
        if (val >= 1_000_000.0) {
            return String.format("%.2f M/s", val / 1_000_000.0);
        }
        if (val >= 1_000.0) {
            return String.format("%.2f K/s", val / 1_000.0);
        }
        return String.format("%.1f /s", val);
    }

    @Override
    public void setFocus() {
        if (tabFolder != null && !tabFolder.isDisposed()) {
            tabFolder.setFocus();
        }
    }
}
