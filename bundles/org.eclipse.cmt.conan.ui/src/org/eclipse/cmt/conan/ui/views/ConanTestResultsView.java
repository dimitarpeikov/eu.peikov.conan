package org.eclipse.cmt.conan.ui.views;

import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.testing.ConanBenchmarkResult;
import org.eclipse.cmt.conan.core.testing.ConanTestCaseResult;
import org.eclipse.cmt.conan.core.testing.ConanTestRunSummary;
import org.eclipse.cmt.conan.core.testing.ConanTestService;
import org.eclipse.cmt.conan.core.testing.TestPackageScaffolder;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.cmt.conan.ui.handlers.PushConanPackageHandler;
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
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.swt.SWT;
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
 */
public class ConanTestResultsView extends ViewPart {

    public static final String VIEW_ID = "org.eclipse.cmt.conan.ui.views.testResults";

    private Combo projectCombo;
    private Text filterText;
    private Label summaryLabel;
    private TableViewer testsViewer;
    private TableViewer benchViewer;
    private TabFolder tabFolder;

    private List<IProject> conanProjects = List.of();
    private IProject activeProject;

    @Override
    public void createPartControl(Composite parent) {
        Composite root = new Composite(parent, SWT.NONE);
        root.setLayout(new GridLayout(4, false));

        new Label(root, SWT.NONE).setText("Project:");
        projectCombo = new Combo(root, SWT.DROP_DOWN | SWT.READ_ONLY);
        projectCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        refreshProjectList();

        new Label(root, SWT.NONE).setText("Filter:");
        filterText = new Text(root, SWT.BORDER);
        filterText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        filterText.setMessage("e.g. *Suite* (--gtest_filter / --benchmark_filter)");

        summaryLabel = new Label(root, SWT.NONE);
        summaryLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 4, 1));
        summaryLabel.setText("Run Conan test_package, GTest/GMock, or Google Benchmark from the toolbar or project context menu.");

        tabFolder = new TabFolder(root, SWT.NONE);
        tabFolder.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true, 4, 1));

        // Tab 1: GTest / GMock & test_package tests
        TabItem testsTab = new TabItem(tabFolder, SWT.NONE);
        testsTab.setText("GTest / GMock & test_package");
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
        testsViewer.addDoubleClickListener(e -> openFailureLocation());
        testsTab.setControl(testsTable);

        // Tab 2: Google Benchmark
        TabItem benchTab = new TabItem(tabFolder, SWT.NONE);
        benchTab.setText("Google Benchmark");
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
    }

    public void runTestPackageCreate(IProject project) {
        selectProject(project);
        ConanUiPlugin.getDefault().getConsoleManager().showConsole();
        summaryLabel.setText("Running 'conan create .' (with test_package) for " + project.getName() + "...");
        Job job = Job.create("Conan create + test_package (" + project.getName() + ")", monitor -> {
            try {
                ConanTestService svc = ConanCorePlugin.getDefault().getTestService();
                ConanTestRunSummary summary = svc.runConanCreateTestPackage(project, monitor);
                displaySummary(summary, false);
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
                displaySummary(summary, false);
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
                ConanTestRunSummary summary = ConanCorePlugin.getDefault().getTestService()
                        .runGTest(project, filter, monitor);
                displaySummary(summary, false);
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
                ConanTestRunSummary summary = ConanCorePlugin.getDefault().getTestService()
                        .runGoogleBenchmark(project, filter, monitor);
                displaySummary(summary, true);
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

    private void displaySummary(ConanTestRunSummary summary, boolean focusBenchmarkTab) {
        Display.getDefault().asyncExec(() -> {
            if (summaryLabel.isDisposed()) {
                return;
            }
            testsViewer.setInput(summary.testCases());
            benchViewer.setInput(summary.benchmarks());
            String status = summary.isSuccess() ? "PASS" : "FAIL (exit " + summary.exitCode() + ")";
            summaryLabel.setText(String.format(
                    "[%s] %s (%s) — Tests: %d total (%d passed, %d failed, %d skipped) | Benchmarks: %d",
                    status,
                    summary.projectName(),
                    summary.runKind(),
                    summary.testCases().size(),
                    summary.passedCount(),
                    summary.failedCount(),
                    summary.skippedCount(),
                    summary.benchmarks().size()));
            if (focusBenchmarkTab || (summary.testCases().isEmpty() && !summary.benchmarks().isEmpty())) {
                tabFolder.setSelection(1);
            } else {
                tabFolder.setSelection(0);
            }
        });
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
        projectCombo.removeAll();
        conanProjects = ConanCorePlugin.getDefault().getWorkspaceManager().getConanProjects();
        for (IProject p : conanProjects) {
            projectCombo.add(p.getName());
        }
        if (!conanProjects.isEmpty()) {
            projectCombo.select(0);
            activeProject = conanProjects.get(0);
        }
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
