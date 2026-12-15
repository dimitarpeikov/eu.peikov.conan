package org.eclipse.cmt.conan.core.target;

public record ToolchainProbeResult(
        boolean reachable,
        String osInfo,
        String pythonVersion,
        boolean venvAvailable,
        String conanVersion,
        String cmakeVersion,
        String ninjaVersion,
        String gccVersion,
        String clangVersion,
        String gdbVersion,
        String gdbserverVersion,
        String errorMessage) {

    public String toSummary() {
        if (!reachable) {
            return "Target unreachable: " + (errorMessage == null ? "connection failed" : errorMessage);
        }
        return """
                OS: %s
                Python: %s (venv: %s)
                Conan: %s
                CMake: %s
                Ninja: %s
                GCC: %s
                Clang: %s
                GDB: %s
                gdbserver: %s""".formatted(
                orMissing(osInfo),
                orMissing(pythonVersion),
                venvAvailable ? "available" : "missing",
                orMissing(conanVersion),
                orMissing(cmakeVersion),
                orMissing(ninjaVersion),
                orMissing(gccVersion),
                orMissing(clangVersion),
                orMissing(gdbVersion),
                orMissing(gdbserverVersion));
    }

    private static String orMissing(String s) {
        return (s == null || s.isBlank()) ? "not found" : s.trim();
    }
}
