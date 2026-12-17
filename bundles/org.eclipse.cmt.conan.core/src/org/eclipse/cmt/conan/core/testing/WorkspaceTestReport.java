package org.eclipse.cmt.conan.core.testing;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Aggregated workspace-wide test and benchmark report across all Conan projects.
 */
public final class WorkspaceTestReport {

    public enum OverallStatus {
        PASS,
        FAIL,
        NOT_RUN
    }

    public record ProjectReportEntry(
            String projectName,
            OverallStatus overallStatus,
            ProjectTestResults results) {

        public boolean hasTests() {
            return results != null && results.lastTestRun() != null;
        }

        public boolean hasBenchmarks() {
            return results != null && results.lastBenchmarkRun() != null;
        }

        public boolean hasAnyResults() {
            return results != null && results.hasAnyResults();
        }

        public int totalTests() {
            return hasTests() ? results.testCases().size() : 0;
        }

        public long passedTests() {
            return hasTests() ? results.lastTestRun().passedCount() : 0L;
        }

        public long failedTests() {
            return hasTests() ? results.lastTestRun().failedCount() : 0L;
        }

        public long skippedTests() {
            return hasTests() ? results.lastTestRun().skippedCount() : 0L;
        }

        public boolean testsPassed() {
            return hasTests() && results.lastTestRun().isSuccess();
        }

        public int benchmarkCount() {
            return hasBenchmarks() ? results.benchmarks().size() : 0;
        }

        public boolean benchmarksPassed() {
            return hasBenchmarks() && results.lastBenchmarkRun().exitCode() == 0;
        }

        public long lastTestRunEpochMs() {
            return results != null ? results.lastTestRunEpochMs() : 0L;
        }

        public long lastBenchmarkRunEpochMs() {
            return results != null ? results.lastBenchmarkRunEpochMs() : 0L;
        }

        public long latestActivityEpochMs() {
            return results != null ? results.latestActivityEpochMs() : 0L;
        }

        public String formatOverallStatus() {
            return switch (overallStatus) {
                case PASS -> "PASS";
                case FAIL -> "FAIL";
                case NOT_RUN -> "NOT RUN";
            };
        }

        public String formatTestsSummary() {
            if (!hasTests()) {
                return "Not run";
            }
            ConanTestRunSummary tr = results.lastTestRun();
            int total = tr.testCases().size();
            long passed = tr.passedCount();
            long failed = tr.failedCount();
            if (tr.isSuccess()) {
                return total > 0 ? "PASS: " + passed + "/" + total : "PASS (exit 0)";
            }
            if (total > 0) {
                return "FAIL: " + passed + "/" + total + (failed > 0 ? " (" + failed + " failed)" : " (exit " + tr.exitCode() + ")");
            }
            return "FAIL (exit " + tr.exitCode() + ")";
        }

        public String formatBenchmarksSummary() {
            if (!hasBenchmarks()) {
                return "Not run";
            }
            ConanTestRunSummary br = results.lastBenchmarkRun();
            if (br.exitCode() == 0) {
                return "PASS: " + br.benchmarks().size();
            }
            return "FAIL (exit " + br.exitCode() + ")";
        }
    }

    public record ProjectTestCaseEntry(String projectName, ConanTestCaseResult testCase) {
    }

    public record ProjectBenchmarkEntry(String projectName, ConanBenchmarkResult benchmark) {
    }

    private static final DateTimeFormatter DEFAULT_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private final List<ProjectReportEntry> projects;
    private final List<ProjectTestCaseEntry> allTestCases;
    private final List<ProjectBenchmarkEntry> allBenchmarks;
    private final int projectsWithResults;
    private final int projectsPassing;
    private final int projectsFailing;
    private final int projectsWithTests;
    private final int projectsWithBenchmarks;
    private final boolean anyTestFailure;
    private final boolean anyBenchmarkFailure;
    private final long totalTests;
    private final long passedTests;
    private final long failedTests;
    private final long skippedTests;
    private final int totalBenchmarks;

    private WorkspaceTestReport(
            List<ProjectReportEntry> projects,
            List<ProjectTestCaseEntry> allTestCases,
            List<ProjectBenchmarkEntry> allBenchmarks) {
        this.projects = List.copyOf(projects);
        this.allTestCases = List.copyOf(allTestCases);
        this.allBenchmarks = List.copyOf(allBenchmarks);

        int withResults = 0;
        int passing = 0;
        int failing = 0;
        int withTests = 0;
        int withBench = 0;
        boolean testFail = false;
        boolean benchFail = false;
        long tests = 0L;
        long passed = 0L;
        long failed = 0L;
        long skipped = 0L;
        int benches = 0;

        for (ProjectReportEntry entry : projects) {
            if (entry.hasAnyResults()) {
                withResults++;
            }
            if (entry.overallStatus() == OverallStatus.PASS) {
                passing++;
            } else if (entry.overallStatus() == OverallStatus.FAIL) {
                failing++;
            }
            if (entry.hasTests()) {
                withTests++;
                tests += entry.totalTests();
                passed += entry.passedTests();
                failed += entry.failedTests();
                skipped += entry.skippedTests();
                if (!entry.testsPassed()) {
                    testFail = true;
                }
            }
            if (entry.hasBenchmarks()) {
                withBench++;
                benches += entry.benchmarkCount();
                if (!entry.benchmarksPassed()) {
                    benchFail = true;
                }
            }
        }

        this.projectsWithResults = withResults;
        this.projectsPassing = passing;
        this.projectsFailing = failing;
        this.projectsWithTests = withTests;
        this.projectsWithBenchmarks = withBench;
        this.anyTestFailure = testFail;
        this.anyBenchmarkFailure = benchFail;
        this.totalTests = tests;
        this.passedTests = passed;
        this.failedTests = failed;
        this.skippedTests = skipped;
        this.totalBenchmarks = benches;
    }

    public static WorkspaceTestReport build(
            List<String> workspaceProjectNames,
            Map<String, ProjectTestResults> storedResults) {
        Set<String> orderedNames = new LinkedHashSet<>();
        if (workspaceProjectNames != null) {
            for (String name : workspaceProjectNames) {
                if (name != null && !name.isBlank()) {
                    orderedNames.add(name);
                }
            }
        }
        if (storedResults != null) {
            for (Map.Entry<String, ProjectTestResults> entry : storedResults.entrySet()) {
                ProjectTestResults r = entry.getValue();
                if (r != null && r.hasAnyResults()) {
                    String name = !r.projectName().isBlank() ? r.projectName() : entry.getKey();
                    if (name != null && !name.isBlank()) {
                        orderedNames.add(name);
                    }
                }
            }
        }

        List<ProjectReportEntry> entries = new ArrayList<>(orderedNames.size());
        List<ProjectTestCaseEntry> testCases = new ArrayList<>();
        List<ProjectBenchmarkEntry> benchmarks = new ArrayList<>();

        for (String projectName : orderedNames) {
            ProjectTestResults results = storedResults != null ? storedResults.get(projectName) : null;
            if (results != null && !results.hasAnyResults()) {
                results = null;
            }
            OverallStatus status = evaluateOverallStatus(results);
            entries.add(new ProjectReportEntry(projectName, status, results));

            if (results != null) {
                for (ConanTestCaseResult tc : results.testCases()) {
                    testCases.add(new ProjectTestCaseEntry(projectName, tc));
                }
                for (ConanBenchmarkResult b : results.benchmarks()) {
                    benchmarks.add(new ProjectBenchmarkEntry(projectName, b));
                }
            }
        }

        return new WorkspaceTestReport(entries, testCases, benchmarks);
    }

    public static OverallStatus evaluateOverallStatus(ProjectTestResults results) {
        if (results == null || !results.hasAnyResults()) {
            return OverallStatus.NOT_RUN;
        }
        boolean testFailed = results.lastTestRun() != null && !results.lastTestRun().isSuccess();
        boolean benchFailed = results.lastBenchmarkRun() != null && results.lastBenchmarkRun().exitCode() != 0;
        return (testFailed || benchFailed) ? OverallStatus.FAIL : OverallStatus.PASS;
    }

    public List<ProjectReportEntry> projects() {
        return projects;
    }

    public List<ProjectTestCaseEntry> allTestCases() {
        return allTestCases;
    }

    public List<ProjectBenchmarkEntry> allBenchmarks() {
        return allBenchmarks;
    }

    public int totalProjects() {
        return projects.size();
    }

    public int projectsWithResults() {
        return projectsWithResults;
    }

    public int projectsPassing() {
        return projectsPassing;
    }

    public int projectsFailing() {
        return projectsFailing;
    }

    public int projectsNotRun() {
        return projects.size() - projectsWithResults;
    }

    public int projectsWithTests() {
        return projectsWithTests;
    }

    public int projectsWithBenchmarks() {
        return projectsWithBenchmarks;
    }

    public long totalTests() {
        return totalTests;
    }

    public long passedTests() {
        return passedTests;
    }

    public long failedTests() {
        return failedTests;
    }

    public long skippedTests() {
        return skippedTests;
    }

    public int totalBenchmarks() {
        return totalBenchmarks;
    }

    public OverallStatus overallStatus() {
        if (projectsFailing > 0) {
            return OverallStatus.FAIL;
        }
        if (projectsPassing > 0) {
            return OverallStatus.PASS;
        }
        return OverallStatus.NOT_RUN;
    }

    public String formatSummaryLine() {
        if (projects.isEmpty()) {
            return "No Conan projects found in workspace.";
        }
        if (projectsWithResults == 0) {
            return "All Projects (" + projects.size()
                    + " project(s)) — No saved test or benchmark results yet. Open the ⋮ menu to run.";
        }

        String testPart;
        if (projectsWithTests == 0) {
            testPart = "Tests: not run";
        } else {
            String st = anyTestFailure ? "FAIL" : "PASS";
            testPart = String.format("Tests: [%s] %d total (%d passed, %d failed, %d skipped)",
                    st, totalTests, passedTests, failedTests, skippedTests);
        }

        String benchPart;
        if (projectsWithBenchmarks == 0) {
            benchPart = "Benchmarks: not run";
        } else {
            String st = anyBenchmarkFailure ? "FAIL" : "PASS";
            benchPart = String.format("Benchmarks: [%s] %d", st, totalBenchmarks);
        }

        return String.format("All Projects (%d/%d run, %d pass, %d fail) — %s | %s",
                projectsWithResults, projects.size(), projectsPassing, projectsFailing, testPart, benchPart);
    }

    public String formatMarkdownReport() {
        return formatMarkdownReport(DEFAULT_TIME_FMT);
    }

    public String formatMarkdownReport(DateTimeFormatter formatter) {
        DateTimeFormatter fmt = formatter != null ? formatter : DEFAULT_TIME_FMT;
        StringBuilder sb = new StringBuilder();
        sb.append("# Conan Tests & Benchmarks Report (All Projects)\n\n");
        sb.append(formatSummaryLine()).append("\n\n");
        sb.append("| Project | Overall | Tests | Failed | Skipped | Last Test Run | Benchmarks | Last Benchmark Run |\n");
        sb.append("| --- | --- | --- | ---: | ---: | --- | --- | --- |\n");
        for (ProjectReportEntry entry : projects) {
            sb.append("| ").append(entry.projectName())
                    .append(" | ").append(entry.formatOverallStatus())
                    .append(" | ").append(entry.formatTestsSummary())
                    .append(" | ").append(entry.hasTests() ? String.valueOf(entry.failedTests()) : "-")
                    .append(" | ").append(entry.hasTests() ? String.valueOf(entry.skippedTests()) : "-")
                    .append(" | ").append(formatEpoch(entry.lastTestRunEpochMs(), fmt))
                    .append(" | ").append(entry.formatBenchmarksSummary())
                    .append(" | ").append(formatEpoch(entry.lastBenchmarkRunEpochMs(), fmt))
                    .append(" |\n");
        }

        List<ProjectTestCaseEntry> failures = allTestCases.stream()
                .filter(e -> e.testCase().status() == ConanTestCaseResult.Status.FAILED)
                .toList();
        if (!failures.isEmpty()) {
            sb.append("\n## Failed Tests (").append(failures.size()).append(")\n\n");
            for (ProjectTestCaseEntry f : failures) {
                sb.append("- `").append(f.projectName()).append("` — `")
                        .append(f.testCase().fullName()).append('`');
                if (f.testCase().failureMessage() != null && !f.testCase().failureMessage().isBlank()) {
                    sb.append(": ").append(f.testCase().failureMessage());
                }
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    private static String formatEpoch(long epochMs, DateTimeFormatter fmt) {
        if (epochMs <= 0L) {
            return "-";
        }
        return fmt.format(Instant.ofEpochMilli(epochMs));
    }
}
