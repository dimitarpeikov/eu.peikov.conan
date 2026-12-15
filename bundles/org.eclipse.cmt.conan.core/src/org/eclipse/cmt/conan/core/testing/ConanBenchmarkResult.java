package org.eclipse.cmt.conan.core.testing;

public record ConanBenchmarkResult(
        String name,
        long iterations,
        double realTime,
        double cpuTime,
        String timeUnit,
        double itemsPerSecond,
        double bytesPerSecond) {
}
