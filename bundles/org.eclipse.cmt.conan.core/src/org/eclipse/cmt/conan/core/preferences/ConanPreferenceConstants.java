package org.eclipse.cmt.conan.core.preferences;

public final class ConanPreferenceConstants {

    private ConanPreferenceConstants() {
    }

    // Global preferences
    public static final String PREF_ENVIRONMENTS_JSON = "conan.python.environments";
    public static final String PREF_ACTIVE_ENVIRONMENT_ID = "conan.python.activeEnvironmentId";
    public static final String PREF_CONAN_HOME = "conan.home";
    public static final String PREF_DEFAULT_BUILD_POLICY = "conan.build.policy";
    public static final String PREF_DEFAULT_OUTPUT_FOLDER = "conan.build.outputFolder";
    public static final String PREF_DEFAULT_HOST_PROFILE = "conan.profile.host";
    public static final String PREF_DEFAULT_BUILD_PROFILE = "conan.profile.build";
    public static final String PREF_AUTO_INSTALL_ON_SAVE = "conan.build.autoInstallOnSave";
    public static final String PREF_REMOTES_JSON = "conan.remotes";
    public static final String PREF_EXTRA_ARGS = "conan.build.extraArgs";
    public static final String PREF_BUILD_TARGETS_JSON = "conan.targets";
    public static final String PREF_ACTIVE_BUILD_TARGET_ID = "conan.targets.activeId";
    public static final String PREF_DEFAULT_COMPILER = "conan.toolchain.compiler";
    public static final String PREF_DEFAULT_COMPILER_VERSION = "conan.toolchain.compilerVersion";
    public static final String PREF_DEFAULT_CPPSTD = "conan.toolchain.cppstd";
    public static final String PREF_DEFAULT_BUILD_TYPE = "conan.toolchain.buildType";
    public static final String PREF_DEFAULT_CMAKE_GENERATOR = "conan.toolchain.cmakeGenerator";
    public static final String PREF_DEFAULT_RUN_CMAKE_BUILD = "conan.toolchain.runCmakeBuild";
    public static final String PREF_DEFAULT_BUILD_MODE = "conan.build.mode";
    public static final String PREF_DEFAULT_VERSION_BUMP_MODE = "conan.build.versionBumpMode";
    public static final String PREF_CATALOG_AUTO_REFRESH_ENABLED = "conan.catalog.autoRefreshEnabled";
    public static final String PREF_CATALOG_REFRESH_PERIOD_HOURS = "conan.catalog.refreshPeriodHours";
    public static final String PREF_CATALOG_LAST_REFRESH_MS = "conan.catalog.lastRefreshMs";
    public static final String PREF_NEW_PROJECT_DEFAULTS_JSON = "conan.newProject.defaultProperties";

    // Project-specific override toggles & settings
    public static final String PROJ_USE_PROJECT_SETTINGS = "conan.project.useProjectSettings";
    public static final String PROJ_ENVIRONMENT_ID = "conan.project.environmentId";
    public static final String PROJ_HOST_PROFILE = "conan.project.profile.host";
    public static final String PROJ_BUILD_PROFILE = "conan.project.profile.build";
    public static final String PROJ_BUILD_POLICY = "conan.project.build.policy";
    public static final String PROJ_OUTPUT_FOLDER = "conan.project.build.outputFolder";
    public static final String PROJ_EXTRA_ARGS = "conan.project.build.extraArgs";
    public static final String PROJ_USE_PROJECT_REMOTES = "conan.project.useProjectRemotes";
    public static final String PROJ_REMOTES_JSON = "conan.project.remotes";
    public static final String PROJ_AUTO_INSTALL = "conan.project.autoInstall";
    public static final String PROJ_BUILD_TARGET_ID = "conan.project.buildTargetId";
    public static final String PROJ_REMOTE_PROJECT_DIR = "conan.project.remoteProjectDir";
    public static final String PROJ_COMPILER = "conan.project.toolchain.compiler";
    public static final String PROJ_COMPILER_VERSION = "conan.project.toolchain.compilerVersion";
    public static final String PROJ_CPPSTD = "conan.project.toolchain.cppstd";
    public static final String PROJ_BUILD_TYPE = "conan.project.toolchain.buildType";
    public static final String PROJ_CMAKE_GENERATOR = "conan.project.toolchain.cmakeGenerator";
    public static final String PROJ_C_COMPILER_PATH = "conan.project.toolchain.cCompilerPath";
    public static final String PROJ_CXX_COMPILER_PATH = "conan.project.toolchain.cxxCompilerPath";
    public static final String PROJ_RUN_CMAKE_BUILD = "conan.project.toolchain.runCmakeBuild";
    public static final String PROJ_BUILD_MODE = "conan.project.build.mode";
    public static final String PROJ_VERSION_BUMP_MODE = "conan.project.build.versionBumpMode";

    // Defaults
    public static final String DEFAULT_BUILD_POLICY = "missing";
    public static final String DEFAULT_OUTPUT_FOLDER = "build";
    public static final String DEFAULT_PROFILE = "default";
    public static final String DEFAULT_BUILD_MODE = "conan_build";
    public static final String DEFAULT_VERSION_BUMP_MODE = "off";
    public static final int DEFAULT_CATALOG_REFRESH_PERIOD_HOURS = 24;
}
