package org.eclipse.cmt.conan.core.updates;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCliService;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.json.ConanJson;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.model.ConanRecipeInfo;
import org.eclipse.cmt.conan.core.model.ConanRequirement;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.remote.ConanRemote;
import org.eclipse.cmt.conan.core.remote.ConanRemoteManager;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.SubMonitor;

/**
 * Checks configured Conan registries for newer package versions and upgrades project recipes in-place.
 */
public class ConanUpdateService {

    private final ConanCliService cliService;
    private final ConanRemoteManager remoteManager;

    public ConanUpdateService(ConanCliService cliService, ConanRemoteManager remoteManager) {
        this.cliService = cliService;
        this.remoteManager = remoteManager;
    }

    private record RecipeTarget(IFile recipeFile, ConanRecipeInfo recipeInfo) {
    }

    public List<ConanPackageUpdate> checkUpdates(ConanProjectModel model, IProgressMonitor monitor) {
        if (model == null || model.getProject() == null) {
            return List.of();
        }
        IProject project = model.getProject();
        List<RecipeTarget> targets = new ArrayList<>();
        if (model.getRecipeFile() != null && model.getRecipeInfo() != null) {
            targets.add(new RecipeTarget(model.getRecipeFile(), model.getRecipeInfo()));
        }
        IFile testPkgFile = ConanWorkspaceManager.findTestPackageRecipeFile(project);
        if (testPkgFile != null && !testPkgFile.equals(model.getRecipeFile())) {
            ConanRecipeInfo testPkgInfo = ConanWorkspaceManager.parseRecipeFile(testPkgFile);
            targets.add(new RecipeTarget(testPkgFile, testPkgInfo));
        }
        if (targets.isEmpty()) {
            return List.of();
        }

        List<String> remoteNames = remoteManager.getProjectRemotes(project).stream()
                .filter(ConanRemote::isEnabled)
                .map(ConanRemote::getName)
                .toList();

        int totalReqs = targets.stream()
                .mapToInt(t -> t.recipeInfo().requirements().size())
                .sum();
        SubMonitor sub = SubMonitor.convert(monitor, "Checking Conan package updates for " + project.getName(),
                Math.max(1, totalReqs));

        Map<String, List<String>> queryCache = new HashMap<>();
        List<ConanPackageUpdate> updates = new ArrayList<>();
        for (RecipeTarget target : targets) {
            if (sub.isCanceled()) {
                break;
            }
            updates.addAll(evaluateRecipeUpdates(
                    project,
                    target.recipeFile(),
                    target.recipeInfo(),
                    remoteNames,
                    (pkgName, remoteName) -> {
                        if (sub.isCanceled()) {
                            return List.of();
                        }
                        sub.subTask("Checking " + pkgName + " ("
                                + (target.recipeFile() != null ? target.recipeFile().getProjectRelativePath() : "")
                                + ") on " + remoteName + "...");
                        String cacheKey = pkgName + "@" + remoteName;
                        return queryCache.computeIfAbsent(
                                cacheKey,
                                k -> queryRemoteVersions(project, pkgName, remoteName, sub.newChild(0)));
                    },
                    () -> sub.worked(1),
                    sub::isCanceled));
        }
        return updates;
    }

    public static List<ConanPackageUpdate> evaluateRecipeUpdates(
            IProject project,
            IFile recipeFile,
            ConanRecipeInfo recipeInfo,
            List<String> remoteNames,
            BiFunction<String, String, List<String>> versionLookup) {
        return evaluateRecipeUpdates(project, recipeFile, recipeInfo, remoteNames, versionLookup, () -> {}, () -> false);
    }

    private static List<ConanPackageUpdate> evaluateRecipeUpdates(
            IProject project,
            IFile recipeFile,
            ConanRecipeInfo recipeInfo,
            List<String> remoteNames,
            BiFunction<String, String, List<String>> versionLookup,
            Runnable onRequirementDone,
            java.util.function.BooleanSupplier isCanceled) {
        if (recipeInfo == null || recipeInfo.requirements().isEmpty()) {
            return List.of();
        }
        List<ConanPackageUpdate> updates = new ArrayList<>();
        for (ConanRequirement req : recipeInfo.requirements()) {
            if (isCanceled.getAsBoolean()) {
                break;
            }
            ConanVersionRange range = ConanVersionRange.parse(req.version());
            if (!range.isValid()) {
                onRequirementDone.run();
                continue;
            }

            Set<String> allVersions = new LinkedHashSet<>();
            Map<String, String> versionToRemote = new HashMap<>();

            for (String remoteName : remoteNames) {
                if (isCanceled.getAsBoolean()) {
                    break;
                }
                List<String> remoteVersions = versionLookup.apply(req.name(), remoteName);
                for (String ver : remoteVersions) {
                    allVersions.add(ver);
                    versionToRemote.putIfAbsent(ver, remoteName);
                }
            }

            ConanVersionRange.EvaluationResult eval = range.evaluate(new ArrayList<>(allVersions), null);
            if (eval.hasAnyUpdate()) {
                List<String> sortedVersions = ConanVersionRange.sortVersionStringsDescending(new ArrayList<>(allVersions));
                String targetVersion = eval.latestOverall() != null ? eval.latestOverall() : eval.latestInRange();
                String bestRemote = versionToRemote.getOrDefault(targetVersion,
                        eval.latestInRange() != null ? versionToRemote.getOrDefault(eval.latestInRange(), "") : "");
                updates.add(new ConanPackageUpdate(
                        project,
                        recipeFile,
                        req,
                        req.version(),
                        targetVersion,
                        eval.latestInRange(),
                        sortedVersions,
                        bestRemote,
                        eval.overallChangeType(),
                        eval.indication()));
            }
            onRequirementDone.run();
        }
        return updates;
    }

    public List<String> queryRemoteVersions(
            IProject project,
            String packageName,
            String remoteName,
            IProgressMonitor monitor) {
        try {
            ConanCommandResult result = cliService.listRemotePackages(
                    project, packageName + "/*", remoteName, monitor);
            if (result.isSuccess() && !result.stdout().isBlank()) {
                return parseConan2ListVersions(result.stdout(), packageName);
            }
        } catch (IOException e) {
            ConanCorePlugin.logWarning("Failed to query remote '" + remoteName + "' for " + packageName, e);
        }
        return List.of();
    }

    /**
     * Parses Conan 2.x `conan list "pkg/*" -r=remote --format=json` output.
     */
    public static List<String> parseConan2ListVersions(String json, String packageName) {
        int start = json.indexOf('{');
        if (start < 0) {
            return List.of();
        }
        Set<String> versions = new LinkedHashSet<>();
        Map<String, Object> root = ConanJson.parseObject(json.substring(start));
        for (Object remoteVal : root.values()) {
            Map<String, Object> remoteObj = ConanJson.asObject(remoteVal);
            for (String refKey : remoteObj.keySet()) {
                if ("error".equals(refKey)) {
                    continue;
                }
                int slash = refKey.indexOf('/');
                if (slash > 0) {
                    String pkg = refKey.substring(0, slash);
                    if (packageName == null || packageName.isBlank() || pkg.equals(packageName)) {
                        String rest = refKey.substring(slash + 1);
                        int at = rest.indexOf('@');
                        if (at >= 0) {
                            rest = rest.substring(0, at);
                        }
                        int hash = rest.indexOf('#');
                        if (hash >= 0) {
                            rest = rest.substring(0, hash);
                        }
                        if (!rest.isBlank()) {
                            versions.add(rest.trim());
                        }
                    }
                }
            }
        }
        return new ArrayList<>(versions);
    }

    /**
     * Rewrites a recipe file in-place to upgrade a requirement to the target version.
     */
    public void applyUpgrade(IFile recipeFile, ConanRequirement requirement, String targetVersion, IProgressMonitor monitor)
            throws CoreException, IOException {
        if (recipeFile == null || !recipeFile.exists() || requirement == null || targetVersion == null || targetVersion.isBlank()) {
            return;
        }
        String original;
        try (InputStream in = recipeFile.getContents()) {
            original = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String updated = rewriteRecipeVersion(original, requirement, targetVersion);
        if (!updated.equals(original)) {
            byte[] bytes = updated.getBytes(StandardCharsets.UTF_8);
            recipeFile.setContents(new ByteArrayInputStream(bytes), true, true, monitor);
        }
    }

    public static String rewriteRecipeVersion(String recipeContent, ConanRequirement requirement, String targetVersion) {
        if (recipeContent == null || requirement == null || targetVersion == null) {
            return recipeContent;
        }
        String oldRef = requirement.fullReference();
        String newRef = requirement.withVersion(targetVersion).fullReference();
        String[] lines = recipeContent.split("\\R", -1);
        int idx = requirement.lineNumber() - 1;
        if (idx >= 0 && idx < lines.length && lines[idx].contains(oldRef)) {
            lines[idx] = lines[idx].replace(oldRef, newRef);
            return String.join(detectLineSeparator(recipeContent), lines);
        }
        return recipeContent.replace(oldRef, newRef);
    }

    private static String detectLineSeparator(String content) {
        return content.contains("\r\n") ? "\r\n" : "\n";
    }
}
