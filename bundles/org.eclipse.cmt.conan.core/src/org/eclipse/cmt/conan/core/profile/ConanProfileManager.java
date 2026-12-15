package org.eclipse.cmt.conan.core.profile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCliService;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceConstants;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;

/**
 * Manages global (~/.conan2/profiles) and project-local (.conan/profiles) Conan 2.x profiles.
 */
public class ConanProfileManager {

    public static final String PROJECT_PROFILES_DIR = ".conan/profiles";

    private final ConanCliService cliService;

    public ConanProfileManager(ConanCliService cliService) {
        this.cliService = cliService;
    }

    public Path getGlobalProfilesDir() {
        String conanHome = ConanPreferenceStore.getGlobalPreferences()
                .get(ConanPreferenceConstants.PREF_CONAN_HOME, "");
        Path home = !conanHome.isBlank()
                ? Path.of(conanHome)
                : Path.of(System.getProperty("user.home"), ".conan2");
        return home.resolve("profiles");
    }

    public Path getProjectProfilesDir(IProject project) {
        if (project == null || project.getLocation() == null) {
            return null;
        }
        return project.getLocation().toFile().toPath().resolve(PROJECT_PROFILES_DIR);
    }

    public List<ConanProfile> listGlobalProfiles() {
        return scanProfilesDir(getGlobalProfilesDir(), ConanProfile.Scope.GLOBAL);
    }

    public List<ConanProfile> listProjectProfiles(IProject project) {
        Path dir = getProjectProfilesDir(project);
        if (dir == null) {
            return List.of();
        }
        return scanProfilesDir(dir, ConanProfile.Scope.PROJECT);
    }

    public List<ConanProfile> listAllAvailableProfiles(IProject project) {
        List<ConanProfile> all = new ArrayList<>();
        if (project != null) {
            all.addAll(listProjectProfiles(project));
        }
        all.addAll(listGlobalProfiles());
        return all;
    }

    public ConanProfile saveGlobalProfile(String name, String content) throws IOException {
        Path dir = getGlobalProfilesDir();
        Files.createDirectories(dir);
        Path file = dir.resolve(sanitizeName(name));
        Files.writeString(file, content == null ? "" : content, StandardCharsets.UTF_8);
        return new ConanProfile(file.getFileName().toString(), ConanProfile.Scope.GLOBAL, file, content);
    }

    public ConanProfile saveProjectProfile(IProject project, String name, String content) throws IOException {
        Path dir = getProjectProfilesDir(project);
        if (dir == null) {
            throw new IOException("Project has no filesystem location");
        }
        Files.createDirectories(dir);
        Path file = dir.resolve(sanitizeName(name));
        Files.writeString(file, content == null ? "" : content, StandardCharsets.UTF_8);
        refreshProject(project);
        return new ConanProfile(file.getFileName().toString(), ConanProfile.Scope.PROJECT, file, content);
    }

    public void deleteProfile(IProject project, ConanProfile profile) throws IOException {
        if (profile != null && profile.getFilePath() != null) {
            Files.deleteIfExists(profile.getFilePath());
            if (profile.getScope() == ConanProfile.Scope.PROJECT && project != null) {
                refreshProject(project);
            }
        }
    }

    public ConanProfile detectDefaultProfile(IProject project, String profileName, IProgressMonitor monitor)
            throws IOException {
        String name = (profileName == null || profileName.isBlank()) ? "default" : profileName.trim();
        ConanCommandResult result = cliService.detectProfile(project, name, monitor);
        if (!result.isSuccess()) {
            throw new IOException("Conan profile detect failed: " + result.combinedOutput());
        }
        Path file = getGlobalProfilesDir().resolve(name);
        String content = Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
        return new ConanProfile(name, ConanProfile.Scope.GLOBAL, file, content);
    }

    public static String defaultProfileTemplate(String buildType) {
        String os = System.getProperty("os.name", "Linux").toLowerCase();
        String conanOs = os.contains("win") ? "Windows" : (os.contains("mac") ? "Macos" : "Linux");
        String arch = System.getProperty("os.arch", "x86_64").toLowerCase();
        String conanArch = (arch.contains("aarch64") || arch.contains("arm64")) ? "armv8" : "x86_64";
        String compiler = conanOs.equals("Windows") ? "msvc" : (conanOs.equals("Macos") ? "apple-clang" : "gcc");
        String compilerVersion = conanOs.equals("Windows") ? "194" : (conanOs.equals("Macos") ? "16" : "13");
        String cppstd = "gnu20";
        String bt = (buildType == null || buildType.isBlank()) ? "Release" : buildType;

        return """
                [settings]
                os=%s
                arch=%s
                build_type=%s
                compiler=%s
                compiler.version=%s
                compiler.cppstd=%s

                [options]
                # *:shared=False

                [conf]
                # tools.cmake.cmaketoolchain:generator=Ninja
                """.formatted(conanOs, conanArch, bt, compiler, compilerVersion, cppstd);
    }

    private List<ConanProfile> scanProfilesDir(Path dir, ConanProfile.Scope scope) {
        List<ConanProfile> profiles = new ArrayList<>();
        if (dir == null || !Files.isDirectory(dir)) {
            return profiles;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path p : stream) {
                if (Files.isRegularFile(p) && !p.getFileName().toString().startsWith(".")) {
                    String content = Files.readString(p, StandardCharsets.UTF_8);
                    profiles.add(new ConanProfile(p.getFileName().toString(), scope, p, content));
                }
            }
        } catch (IOException e) {
            ConanCorePlugin.logWarning("Error reading profiles from " + dir, e);
        }
        profiles.sort(Comparator.comparing(ConanProfile::getName));
        return profiles;
    }

    private String sanitizeName(String name) {
        if (name == null || name.isBlank()) {
            return "default";
        }
        return name.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private void refreshProject(IProject project) {
        try {
            project.refreshLocal(IResource.DEPTH_INFINITE, null);
        } catch (CoreException e) {
            ConanCorePlugin.logWarning("Failed to refresh project after saving profile", e);
        }
    }
}
