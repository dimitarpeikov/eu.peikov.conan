package org.eclipse.cmt.conan.core.model;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;

/**
 * Increments the patch component of a Conan recipe's {@code version} attribute in {@code conanfile.py}
 * while preserving formatting, quote style, comments, and line endings.
 */
public final class ConanRecipeVersionBumper {

    public record BumpResult(
            String previousVersion,
            String newVersion,
            String updatedContent) {
    }

    private static final Pattern PY_CLASS_VERSION = Pattern.compile(
            "^(\\s*version\\s*=\\s*)([\"'])([^\"']+)(\\2)(.*)$");
    private static final Pattern PY_SELF_VERSION = Pattern.compile(
            "^(\\s*self\\.version\\s*=\\s*)([\"'])([^\"']+)(\\2)(.*)$");
    private static final Pattern NUMERIC_VERSION = Pattern.compile(
            "^(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?(.*)$");
    private static final Pattern LINE_WITH_ENDING = Pattern.compile("([^\\r\\n]*)(\\r\\n|\\n|\\r|$)");

    private static final Map<Path, String> LAST_AUTO_BUMPED_CONTENT = new ConcurrentHashMap<>();

    private ConanRecipeVersionBumper() {
    }

    /**
     * Increments the patch number of a version string:
     * <ul>
     *   <li>{@code 0.1.0} &rarr; {@code 0.1.1}</li>
     *   <li>{@code 1.2} &rarr; {@code 1.2.1}</li>
     *   <li>{@code 1.2.3-rc.1} &rarr; {@code 1.2.4-rc.1}</li>
     *   <li>{@code 1.2.3+meta} &rarr; {@code 1.2.4+meta}</li>
     * </ul>
     * Non-numeric versions (such as {@code cci.20240101} or version ranges) return {@link Optional#empty()}.
     */
    public static Optional<String> incrementPatchVersion(String version) {
        if (version == null || version.isBlank()) {
            return Optional.empty();
        }
        String trimmed = version.trim();
        if (trimmed.startsWith("[") || trimmed.startsWith("cci.")) {
            return Optional.empty();
        }
        Matcher m = NUMERIC_VERSION.matcher(trimmed);
        if (!m.matches()) {
            return Optional.empty();
        }
        String suffix = m.group(4) != null ? m.group(4) : "";
        // Only allow empty suffix or valid SemVer pre-release/build suffix (starting with '-' or '+')
        if (!suffix.isEmpty() && !suffix.startsWith("-") && !suffix.startsWith("+")) {
            return Optional.empty();
        }
        try {
            int major = Integer.parseInt(m.group(1));
            int minor = m.group(2) != null ? Integer.parseInt(m.group(2)) : 0;
            int patch = m.group(3) != null ? Integer.parseInt(m.group(3)) : 0;
            if (major < 0 || minor < 0 || patch < 0) {
                return Optional.empty();
            }
            return Optional.of(major + "." + minor + "." + (patch + 1) + suffix);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /**
     * Produces updated {@code conanfile.py} content with its {@code version} patch number incremented.
     * Prefers class-level {@code version = "..."} and falls back to {@code self.version = "..."}.
     */
    public static Optional<BumpResult> bumpConanfilePyContent(String content) {
        if (content == null || content.isBlank()) {
            return Optional.empty();
        }
        Optional<BumpResult> classLevel = rewriteFirstMatch(content, PY_CLASS_VERSION);
        if (classLevel.isPresent()) {
            return classLevel;
        }
        return rewriteFirstMatch(content, PY_SELF_VERSION);
    }

    /**
     * Increments the patch version in {@code conanfile.py} on disk and records the bumped content
     * so Eclipse auto-build does not re-trigger on the self-generated write.
     */
    public static Optional<BumpResult> bumpFilePatchVersion(Path conanfilePyPath) throws IOException {
        if (conanfilePyPath == null || !Files.isRegularFile(conanfilePyPath)) {
            return Optional.empty();
        }
        String original = Files.readString(conanfilePyPath, StandardCharsets.UTF_8);
        Optional<BumpResult> bumped = bumpConanfilePyContent(original);
        if (bumped.isEmpty()) {
            return Optional.empty();
        }
        Path normalized = conanfilePyPath.toAbsolutePath().normalize();
        String updated = bumped.get().updatedContent();
        LAST_AUTO_BUMPED_CONTENT.put(normalized, updated);
        Files.writeString(normalized, updated, StandardCharsets.UTF_8);
        return bumped;
    }

    /**
     * Increments the patch version in {@code <project>/conanfile.py}, refreshes the Eclipse resource,
     * and logs the change to the Conan console.
     */
    public static Optional<BumpResult> bumpProjectPatchVersion(
            IProject project,
            String triggerLabel,
            IProgressMonitor monitor) {
        if (project == null || project.getLocation() == null) {
            return Optional.empty();
        }
        Path conanfilePy = project.getLocation().toFile().toPath().resolve("conanfile.py");
        if (!Files.isRegularFile(conanfilePy)) {
            return Optional.empty();
        }
        try {
            Optional<BumpResult> result = bumpFilePatchVersion(conanfilePy);
            if (result.isPresent()) {
                BumpResult r = result.get();
                IFile eclipseFile = project.getFile("conanfile.py");
                if (eclipseFile != null && eclipseFile.exists()) {
                    try {
                        eclipseFile.refreshLocal(IResource.DEPTH_ZERO, monitor);
                    } catch (CoreException ignored) {
                    }
                }
                ConanCorePlugin core = ConanCorePlugin.getDefault();
                if (core != null) {
                    String trigger = (triggerLabel != null && !triggerLabel.isBlank())
                            ? " (" + triggerLabel + ")"
                            : "";
                    core.fireOutput(
                            "[Conan Version] " + project.getName() + ": incremented patch version in conanfile.py: "
                                    + r.previousVersion() + " -> " + r.newVersion() + trigger,
                            false);
                }
            }
            return result;
        } catch (IOException e) {
            ConanCorePlugin.logWarning("Failed auto-incrementing patch version for " + project.getName(), e);
            return Optional.empty();
        }
    }

    /**
     * Returns {@code true} (and consumes the marker) if {@code conanfilePyPath}'s current content
     * exactly matches the content most recently written by {@link #bumpFilePatchVersion(Path)}.
     * Used by {@code ConanIncrementalBuilder} to prevent self-triggered auto-build loops.
     */
    public static boolean consumeIfMatchesLastAutoBump(Path conanfilePyPath) {
        if (conanfilePyPath == null) {
            return false;
        }
        Path normalized = conanfilePyPath.toAbsolutePath().normalize();
        String expected = LAST_AUTO_BUMPED_CONTENT.get(normalized);
        if (expected == null) {
            return false;
        }
        try {
            if (Files.isRegularFile(normalized)) {
                String current = Files.readString(normalized, StandardCharsets.UTF_8);
                if (expected.equals(current)) {
                    LAST_AUTO_BUMPED_CONTENT.remove(normalized, expected);
                    return true;
                }
            }
        } catch (IOException ignored) {
        }
        LAST_AUTO_BUMPED_CONTENT.remove(normalized, expected);
        return false;
    }

    /**
     * Rewrites {@code <name>/<oldVersion>} (with optional {@code @user/channel}) to use
     * {@code bump.newVersion()} when the version segment matches {@code bump.previousVersion()}.
     */
    public static String updatePackageReferenceVersion(String packageRef, BumpResult bump) {
        if (packageRef == null || packageRef.isBlank() || bump == null) {
            return packageRef;
        }
        int slash = packageRef.indexOf('/');
        if (slash <= 0) {
            return packageRef;
        }
        String name = packageRef.substring(0, slash);
        String rest = packageRef.substring(slash + 1);
        int at = rest.indexOf('@');
        String ver = at >= 0 ? rest.substring(0, at) : rest;
        String suffix = at >= 0 ? rest.substring(at) : "";
        if (ver.equals(bump.previousVersion())) {
            return name + "/" + bump.newVersion() + suffix;
        }
        return packageRef;
    }

    private static Optional<BumpResult> rewriteFirstMatch(String content, Pattern pattern) {
        StringBuilder out = new StringBuilder(content.length() + 8);
        Matcher lineMatcher = LINE_WITH_ENDING.matcher(content);
        String prevVer = null;
        String nextVer = null;
        int pos = 0;

        while (pos < content.length() && lineMatcher.find(pos)) {
            String line = lineMatcher.group(1);
            String eol = lineMatcher.group(2);
            pos = lineMatcher.end();

            if (prevVer == null) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    Matcher m = pattern.matcher(line);
                    if (m.matches()) {
                        String currentVer = m.group(3);
                        Optional<String> incremented = incrementPatchVersion(currentVer);
                        if (incremented.isPresent()) {
                            prevVer = currentVer;
                            nextVer = incremented.get();
                            out.append(m.group(1))
                                    .append(m.group(2))
                                    .append(nextVer)
                                    .append(m.group(4))
                                    .append(m.group(5))
                                    .append(eol);
                            continue;
                        }
                    }
                }
            }
            out.append(line).append(eol);
        }

        if (prevVer == null) {
            return Optional.empty();
        }
        return Optional.of(new BumpResult(prevVer, nextVer, out.toString()));
    }
}
