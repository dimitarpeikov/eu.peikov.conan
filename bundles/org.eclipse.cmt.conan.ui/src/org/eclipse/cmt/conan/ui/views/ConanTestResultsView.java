package org.eclipse.cmt.conan.ui.views;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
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
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.cmt.conan.ui.handlers.PushConanPackageHandler;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.IMenuManager;
import org.eclipse.jface.action.IToolBarManager;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.TabFolder;
import org.eclipse.swt.widgets.TabItem;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.ide.IDE;
import org.eclipse.ui.part.ViewPart;

/**
 * View displaying GoogleTest / GMock unit tests, Conan test_package executions,
 * and Google Benchmark performance measurements (local or remote SSH).
 * Preserves the latest GTest/GMock and Google Benchmark runs independently per project
 * and restores them automatically across Eclipse restarts.
 */
public class ConanTestResultsView extends ViewPart implements IConanWorkspaceListener {

    public static final String VIEW_ID = "org.eclipse.cmt.conan.ui.views.testResults";

    private static final String TESTS_TAB_TITLE = "GTest / GMock & test_package";
    private static final String BENCH_TAB_TITLE = "Google Benchmark";
    private static final String EMPTY_SUMMARY =
            "Run Conan test_package, GTest/GMock, or Google Benchmark from the toolbar or project context menu.";
    private static final DateTimeFormatter RUN_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private Combo projectCombo;
    private Text filterText;
    private Label summaryLabel;
    private TableViewer testsViewer;
    private TableViewer benchViewer;
    private TabFolder tabFolder;
    private TabItem testsTab;
    private TabItem benchTab;

    private List<IProject> conanProjects = List.of();
    private IProject activeProject;

    @Override
    public void createPartControl(Composite parent) {
        Composite root = new Composite(parent, SWT.NONE);
        root.setLayout(new GridLayout(4, false));

        new Label(root, SWT.NONE).setText("Project:");
        projectCombo = new Combo(root, SWT.DROP_DOWN | SWT.READ_ONLY);
        projectCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        projectCombo.addSelectionListener(SelectionListener.widgetSelectedAdapter(_ -> {
            int idx = projectCombo.getSelectionIndex();
            if (idx >= 0 && idx < conanProjects.size()) {
                activeProject = conanProjects.get(idx);
                displayStoredResults(activeProject.getName(), null);
            }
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

        // Tab 1: GTest / GMock & test_package tests
        testsTab = new TabItem(tabFolder, SWT.NONE);
        testsTab.setText(TESTS_TAB_TITLE);
        testsViewer = new TableViewer(tabFolder, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table testsTable = testsViewer.getTable();
        testsTable.setHeaderVisible(true);
        testsTable.setLinesVisible(true);
        createTestColumn("Status", 80, r -> r.status().name());
        createTestColumn("Suite", 150, ConanTestCaseResult::suiteName);
        createTestColumn("Test Case", 190, ConanTestCaseResult::testName);
        createTestColumn("Time (ms)", 75, r -> String.valueOf(r.durationMs()));
        createTestColumn("Details / Failure", 320, ConanTestCaseResult::failureMessage);
        testsViewer.setContentProvider(ArrayContentProvider.getInstance());
        testsViewer.addDoubleClickListener(_ -> openFailureLocation());
        testsTab.setControl(testsTable);

        // Tab 2: Google Benchmark
        benchTab = new TabItem(tabFolder, SWT.NONE);
        benchTab.setText(BENCH_TAB_TITLE);
        benchViewer = new TableViewer(tabFolder, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table benchTable = benchViewer.getTable();
        benchTable.setHeaderVisible(true);
        benchTable.setLinesVisible(true);
        createBenchColumn("Benchmark", 240, ConanBenchmarkResult::name);
        createBenchColumn("Iterations", 95, r -> String.valueOf(r.iterations()));
        createBenchColumn("Real Time", 100, r -> formatDouble(r.realTime()) + " " + r.timeUnit());
        createBenchColumn("CPU Time", 100, r -> formatDouble(r.cpuTime()) + " " + r.timeUnit());
        createBenchColumn("Items / sec", 110, r -> r.itemsPerSecond() > 0 ? formatRate(r.itemsPerSecond()) : "-");
        createBenchColumn("Bytes / sec", 110, r -> r.bytesPerSecond() > 0 ? formatRate(r.bytesPerSecond()) : "-");
        benchViewer.setContentProvider(ArrayContentProvider.getInstance());
        benchTab.setControl(benchTable);

        contributeToolbar();
        refreshProjectList();
        if (activeProject != null) {
            displayStoredResults(activeProject.getName(), null);
        }

        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null && core.getWorkspaceManager() != null) {
            core.getWorkspaceManager().addListener(this);
        }
    }

    @Override
    public void dispose() {
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null && core.getWorkspaceManager() != null) {
            core.getWorkspaceManager().removeListener(this);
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
            String prevName = activeProject != null ? activeProject.getName() : null;
            refreshProjectList();
            if (activeProject != null && !activeProject.getName().equals(prevName)) {
                displayStoredResults(activeProject.getName(), null);
            }
        });
    }

    private void contributeToolbar() {
        IToolBarManager mgr = getViewSite().getActionBars().getToolBarManager();

        mgr.add(new Action("conan create (test_package)") {
            @Override
            public void run() {
                IProject p = resolveSelectedProject();
                if (p != null) {
                    runTestPackageCreate(p);
                }
            }
        });

        mgr.add(new Action("conan test") {
            @Override
            public void run() {
                IProject p = resolveSelectedProject();
                if (p != null) {
                    runTestPackageOnly(p);
                }
            }
        });

        mgr.add(new Action("Run GTest/GMock") {
            @Override
            public void run() {
                IProject p = resolveSelectedProject();
                if (p != null) {
                    runGTest(p);
                }
            }
        });

        mgr.add(new Action("Run Benchmarks") {
            @Override
            public void run() {
                IProject p = resolveSelectedProject();
                if (p != null) {
                    runBenchmarks(p);
                }
            }
        });

        mgr.add(new Action("Scaffold test_package/") {
            @Override
            public void run() {
                IProject p = resolveSelectedProject();
                if (p != null) {
                    scaffoldTestPackage(p);
                }
            }
        });

        mgr.add(new Action("Push Package...") {
            @Override
            public void run() {
                IProject p = resolveSelectedProject();
                if (p != null) {
                    PushConanPackageHandler.openPushDialog(getSite().getShell(), p);
                }
            }
        });

        IMenuManager menuMgr = getViewSite().getActionBars().getMenuManager();
        menuMgr.add(new Action("Clear Saved Results for Project") {
            @Override
            public void run() {
                IProject p = resolveSelectedProject();
                if (p != null) {
                    ConanCorePlugin.getDefault().getTestService().clearProjectResults(p.getName());
                    displayStoredResults(p.getName(), null);
                }
            }
        });
    }

    public void runTestPackageCreate(IProject project) {
        selectProject(project);
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        summaryLabel.setText("Running 'conan create .' (with test_package) for " + project.getName() + "...");
        Job job = Job.create("Conan create + test_package (" + project.getName() + ")", monitor -> {
            try {
                ConanTestService svc = ConanCorePlugin.getDefault().getTestService();
                ConanTestRunSummary summary = svc.runConanCreateTestPackage(project, monitor);
                boolean focusBench = summary.testCases().isEmpty() && !summary.benchmarks().isEmpty();
                displayStoredResults(project.getName(), focusBench);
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
        summaryLabel.setText("Running 'conan test test_package' for " + project.getName() + "...");
        Job job = Job.create("Conan test test_package (" + project.getName() + ")", monitor -> {
            try {
                ConanCorePlugin core = ConanCorePlugin.getDefault();
                ConanProjectModel model = core.getWorkspaceManager().getModel(project);
                ConanTestRunSummary summary = core.getTestService().runConanTestOnly(project, model, monitor);
                boolean focusBench = summary.testCases().isEmpty() && !summary.benchmarks().isEmpty();
                displayStoredResults(project.getName(), focusBench);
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
        String filter = filterText != null && !filterText.isDisposed() ? filterText.getText().trim() : "";
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        summaryLabel.setText("Running GTest / GMock for " + project.getName() + "...");
        Job job = Job.create("GTest / GMock (" + project.getName() + ")", monitor -> {
            try {
                ConanCorePlugin.getDefault().getTestService().runGTest(project, filter, monitor);
                displayStoredResults(project.getName(), false);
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
        String filter = filterText != null && !filterText.isDisposed() ? filterText.getText().trim() : "";
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        summaryLabel.setText("Running Google Benchmarks for " + project.getName() + "...");
        Job job = Job.create("Google Benchmark (" + project.getName() + ")", monitor -> {
            try {
                ConanCorePlugin.getDefault().getTestService().runGoogleBenchmark(project, filter, monitor);
                displayStoredResults(project.getName(), true);
                return Status.OK_STATUS;
            } catch (Exception e) {
                return new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID, "Benchmark run failed", e);
            }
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

    /**
     * Populates both the GTest/GMock tab and the Google Benchmark tab from the persisted per-project store.
     *
     * @param projectName       name of the project to display
     * @param focusBenchmarkTab {@code Boolean.TRUE} to focus benchmarks, {@code Boolean.FALSE} to focus tests,
     *                          or {@code null} to focus whichever category ran most recently
     */
    private void displayStoredResults(String projectName, Boolean focusBenchmarkTab) {
        ConanTestService testService = ConanCorePlugin.getDefault().getTestService();
        Optional<ProjectTestResults> resultsOpt = testService != null
                ? testService.getProjectResults(projectName)
                : Optional.empty();

        Display.getDefault().asyncExec(() -> {
            if (summaryLabel == null || summaryLabel.isDisposed()) {
                return;
            }
            if (resultsOpt.isEmpty()) {
                testsViewer.setInput(List.of());
                benchViewer.setInput(List.of());
                testsTab.setText(TESTS_TAB_TITLE);
                benchTab.setText(BENCH_TAB_TITLE);
                summaryLabel.setText(EMPTY_SUMMARY);
                return;
            }

            ProjectTestResults results = resultsOpt.get();
            List<ConanTestCaseResult> tests = results.testCases();
            List<ConanBenchmarkResult> benches = results.benchmarks();
            testsViewer.setInput(tests);
            benchViewer.setInput(benches);

            testsTab.setText(results.lastTestRun() == null
                    ? TESTS_TAB_TITLE
                    : TESTS_TAB_TITLE + " (" + tests.size() + ")");
            benchTab.setText(results.lastBenchmarkRun() == null
                    ? BENCH_TAB_TITLE
                    : BENCH_TAB_TITLE + " (" + benches.size() + ")");

            summaryLabel.setText(formatCombinedSummary(results));

            boolean selectBench;
            if (focusBenchmarkTab != null) {
                selectBench = focusBenchmarkTab;
            } else {
                selectBench = results.lastBenchmarkRun() != null
                        && (results.lastTestRun() == null
                                || results.lastBenchmarkRunEpochMs() > results.lastTestRunEpochMs());
            }
            tabFolder.setSelection(selectBench ? 1 : 0);
        });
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
        if (!(sel instanceof ConanTestCaseResult tc) || activeProject == null || tc.filePath().isBlank()) {
            return;
        }
        IFile file = activeProject.getFile(tc.filePath());
        if (!file.exists()) {
            file = activeProject.getFile("test_package/" + tc.filePath());
        }
        if (file.exists()) {
            try {
                IDE.openEditor(getSite().getPage(), file);
            } catch (Exception ignored) {
            }
        }
    }

    private void refreshProjectList() {
        String preferredName = activeProject != null ? activeProject.getName() : null;
        projectCombo.removeAll();
        conanProjects = ConanCorePlugin.getDefault().getWorkspaceManager().getConanProjects();
        for (IProject p : conanProjects) {
            projectCombo.add(p.getName());
        }
        if (conanProjects.isEmpty()) {
            activeProject = null;
            return;
        }

        int selectedIdx = findBestInitialProjectIndex(preferredName);
        projectCombo.select(selectedIdx);
        activeProject = conanProjects.get(selectedIdx);
    }

    private int findBestInitialProjectIndex(String preferredName) {
        if (preferredName != null) {
            for (int i = 0; i < conanProjects.size(); i++) {
                if (conanProjects.get(i).getName().equals(preferredName)) {
                    return i;
                }
            }
        }
        ConanTestService testService = ConanCorePlugin.getDefault().getTestService();
        if (testService != null) {
            String lastActive = testService.getLastActiveProject();
            if (lastActive != null && !lastActive.isBlank()) {
                for (int i = 0; i < conanProjects.size(); i++) {
                    if (conanProjects.get(i).getName().equals(lastActive)) {
                        return i;
                    }
                }
            }
            int mostRecentIdx = -1;
            long mostRecentTs = -1L;
            for (int i = 0; i < conanProjects.size(); i++) {
                Optional<ProjectTestResults> r = testService.getProjectResults(conanProjects.get(i).getName());
                if (r.isPresent() && r.get().latestActivityEpochMs() >= mostRecentTs) {
                    mostRecentTs = r.get().latestActivityEpochMs();
                    mostRecentIdx = i;
                }
            }
            if (mostRecentIdx >= 0) {
                return mostRecentIdx;
            }
        }
        return 0;
    }

    private void selectProject(IProject project) {
        this.activeProject = project;
        if (project == null || projectCombo == null || projectCombo.isDisposed()) {
            return;
        }
        refreshProjectList();
        for (int i = 0; i < conanProjects.size(); i++) {
            if (conanProjects.get(i).equals(project)) {
                projectCombo.select(i);
                return;
            }
        }
    }

    private IProject resolveSelectedProject() {
        int idx = projectCombo.getSelectionIndex();
        if (idx >= 0 && idx < conanProjects.size()) {
            activeProject = conanProjects.get(idx);
            return activeProject;
        }
        refreshProjectList();
        return activeProject;
    }

    private void createTestColumn(String title, int width, java.util.function.Function<ConanTestCaseResult, String> fn) {
        TableViewerColumn col = new TableViewerColumn(testsViewer, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof ConanTestCaseResult r ? fn.apply(r) : "";
            }
        });
    }

    private void createBenchColumn(String title, int width, java.util.function.Function<ConanBenchmarkResult, String> fn) {
        TableViewerColumn col = new TableViewerColumn(benchViewer, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof ConanBenchmarkResult r ? fn.apply(r) : "";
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
        if (tabFolder != null) {
            tabFolder.setFocus();
        }
    }
}
