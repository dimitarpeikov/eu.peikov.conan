package org.eclipse.cmt.conan.core.toolchain;

/**
 * Configuration for typical Conan C++ CMake + Ninja + GCC/Clang builds.
 */
public record ToolchainConfig(
        CompilerKind compiler,
        String compilerVersion,
        String cppStd,
        String buildType,
        CMakeGeneratorKind cmakeGenerator,
        String cCompilerPath,
        String cxxCompilerPath,
        boolean runCmakeBuild) {

    public static ToolchainConfig defaultConfig() {
        return new ToolchainConfig(
                CompilerKind.GCC,
                "13",
                "gnu20",
                "Debug",
                CMakeGeneratorKind.NINJA,
                "",
                "",
                true);
    }

    public String effectiveCCompiler() {
        return (cCompilerPath != null && !cCompilerPath.isBlank())
                ? cCompilerPath.trim()
                : compiler.getCExecutable();
    }

    public String effectiveCxxCompiler() {
        return (cxxCompilerPath != null && !cxxCompilerPath.isBlank())
                ? cxxCompilerPath.trim()
                : compiler.getCxxExecutable();
    }

    /**
     * Generates a Conan 2.x profile configured for CMake + Ninja + GCC/Clang.
     */
    public String generateConan2Profile(String osName, String arch) {
        String os = (osName == null || osName.isBlank()) ? "Linux" : osName;
        String architecture = (arch == null || arch.isBlank()) ? "x86_64" : arch;
        String ver = (compilerVersion == null || compilerVersion.isBlank())
                ? (compiler == CompilerKind.CLANG ? "18" : "13")
                : compilerVersion.trim();
        String std = (cppStd == null || cppStd.isBlank()) ? "gnu20" : cppStd.trim();
        String bt = (buildType == null || buildType.isBlank()) ? "Debug" : buildType.trim();

        return """
                [settings]
                os=%s
                arch=%s
                build_type=%s
                compiler=%s
                compiler.version=%s
                compiler.cppstd=%s
                compiler.libcxx=%s

                [conf]
                tools.cmake.cmaketoolchain:generator=%s
                tools.build:compiler_executables={"c": "%s", "cpp": "%s"}
                """.formatted(
                os,
                architecture,
                bt,
                compiler.getConanName(),
                ver,
                std,
                compiler.getDefaultLibcxx(),
                cmakeGenerator.getCmakeName(),
                effectiveCCompiler(),
                effectiveCxxCompiler());
    }
}
