package org.eclipse.cmt.conan.core.testing;

public record ConanTestCaseResult(
        String suiteName,
        String testName,
        Status status,
        long durationMs,
        String failureMessage,
        String filePath,
        int lineNumber) {

    public enum Status {
        PASSED,
        FAILED,
        SKIPPED
    }

    public String fullName() {
        return suiteName.isBlank() ? testName : suiteName + "." + testName;
    }
}
