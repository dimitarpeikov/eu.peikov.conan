package org.eclipse.cmt.conan.core.remote;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCliService;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.json.ConanJson;
import org.eclipse.cmt.conan.core.model.ConanRecipeVersionBumper;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.SubMonitor;

/**
 * Publishes (pushes) Conan 2.x packages to push-capable registries including
 * Local Conan Registry (conan_server), Sonatype Nexus 3 Conan hosted repositories, and Artifactory.
 */
public class ConanPublishService {

    public record PublishOptions(
            String packageReference,
            String userChannel,
            ConanRemote targetRemote,
            boolean onlyRecipe,
            boolean runCreateBeforeUpload,
            boolean skipTestPackage,
            boolean forceUpload,
            String username,
            String password) {
    }

    private final ConanCliService cliService;
    private final ConanRemoteManager remoteManager;

    public ConanPublishService(ConanCliService cliService, ConanRemoteManager remoteManager) {
        this.cliService = cliService;
        this.remoteManager = remoteManager;
    }

    /**
     * Authenticates to a remote registry (Nexus 3, Local conan_server, Artifactory) using
     * Conan 2.x environment variables so credentials are never logged on the command line.
     */
    public ConanCommandResult loginRemote(
            IProject project,
            ConanRemote remote,
            String username,
            String password,
            IProgressMonitor monitor) throws IOException {
        if (remote == null || remote.getName().isBlank()) {
            throw new IOException("No target Conan remote selected.");
        }
        ensureRemoteRegistered(project, remote, monitor);

        Map<String, String> authEnv = buildAuthEnvironment(remote.getName(), username, password);
        return cliService.executeWithEnv(
                project,
                null,
                buildAuthArgs(remote.getName()),
                authEnv,
                monitor);
    }

    /**
     * Exports or creates a Conan package and uploads it to the selected Local Registry or Nexus remote.
     */
    public ConanCommandResult publishPackage(
            IProject project,
            PublishOptions options,
            IProgressMonitor monitor) throws IOException {
        if (project == null || project.getLocation() == null) {
            throw new IOException("Project has no filesystem location.");
        }
        ConanRemote remote = options.targetRemote();
        if (remote == null || !remote.isAllowPush()) {
            throw new IOException("Selected remote does not allow pushing packages. Choose a Local Conan Registry or Nexus remote.");
        }

        SubMonitor sub = SubMonitor.convert(monitor, "Publishing package to " + remote.getName(), 100);
        Path projectDir = project.getLocation().toFile().toPath();

        // 1. Ensure remote exists in Conan CLI config
        sub.subTask("Ensuring remote '" + remote.getName() + "' is registered...");
        ensureRemoteRegistered(project, remote, sub.split(10));

        // 2. Authenticate if credentials provided
        Map<String, String> authEnv = buildAuthEnvironment(remote.getName(), options.username(), options.password());
        if (!authEnv.isEmpty()) {
            sub.subTask("Authenticating to " + remote.getName() + "...");
            ConanCommandResult authRes = cliService.executeWithEnv(
                    project, null, buildAuthArgs(remote.getName()), authEnv, sub.split(15));
            if (!authRes.isSuccess()) {
                return authRes;
            }
        }

        // 3. Export or Create the package in local/remote Conan cache
        ConanProjectConfig cfg = ConanPreferenceStore.loadProjectConfig(project);
        String effectivePackageRef = options.packageReference();
        if (options.onlyRecipe()) {
            sub.subTask("Exporting recipe...");
            List<String> exportArgs = buildExportArgs(options.userChannel());
            ConanCommandResult expRes = cliService.execute(project, projectDir, exportArgs, sub.split(35));
            if (!expRes.isSuccess()) {
                return expRes;
            }
        } else if (options.runCreateBeforeUpload()) {
            if (cfg.versionBumpMode().shouldBumpOnConanCreate()) {
                Optional<ConanRecipeVersionBumper.BumpResult> bumped = ConanRecipeVersionBumper
                        .bumpProjectPatchVersion(project, "conan create", sub.newChild(0));
                if (bumped.isPresent()) {
                    effectivePackageRef = ConanRecipeVersionBumper.updatePackageReferenceVersion(
                            effectivePackageRef, bumped.get());
                    if (ConanCorePlugin.getDefault() != null
                            && ConanCorePlugin.getDefault().getWorkspaceManager() != null) {
                        ConanCorePlugin.getDefault().getWorkspaceManager().refreshLight();
                    }
                }
            }
            sub.subTask("Building package via 'conan create'...");
            List<String> createArgs = buildCreateArgs(cfg, options.userChannel(), options.skipTestPackage());
            ConanCommandResult createRes = cliService.execute(project, projectDir, createArgs, sub.split(40));
            if (!createRes.isSuccess()) {
                return createRes;
            }
        }

        // 4. Upload to Local Conan Registry or Nexus 3
        sub.subTask("Uploading " + effectivePackageRef + " to " + remote.getName() + "...");
        List<String> uploadArgs = buildUploadArgs(
                fullReferenceWithUserChannel(effectivePackageRef, options.userChannel()),
                remote.getName(),
                options.onlyRecipe(),
                options.forceUpload());
        return cliService.executeWithEnv(project, projectDir, uploadArgs, authEnv, sub.split(35));
    }

    public List<ConanRemote> getPushableRemotes(IProject project) {
        return remoteManager.getProjectRemotes(project).stream()
                .filter(r -> r.isEnabled() && r.isAllowPush())
                .toList();
    }

    /**
     * Queries packages currently stored in a Conan remote registry (Local Registry, Nexus 3, etc.).
     */
    public List<String> listRemotePackageReferences(
            IProject project,
            ConanRemote remote,
            String pattern,
            IProgressMonitor monitor) throws IOException {
        if (remote == null || remote.getName().isBlank()) {
            throw new IOException("No Conan remote selected.");
        }
        ensureRemoteRegistered(project, remote, monitor);
        String query = (pattern == null || pattern.isBlank()) ? "*/*" : pattern.trim();
        ConanCommandResult res = cliService.listRemotePackages(project, query, remote.getName(), monitor);
        if (!res.isSuccess()) {
            throw new IOException("Failed to list packages in '" + remote.getName() + "': " + res.combinedOutput());
        }
        return parseRemotePackageReferences(res.stdout());
    }

    public static List<String> parseRemotePackageReferences(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        int start = json.indexOf('{');
        if (start < 0) {
            return List.of();
        }
        Set<String> refs = new LinkedHashSet<>();
        Map<String, Object> root = ConanJson.parseObject(json.substring(start));
        for (Object remoteVal : root.values()) {
            Map<String, Object> remoteObj = ConanJson.asObject(remoteVal);
            for (String key : remoteObj.keySet()) {
                if (!"error".equals(key) && key.contains("/")) {
                    refs.add(key);
                }
            }
        }
        return new ArrayList<>(refs);
    }

    private void ensureRemoteRegistered(IProject project, ConanRemote remote, IProgressMonitor monitor) throws IOException {
        List<String> addArgs = ConanRemoteManager.buildRemoteAddArgs(remote);
        ConanCommandResult res = cliService.execute(project, null, addArgs, monitor);
        if (!res.isSuccess()) {
            throw new IOException("Failed to register remote '" + remote.getName() + "': " + res.combinedOutput());
        }
    }

    public static List<String> buildAuthArgs(String remoteName) {
        return List.of(
                "remote",
                "auth",
                remoteName,
                "--with-user",
                "--force",
                "-cc",
                "core:non_interactive=True");
    }

    public static Map<String, String> buildAuthEnvironment(String remoteName, String username, String password) {
        Map<String, String> env = new LinkedHashMap<>();
        if (remoteName == null || remoteName.isBlank()) {
            return env;
        }
        String sanitized = remoteName.trim().toUpperCase().replaceAll("[^A-Z0-9]", "_");
        if (username != null && !username.isBlank()) {
            env.put("CONAN_LOGIN_USERNAME_" + sanitized, username.trim());
        }
        if (password != null && !password.isBlank()) {
            env.put("CONAN_PASSWORD_" + sanitized, password);
        }
        return env;
    }

    public static List<String> buildExportArgs(String userChannel) {
        List<String> args = new ArrayList<>();
        args.add("export");
        args.add(".");
        appendUserChannelArgs(args, userChannel);
        return args;
    }

    public static List<String> buildCreateArgs(ConanProjectConfig cfg, String userChannel, boolean skipTestPackage) {
        List<String> args = new ArrayList<>();
        args.add("create");
        args.add(".");
        appendUserChannelArgs(args, userChannel);
        if (cfg != null) {
            if (cfg.hostProfile() != null && !cfg.hostProfile().isBlank()) {
                args.add("-pr:h=" + cfg.hostProfile().trim());
            }
            if (cfg.buildProfile() != null && !cfg.buildProfile().isBlank()) {
                args.add("-pr:b=" + cfg.buildProfile().trim());
            }
            if (cfg.buildPolicy() != null && !cfg.buildPolicy().isBlank()) {
                args.add("--build=" + cfg.buildPolicy().trim());
            }
            if (cfg.toolchain() != null) {
                args.add("-c");
                args.add("tools.cmake.cmaketoolchain:generator=" + cfg.toolchain().cmakeGenerator().getCmakeName());
                args.add("-s");
                args.add("build_type=" + cfg.toolchain().buildType());
            }
        }
        if (skipTestPackage) {
            args.add("--test-folder=");
        }
        return args;
    }

    public static List<String> buildUploadArgs(
            String packageRef,
            String remoteName,
            boolean onlyRecipe,
            boolean forceUpload) {
        List<String> args = new ArrayList<>();
        args.add("upload");
        args.add(packageRef);
        args.add("-r=" + remoteName);
        args.add("--confirm");
        if (onlyRecipe) {
            args.add("--only-recipe");
        }
        if (forceUpload) {
            args.add("--force");
        }
        args.add("-cc");
        args.add("core:non_interactive=True");
        return args;
    }

    public static String fullReferenceWithUserChannel(String baseRef, String userChannel) {
        String ref = baseRef == null ? "" : baseRef.trim();
        if (ref.contains("@") || userChannel == null || userChannel.isBlank()) {
            return ref;
        }
        String uc = userChannel.trim();
        return uc.startsWith("@") ? ref + uc : ref + "@" + uc;
    }

    private static void appendUserChannelArgs(List<String> args, String userChannel) {
        if (userChannel == null || userChannel.isBlank()) {
            return;
        }
        String uc = userChannel.trim();
        if (uc.startsWith("@")) {
            uc = uc.substring(1);
        }
        int slash = uc.indexOf('/');
        if (slash > 0) {
            args.add("--user=" + uc.substring(0, slash).trim());
            String ch = uc.substring(slash + 1).trim();
            if (!ch.isEmpty()) {
                args.add("--channel=" + ch);
            }
        } else if (!uc.isEmpty()) {
            args.add("--user=" + uc);
        }
    }
}
