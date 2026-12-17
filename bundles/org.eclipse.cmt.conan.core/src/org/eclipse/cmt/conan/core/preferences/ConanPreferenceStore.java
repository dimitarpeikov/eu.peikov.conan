package org.eclipse.cmt.conan.core.preferences;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.toolchain.CMakeGeneratorKind;
import org.eclipse.cmt.conan.core.toolchain.CompilerKind;
import org.eclipse.cmt.conan.core.toolchain.ConanBuildMode;
import org.eclipse.cmt.conan.core.toolchain.ConanVersionBumpMode;
import org.eclipse.cmt.conan.core.toolchain.ToolchainConfig;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ProjectScope;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.osgi.service.prefs.BackingStoreException;

public final class ConanPreferenceStore {

    private ConanPreferenceStore() {
    }

    public static IEclipsePreferences getGlobalPreferences() {
        return InstanceScope.INSTANCE.getNode(ConanCorePlugin.PLUGIN_ID);
    }

    public static IEclipsePreferences getProjectPreferences(IProject project) {
        if (project == null) {
            return getGlobalPreferences();
        }
        return new ProjectScope(project).getNode(ConanCorePlugin.PLUGIN_ID);
    }

    public static void flush(IEclipsePreferences prefs) {
        if (prefs == null) {
            return;
        }
        try {
            prefs.flush();
        } catch (BackingStoreException e) {
            ConanCorePlugin.logError("Failed to persist Conan preferences", e);
        }
    }

    public static ConanProjectConfig loadProjectConfig(IProject project) {
        IEclipsePreferences global = getGlobalPreferences();
        IEclipsePreferences proj = project != null ? getProjectPreferences(project) : null;
        boolean useProject = proj != null && proj.getBoolean(ConanPreferenceConstants.PROJ_USE_PROJECT_SETTINGS, false);

        String envId = useProject
                ? proj.get(ConanPreferenceConstants.PROJ_ENVIRONMENT_ID, "")
                : global.get(ConanPreferenceConstants.PREF_ACTIVE_ENVIRONMENT_ID, "");
        if (envId.isBlank()) {
            envId = global.get(ConanPreferenceConstants.PREF_ACTIVE_ENVIRONMENT_ID, "");
        }

        String hostProfile = useProject
                ? proj.get(ConanPreferenceConstants.PROJ_HOST_PROFILE, ConanPreferenceConstants.DEFAULT_PROFILE)
                : global.get(ConanPreferenceConstants.PREF_DEFAULT_HOST_PROFILE, ConanPreferenceConstants.DEFAULT_PROFILE);

        String buildProfile = useProject
                ? proj.get(ConanPreferenceConstants.PROJ_BUILD_PROFILE, ConanPreferenceConstants.DEFAULT_PROFILE)
                : global.get(ConanPreferenceConstants.PREF_DEFAULT_BUILD_PROFILE, ConanPreferenceConstants.DEFAULT_PROFILE);

        String buildPolicy = useProject
                ? proj.get(ConanPreferenceConstants.PROJ_BUILD_POLICY, ConanPreferenceConstants.DEFAULT_BUILD_POLICY)
                : global.get(ConanPreferenceConstants.PREF_DEFAULT_BUILD_POLICY, ConanPreferenceConstants.DEFAULT_BUILD_POLICY);

        String outputFolder = useProject
                ? proj.get(ConanPreferenceConstants.PROJ_OUTPUT_FOLDER, ConanPreferenceConstants.DEFAULT_OUTPUT_FOLDER)
                : global.get(ConanPreferenceConstants.PREF_DEFAULT_OUTPUT_FOLDER, ConanPreferenceConstants.DEFAULT_OUTPUT_FOLDER);

        String extraArgs = useProject
                ? proj.get(ConanPreferenceConstants.PROJ_EXTRA_ARGS, "")
                : global.get(ConanPreferenceConstants.PREF_EXTRA_ARGS, "");

        boolean autoInstall = useProject
                ? proj.getBoolean(ConanPreferenceConstants.PROJ_AUTO_INSTALL, true)
                : global.getBoolean(ConanPreferenceConstants.PREF_AUTO_INSTALL_ON_SAVE, true);

        boolean useProjectRemotes = proj != null
                && proj.getBoolean(ConanPreferenceConstants.PROJ_USE_PROJECT_REMOTES, false);

        String buildTargetId = useProject
                ? proj.get(ConanPreferenceConstants.PROJ_BUILD_TARGET_ID, "")
                : global.get(ConanPreferenceConstants.PREF_ACTIVE_BUILD_TARGET_ID, BuildTarget.LOCAL_ID);
        if (buildTargetId.isBlank()) {
            buildTargetId = global.get(ConanPreferenceConstants.PREF_ACTIVE_BUILD_TARGET_ID, BuildTarget.LOCAL_ID);
        }

        String remoteProjectDir = proj != null
                ? proj.get(ConanPreferenceConstants.PROJ_REMOTE_PROJECT_DIR, "")
                : "";

        CompilerKind compiler = CompilerKind.fromString(useProject
                ? proj.get(ConanPreferenceConstants.PROJ_COMPILER, "gcc")
                : global.get(ConanPreferenceConstants.PREF_DEFAULT_COMPILER, "gcc"));
        String compilerVersion = useProject
                ? proj.get(ConanPreferenceConstants.PROJ_COMPILER_VERSION, "13")
                : global.get(ConanPreferenceConstants.PREF_DEFAULT_COMPILER_VERSION, "13");
        String cppStd = useProject
                ? proj.get(ConanPreferenceConstants.PROJ_CPPSTD, "gnu20")
                : global.get(ConanPreferenceConstants.PREF_DEFAULT_CPPSTD, "gnu20");
        String buildType = useProject
                ? proj.get(ConanPreferenceConstants.PROJ_BUILD_TYPE, "Debug")
                : global.get(ConanPreferenceConstants.PREF_DEFAULT_BUILD_TYPE, "Debug");
        CMakeGeneratorKind generator = CMakeGeneratorKind.fromString(useProject
                ? proj.get(ConanPreferenceConstants.PROJ_CMAKE_GENERATOR, "Ninja")
                : global.get(ConanPreferenceConstants.PREF_DEFAULT_CMAKE_GENERATOR, "Ninja"));
        String cPath = proj != null ? proj.get(ConanPreferenceConstants.PROJ_C_COMPILER_PATH, "") : "";
        String cxxPath = proj != null ? proj.get(ConanPreferenceConstants.PROJ_CXX_COMPILER_PATH, "") : "";
        boolean runCmake = useProject
                ? proj.getBoolean(ConanPreferenceConstants.PROJ_RUN_CMAKE_BUILD, true)
                : global.getBoolean(ConanPreferenceConstants.PREF_DEFAULT_RUN_CMAKE_BUILD, true);
        ConanBuildMode buildMode = ConanBuildMode.fromString(useProject
                ? proj.get(ConanPreferenceConstants.PROJ_BUILD_MODE, ConanPreferenceConstants.DEFAULT_BUILD_MODE)
                : global.get(ConanPreferenceConstants.PREF_DEFAULT_BUILD_MODE, ConanPreferenceConstants.DEFAULT_BUILD_MODE));
        ConanVersionBumpMode versionBumpMode = ConanVersionBumpMode.fromString(useProject
                ? proj.get(ConanPreferenceConstants.PROJ_VERSION_BUMP_MODE, ConanPreferenceConstants.DEFAULT_VERSION_BUMP_MODE)
                : global.get(ConanPreferenceConstants.PREF_DEFAULT_VERSION_BUMP_MODE, ConanPreferenceConstants.DEFAULT_VERSION_BUMP_MODE));

        ToolchainConfig tc = new ToolchainConfig(
                compiler, compilerVersion, cppStd, buildType, generator, cPath, cxxPath, runCmake);

        return new ConanProjectConfig(
                useProject,
                envId,
                hostProfile,
                buildProfile,
                buildPolicy,
                outputFolder,
                extraArgs,
                autoInstall,
                useProjectRemotes,
                buildTargetId,
                remoteProjectDir,
                tc,
                buildMode,
                versionBumpMode);
    }

    public static void saveProjectConfig(IProject project, ConanProjectConfig config) {
        if (project == null || config == null) {
            return;
        }
        IEclipsePreferences proj = getProjectPreferences(project);
        proj.putBoolean(ConanPreferenceConstants.PROJ_USE_PROJECT_SETTINGS, config.useProjectSettings());
        proj.put(ConanPreferenceConstants.PROJ_ENVIRONMENT_ID, nonNull(config.environmentId()));
        proj.put(ConanPreferenceConstants.PROJ_HOST_PROFILE, nonNull(config.hostProfile()));
        proj.put(ConanPreferenceConstants.PROJ_BUILD_PROFILE, nonNull(config.buildProfile()));
        proj.put(ConanPreferenceConstants.PROJ_BUILD_POLICY, nonNull(config.buildPolicy()));
        proj.put(ConanPreferenceConstants.PROJ_OUTPUT_FOLDER, nonNull(config.outputFolder()));
        proj.put(ConanPreferenceConstants.PROJ_EXTRA_ARGS, nonNull(config.extraArgs()));
        proj.putBoolean(ConanPreferenceConstants.PROJ_AUTO_INSTALL, config.autoInstall());
        proj.putBoolean(ConanPreferenceConstants.PROJ_USE_PROJECT_REMOTES, config.useProjectRemotes());
        proj.put(ConanPreferenceConstants.PROJ_BUILD_TARGET_ID, nonNull(config.buildTargetId()));
        proj.put(ConanPreferenceConstants.PROJ_REMOTE_PROJECT_DIR, nonNull(config.remoteProjectDir()));

        ToolchainConfig tc = config.toolchain() != null ? config.toolchain() : ToolchainConfig.defaultConfig();
        proj.put(ConanPreferenceConstants.PROJ_COMPILER, tc.compiler().getConanName());
        proj.put(ConanPreferenceConstants.PROJ_COMPILER_VERSION, nonNull(tc.compilerVersion()));
        proj.put(ConanPreferenceConstants.PROJ_CPPSTD, nonNull(tc.cppStd()));
        proj.put(ConanPreferenceConstants.PROJ_BUILD_TYPE, nonNull(tc.buildType()));
        proj.put(ConanPreferenceConstants.PROJ_CMAKE_GENERATOR, tc.cmakeGenerator().getCmakeName());
        proj.put(ConanPreferenceConstants.PROJ_C_COMPILER_PATH, nonNull(tc.cCompilerPath()));
        proj.put(ConanPreferenceConstants.PROJ_CXX_COMPILER_PATH, nonNull(tc.cxxCompilerPath()));
        proj.putBoolean(ConanPreferenceConstants.PROJ_RUN_CMAKE_BUILD, tc.runCmakeBuild());
        ConanBuildMode mode = config.buildMode() != null ? config.buildMode() : ConanBuildMode.CONAN_BUILD;
        proj.put(ConanPreferenceConstants.PROJ_BUILD_MODE, mode.getId());
        ConanVersionBumpMode bumpMode = config.versionBumpMode() != null ? config.versionBumpMode() : ConanVersionBumpMode.OFF;
        proj.put(ConanPreferenceConstants.PROJ_VERSION_BUMP_MODE, bumpMode.getId());

        flush(proj);
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }
}
