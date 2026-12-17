package org.eclipse.cmt.conan.builder.integrations;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.stream.Stream;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.extensions.IConanBuildIntegration;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.QualifiedName;

/**
 * Built-in Conan build integration that locates generated conan_toolchain.cmake and CMakeUserPresets.json
 * and exposes them as persistent project properties for CDT / CMake tooling.
 */
public class CMakeConanBuildIntegration implements IConanBuildIntegration {

    public static final QualifiedName PROP_CMAKE_TOOLCHAIN =
            new QualifiedName("org.eclipse.cmt.conan.builder", "cmakeToolchainFile");
    public static final QualifiedName PROP_CMAKE_USER_PRESETS =
            new QualifiedName("org.eclipse.cmt.conan.builder", "cmakeUserPresetsFile");

    @Override
    public String getName() {
        return "CMake Toolchain & Presets Integration";
    }

    @Override
    public boolean supports(IProject project, Path outputDirectory) {
        if (project == null || project.getLocation() == null) {
            return false;
        }
        Path projectDir = project.getLocation().toFile().toPath();
        return Files.exists(projectDir.resolve("CMakeLists.txt"))
                || (outputDirectory != null && Files.isDirectory(outputDirectory));
    }

    @Override
    public void apply(
            IProject project,
            Path outputDirectory,
            ConanCommandResult installResult,
            IProgressMonitor monitor) {
        Path projectDir = project.getLocation().toFile().toPath();
        Optional<Path> toolchain = findFile(outputDirectory, "conan_toolchain.cmake");
        if (toolchain.isEmpty()) {
            toolchain = findFile(projectDir, "conan_toolchain.cmake");
        }
        Path presets = projectDir.resolve("CMakeUserPresets.json");

        try {
            if (toolchain.isPresent()) {
                project.setPersistentProperty(PROP_CMAKE_TOOLCHAIN, toolchain.get().toAbsolutePath().toString());
                ConanCorePlugin.getDefault().fireOutput(
                        "[CMake Integration] Toolchain ready: " + toolchain.get(), false);
            }
            if (Files.isRegularFile(presets)) {
                project.setPersistentProperty(PROP_CMAKE_USER_PRESETS, presets.toAbsolutePath().toString());
                ConanCorePlugin.getDefault().fireOutput(
                        "[CMake Integration] CMakeUserPresets.json detected: " + presets, false);
            }
        } catch (CoreException e) {
            ConanCorePlugin.logWarning("Failed storing CMake integration properties", e);
        }
    }

    private Optional<Path> findFile(Path root, String fileName) {
        if (root == null || !Files.isDirectory(root)) {
            return Optional.empty();
        }
        try (Stream<Path> walk = Files.walk(root, 5)) {
            return walk.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().equals(fileName))
                    .min(Comparator.comparingInt(Path::getNameCount).thenComparing(Path::toString));
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
