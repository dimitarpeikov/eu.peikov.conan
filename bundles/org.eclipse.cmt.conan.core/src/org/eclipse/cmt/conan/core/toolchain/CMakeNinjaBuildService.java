package org.eclipse.cmt.conan.core.toolchain;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.target.BuildTargetManager;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.SubMonitor;

/**
 * Orchestrates CMake configure + Ninja/Make build using Conan's generated conan_toolchain.cmake
 * and GCC/Clang compilers, on either the local workstation or a remote SSH host.
 */
public class CMakeNinjaBuildService {

    private final BuildTargetManager targetManager;

    public CMakeNinjaBuildService(BuildTargetManager targetManager) {
        this.targetManager = targetManager;
    }

    public ConanCommandResult configureAndBuild(
            IProject project,
            ConanProjectConfig config,
            IProgressMonitor monitor) throws IOException {
        SubMonitor sub = SubMonitor.convert(monitor, "CMake + " + config.toolchain().cmakeGenerator().getCmakeName()
                + " build (" + project.getName() + ")", 100);

        BuildTarget target = targetManager.getEffectiveTarget(project);
        ToolchainConfig tc = config.toolchain();
        String outputFolder = (config.outputFolder() == null || config.outputFolder().isBlank())
                ? "build"
                : config.outputFolder().trim();

        if (target.isRemoteSsh()) {
            String remoteDir = target.resolveRemoteProjectDir(project.getName(), config.remoteProjectDir());
            List<String> configureCmd = buildRemoteConfigureAndBuildScript(outputFolder, tc);
            return targetManager.executeOverSsh(target, remoteDir, configureCmd, Map.of(), sub.split(100));
        }

        if (project.getLocation() == null) {
            throw new IOException("Project has no local filesystem path.");
        }
        Path projectDir = project.getLocation().toFile().toPath();
        Path buildDir = projectDir.resolve(outputFolder);
        Optional<Path> toolchainFile = locateToolchainFile(buildDir, tc.buildType());
        if (toolchainFile.isEmpty()) {
            toolchainFile = locateToolchainFile(projectDir.resolve("build"), tc.buildType());
        }

        List<String> configureCmd = buildLocalConfigureCommand(projectDir, buildDir, toolchainFile.orElse(null), tc);
        sub.subTask("Configuring CMake (" + tc.cmakeGenerator().getCmakeName() + ", " + tc.compiler().getConanName() + ")...");
        ConanCommandResult cfgRes = targetManager.executeLocally(projectDir.toString(), configureCmd, Map.of(), sub.split(45));
        if (!cfgRes.isSuccess()) {
            return cfgRes;
        }

        List<String> buildCmd = List.of("cmake", "--build", buildDir.toString());
        sub.subTask("Building with " + tc.cmakeGenerator().getCmakeName() + "...");
        return targetManager.executeLocally(projectDir.toString(), buildCmd, Map.of(), sub.split(55));
    }

    public static List<String> buildLocalConfigureCommand(
            Path sourceDir,
            Path buildDir,
            Path toolchainFile,
            ToolchainConfig tc) {
        List<String> cmd = new ArrayList<>();
        cmd.add("cmake");
        cmd.add("-S");
        cmd.add(sourceDir.toAbsolutePath().toString());
        cmd.add("-B");
        cmd.add(buildDir.toAbsolutePath().toString());
        cmd.add("-G");
        cmd.add(tc.cmakeGenerator().getCmakeName());
        if (toolchainFile != null) {
            cmd.add("-DCMAKE_TOOLCHAIN_FILE=" + toolchainFile.toAbsolutePath());
        }
        if (tc.buildType() != null && !tc.buildType().isBlank()) {
            cmd.add("-DCMAKE_BUILD_TYPE=" + tc.buildType().trim());
        }
        cmd.add("-DCMAKE_C_COMPILER=" + tc.effectiveCCompiler());
        cmd.add("-DCMAKE_CXX_COMPILER=" + tc.effectiveCxxCompiler());
        return cmd;
    }

    private static List<String> buildRemoteConfigureAndBuildScript(String outputFolder, ToolchainConfig tc) {
        String quotedOut = BuildTargetManager.shellQuote(outputFolder);
        String quotedBuildType = BuildTargetManager.shellQuote(tc.buildType() != null ? tc.buildType().trim() : "");
        String script = "TOOLCHAIN=$(find " + quotedOut + " build -maxdepth 5 -name conan_toolchain.cmake 2>/dev/null "
                + "| grep -v '/build/build/' | grep -i " + quotedBuildType + " | head -n1); "
                + "if [ -z \"$TOOLCHAIN\" ]; then TOOLCHAIN=$(find " + quotedOut + " build -maxdepth 5 -name conan_toolchain.cmake 2>/dev/null | head -n1); fi; "
                + "TC_ARG=\"\"; if [ -n \"$TOOLCHAIN\" ]; then TC_ARG=\"-DCMAKE_TOOLCHAIN_FILE=$TOOLCHAIN\"; fi; "
                + "cmake -S . -B " + quotedOut
                + " -G " + BuildTargetManager.shellQuote(tc.cmakeGenerator().getCmakeName())
                + " $TC_ARG"
                + " -DCMAKE_BUILD_TYPE=" + BuildTargetManager.shellQuote(tc.buildType())
                + " -DCMAKE_C_COMPILER=" + BuildTargetManager.shellQuote(tc.effectiveCCompiler())
                + " -DCMAKE_CXX_COMPILER=" + BuildTargetManager.shellQuote(tc.effectiveCxxCompiler())
                + " && cmake --build " + quotedOut;
        return List.of("bash", "-lc", script);
    }

    public static Optional<Path> locateToolchainFile(Path root, String buildType) {
        if (root == null || !Files.isDirectory(root)) {
            return Optional.empty();
        }
        String bt = (buildType == null) ? "" : buildType.trim().toLowerCase();
        try (Stream<Path> walk = Files.walk(root, 5)) {
            return walk.filter(p -> Files.isRegularFile(p) && "conan_toolchain.cmake".equals(p.getFileName().toString()))
                    .sorted((a, b) -> {
                        int scoreA = scoreToolchainCandidate(root, a, bt);
                        int scoreB = scoreToolchainCandidate(root, b, bt);
                        if (scoreA != scoreB) {
                            return Integer.compare(scoreA, scoreB);
                        }
                        int depthCmp = Integer.compare(a.getNameCount(), b.getNameCount());
                        return depthCmp != 0 ? depthCmp : a.toString().compareTo(b.toString());
                    })
                    .findFirst();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static int scoreToolchainCandidate(Path root, Path candidate, String lowerBuildType) {
        String rel = root.relativize(candidate).toString().replace('\\', '/').toLowerCase();
        int score = 0;
        // Penalize stale nested build/build/... directories
        if (rel.startsWith("build/") || rel.contains("/build/")) {
            score += 100;
        }
        // Prefer the toolchain matching the requested build type (e.g. Debug/generators/conan_toolchain.cmake)
        if (!lowerBuildType.isEmpty()
                && (rel.startsWith(lowerBuildType + "/") || rel.contains("/" + lowerBuildType + "/"))) {
            score -= 10;
        }
        return score;
    }
}
