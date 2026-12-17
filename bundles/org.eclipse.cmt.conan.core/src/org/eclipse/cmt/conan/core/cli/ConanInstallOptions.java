package org.eclipse.cmt.conan.core.cli;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.toolchain.ToolchainConfig;

public record ConanInstallOptions(
        String outputFolder,
        String hostProfile,
        String buildProfile,
        String buildPolicy,
        String extraArgs,
        ToolchainConfig toolchain) {

    public ConanInstallOptions(
            String outputFolder,
            String hostProfile,
            String buildProfile,
            String buildPolicy,
            String extraArgs) {
        this(outputFolder, hostProfile, buildProfile, buildPolicy, extraArgs, null);
    }

    public static ConanInstallOptions fromConfig(ConanProjectConfig config) {
        return new ConanInstallOptions(
                config.outputFolder(),
                config.hostProfile(),
                config.buildProfile(),
                config.buildPolicy(),
                config.extraArgs(),
                config.toolchain());
    }

    public List<String> toCliArgs() {
        return toCliArgs(false);
    }

    /**
     * Converts these install options to Conan 2.x CLI arguments.
     *
     * @param recipeDefinesLayout true when the project's conanfile.py/conanfile.txt already declares
     *                            a Conan layout (e.g. {@code cmake_layout}), which itself creates the
     *                            {@code build/} folder under {@code --output-folder}.
     */
    public List<String> toCliArgs(boolean recipeDefinesLayout) {
        List<String> args = new ArrayList<>();
        if (shouldPassOutputFolder(outputFolder, recipeDefinesLayout)) {
            args.add("--output-folder=" + outputFolder.trim());
        }
        if (hostProfile != null && !hostProfile.isBlank()) {
            args.add("-pr:h=" + hostProfile.trim());
        }
        if (buildProfile != null && !buildProfile.isBlank()) {
            args.add("-pr:b=" + buildProfile.trim());
        }
        if (buildPolicy != null && !buildPolicy.isBlank()) {
            args.add("--build=" + buildPolicy.trim());
        }
        if (toolchain != null) {
            args.add("-c");
            args.add("tools.cmake.cmaketoolchain:generator=" + toolchain.cmakeGenerator().getCmakeName());
            if (toolchain.buildType() != null && !toolchain.buildType().isBlank()) {
                args.add("-s");
                args.add("build_type=" + toolchain.buildType().trim());
            }
        }
        if (extraArgs != null && !extraArgs.isBlank()) {
            for (String token : extraArgs.trim().split("\\s+")) {
                if (!token.isBlank()) {
                    args.add(token);
                }
            }
        }
        return args;
    }

    /**
     * Returns whether {@code --output-folder=<outputFolder>} should be passed to {@code conan install}.
     * When a recipe already defines a layout (such as {@code cmake_layout}), Conan places build and
     * generator files inside {@code build/} relative to {@code --output-folder}; passing
     * {@code --output-folder=build} would nest them one folder too deep ({@code build/build/...}).
     */
    public static boolean shouldPassOutputFolder(String outputFolder, boolean recipeDefinesLayout) {
        if (outputFolder == null || outputFolder.isBlank()) {
            return false;
        }
        String normalized = outputFolder.trim().replace('\\', '/');
        while (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isEmpty() || ".".equals(normalized)) {
            return false;
        }
        if (recipeDefinesLayout && "build".equalsIgnoreCase(normalized)) {
            return false;
        }
        return true;
    }
}
