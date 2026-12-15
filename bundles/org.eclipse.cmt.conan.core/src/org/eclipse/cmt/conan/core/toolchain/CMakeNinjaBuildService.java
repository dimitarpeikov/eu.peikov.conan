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
        Optional<Path> toolchainFile = locateToolchainFile(buildDir);
        if (toolchainFile.isEmpty()) {
            toolchainFile = locateToolchainFile(projectDir.resolve("build"));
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
        String script = "TOOLCHAIN=$(find " + quotedOut + " -maxdepth 4 -name conan_toolchain.cmake 2>/dev/null | head -n1); "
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

    private Optional<Path> locateToolchainFile(Path root) {
        if (root == null || !Files.isDirectory(root)) {
            return Optional.empty();
        }
        try (Stream<Path> walk = Files.walk(root, 4)) {
            return walk.filter(p -> Files.isRegularFile(p) && "conan_toolchain.cmake".equals(p.getFileName().toString()))
                    .findFirst();
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
