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
        List<String> args = new ArrayList<>();
        if (outputFolder != null && !outputFolder.isBlank()) {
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
}
