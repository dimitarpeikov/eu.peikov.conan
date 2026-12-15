package org.eclipse.cmt.conan.core.testing;

import java.util.List;

public record ConanTestRunSummary(
        String projectName,
        String runKind,
        int exitCode,
        List<ConanTestCaseResult> testCases,
        List<ConanBenchmarkResult> benchmarks,
        String rawOutput) {

    public long passedCount() {
        return testCases.stream().filter(t -> t.status() == ConanTestCaseResult.Status.PASSED).count();
    }

    public long failedCount() {
        return testCases.stream().filter(t -> t.status() == ConanTestCaseResult.Status.FAILED).count();
    }

    public long skippedCount() {
        return testCases.stream().filter(t -> t.status() == ConanTestCaseResult.Status.SKIPPED).count();
    }

    public boolean isSuccess() {
        return exitCode == 0 && failedCount() == 0;
    }
}
