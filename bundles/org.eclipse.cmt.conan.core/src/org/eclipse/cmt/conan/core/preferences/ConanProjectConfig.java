package org.eclipse.cmt.conan.core.preferences;

import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.toolchain.ToolchainConfig;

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
        ToolchainConfig toolchain) {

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
                BuildTarget.LOCAL_ID, "", ToolchainConfig.defaultConfig());
    }
}
