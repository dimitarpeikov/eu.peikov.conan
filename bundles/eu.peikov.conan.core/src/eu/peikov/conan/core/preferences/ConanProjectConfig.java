package eu.peikov.conan.core.preferences;

import eu.peikov.conan.core.target.BuildTarget;
import eu.peikov.conan.core.toolchain.ConanBuildMode;
import eu.peikov.conan.core.toolchain.ConanVersionBumpMode;
import eu.peikov.conan.core.toolchain.ToolchainConfig;

public record ConanProjectConfig(
        boolean useProjectSettings,
        String environmentId,
        String hostProfile,
        String buildProfile,
        String buildPolicy,
        String outputFolder,
        String extraArgs,
        boolean autoInstall,
        boolean useProjectRemotes,
        String buildTargetId,
        String remoteProjectDir,
        ToolchainConfig toolchain,
        ConanBuildMode buildMode,
        ConanVersionBumpMode versionBumpMode) {

    public ConanProjectConfig {
        toolchain = toolchain != null ? toolchain : ToolchainConfig.defaultConfig();
        buildMode = buildMode != null ? buildMode : ConanBuildMode.CONAN_BUILD;
        versionBumpMode = versionBumpMode != null ? versionBumpMode : ConanVersionBumpMode.OFF;
    }

    public ConanProjectConfig(
            boolean useProjectSettings,
            String environmentId,
            String hostProfile,
            String buildProfile,
            String buildPolicy,
            String outputFolder,
            String extraArgs,
            boolean autoInstall,
            boolean useProjectRemotes,
            String buildTargetId,
            String remoteProjectDir,
            ToolchainConfig toolchain,
            ConanBuildMode buildMode) {
        this(useProjectSettings, environmentId, hostProfile, buildProfile, buildPolicy,
                outputFolder, extraArgs, autoInstall, useProjectRemotes,
                buildTargetId, remoteProjectDir, toolchain, buildMode, ConanVersionBumpMode.OFF);
    }

    public ConanProjectConfig(
            boolean useProjectSettings,
            String environmentId,
            String hostProfile,
            String buildProfile,
            String buildPolicy,
            String outputFolder,
            String extraArgs,
            boolean autoInstall,
            boolean useProjectRemotes,
            String buildTargetId,
            String remoteProjectDir,
            ToolchainConfig toolchain) {
        this(useProjectSettings, environmentId, hostProfile, buildProfile, buildPolicy,
                outputFolder, extraArgs, autoInstall, useProjectRemotes,
                buildTargetId, remoteProjectDir, toolchain, ConanBuildMode.CONAN_BUILD, ConanVersionBumpMode.OFF);
    }

    public ConanProjectConfig(
            boolean useProjectSettings,
            String environmentId,
            String hostProfile,
            String buildProfile,
            String buildPolicy,
            String outputFolder,
            String extraArgs,
            boolean autoInstall,
            boolean useProjectRemotes) {
        this(useProjectSettings, environmentId, hostProfile, buildProfile, buildPolicy,
                outputFolder, extraArgs, autoInstall, useProjectRemotes,
                BuildTarget.LOCAL_ID, "", ToolchainConfig.defaultConfig(),
                ConanBuildMode.CONAN_BUILD, ConanVersionBumpMode.OFF);
    }
}
