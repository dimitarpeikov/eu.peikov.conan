package org.eclipse.cmt.conan.core.testing;

import java.util.List;

/**
 * Combined latest test (GTest/GMock/test_package) and Google Benchmark results for a single project,
 * kept independently so consecutive GTest and Benchmark runs never erase each other.
 */
public record ProjectTestResults(
        String projectName,
        ConanTestRunSummary lastTestRun,
        long lastTestRunEpochMs,
        ConanTestRunSummary lastBenchmarkRun,
        long lastBenchmarkRunEpochMs) {

    public ProjectTestResults {
        projectName = projectName != null ? projectName : "";
    }

    public static ProjectTestResults empty(String projectName) {
        return new ProjectTestResults(projectName, null, 0L, null, 0L);
    }

    public List<ConanTestCaseResult> testCases() {
        return lastTestRun != null && lastTestRun.testCases() != null
                ? lastTestRun.testCases()
                : List.of();
    }

    public List<ConanBenchmarkResult> benchmarks() {
        return lastBenchmarkRun != null && lastBenchmarkRun.benchmarks() != null
                ? lastBenchmarkRun.benchmarks()
                : List.of();
    }

    public boolean hasAnyResults() {
        return lastTestRun != null || lastBenchmarkRun != null;
    }

    public long latestActivityEpochMs() {
        return Math.max(lastTestRunEpochMs, lastBenchmarkRunEpochMs);
    }

    /**
     * Merges a new run into this project's stored results without discarding the other category's last run.
     */
    public ProjectTestResults merge(
            ConanTestRunSummary run,
            boolean updatesTests,
            boolean updatesBenchmarks,
            long timestampEpochMs) {
        if (run == null) {
            return this;
        }
        String name = !run.projectName().isBlank() ? run.projectName() : this.projectName;
        ConanTestRunSummary nextTestRun = this.lastTestRun;
        long nextTestTs = this.lastTestRunEpochMs;
        ConanTestRunSummary nextBenchRun = this.lastBenchmarkRun;
        long nextBenchTs = this.lastBenchmarkRunEpochMs;

        if (updatesTests) {
            nextTestRun = new ConanTestRunSummary(
                    name,
                    run.runKind(),
                    run.exitCode(),
                    run.testCases() != null ? List.copyOf(run.testCases()) : List.of(),
                    List.of(),
                    "");
            nextTestTs = timestampEpochMs;
        }
        if (updatesBenchmarks) {
            nextBenchRun = new ConanTestRunSummary(
                    name,
                    run.runKind(),
                    run.exitCode(),
                    List.of(),
                    run.benchmarks() != null ? List.copyOf(run.benchmarks()) : List.of(),
                    "");
            nextBenchTs = timestampEpochMs;
        }
        return new ProjectTestResults(name, nextTestRun, nextTestTs, nextBenchRun, nextBenchTs);
    }
}
