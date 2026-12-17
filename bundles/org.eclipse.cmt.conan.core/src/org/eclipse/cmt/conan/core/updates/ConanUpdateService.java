package org.eclipse.cmt.conan.core.updates;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCliService;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.json.ConanJson;
import org.eclipse.cmt.conan.core.model.ConanDependencyNode;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.model.ConanRecipeInfo;
import org.eclipse.cmt.conan.core.model.ConanRequirement;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.remote.ConanRemote;
import org.eclipse.cmt.conan.core.remote.ConanRemoteManager;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService.CatalogSnapshot;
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
    private final ConanPackageCatalogService catalogService;
    private final Map<String, List<String>> cachedRemoteVersions = new ConcurrentHashMap<>();
    private volatile long lastForcedRefreshEpochMs = 0L;
    private volatile long lastRemoteQueryEpochMs = 0L;

    public ConanUpdateService(ConanCliService cliService, ConanRemoteManager remoteManager) {
        this(cliService, remoteManager, null);
    }

    public ConanUpdateService(
            ConanCliService cliService,
            ConanRemoteManager remoteManager,
            ConanPackageCatalogService catalogService) {
        this.cliService = cliService;
        this.remoteManager = remoteManager;
        this.catalogService = catalogService;
    }

    public void clearCache() {
        cachedRemoteVersions.clear();
        lastForcedRefreshEpochMs = 0L;
        lastRemoteQueryEpochMs = 0L;
    }

    /**
     * Returns {@code true} if registry version data has already been collected (either by
     * {@link ConanPackageCatalogService} or by an earlier update check).
     */
    public boolean hasCachedRegistryData() {
        if (!cachedRemoteVersions.isEmpty()) {
            return true;
        }
        if (catalogService != null) {
            CatalogSnapshot snap = catalogService.getSnapshot();
            return snap != null && snap.fetchedAtEpochMs() > 0L && !snap.packagesByRepository().isEmpty();
        }
        return false;
    }

    public long getLastCollectedEpochMs() {
        long catalogTs = (catalogService != null && catalogService.getSnapshot() != null)
                ? catalogService.getSnapshot().fetchedAtEpochMs()
                : 0L;
        return Math.max(catalogTs, lastRemoteQueryEpochMs);
    }

    private record RecipeTarget(IFile recipeFile, ConanRecipeInfo recipeInfo) {
    }

    public List<ConanPackageUpdate> checkUpdates(ConanProjectModel model, IProgressMonitor monitor) {
        if (model == null) {
            return List.of();
        }
        return checkUpdates(List.of(model), false, monitor);
    }

    public List<ConanPackageUpdate> checkUpdates(List<ConanProjectModel> models, IProgressMonitor monitor) {
        return checkUpdates(models, false, monitor);
    }

    /**
     * Checks all given workspace projects for dependency updates while reusing already-collected
     * registry data (from {@link ConanPackageCatalogService} and prior queries) unless
     * {@code forceRemoteRefresh} is {@code true}. Even on a forced refresh, each unique
     * {@code (package, remote)} is queried at most once across all projects and recipes.
     */
    public List<ConanPackageUpdate> checkUpdates(
            List<ConanProjectModel> models,
            boolean forceRemoteRefresh,
            IProgressMonitor monitor) {
        if (models == null || models.isEmpty()) {
            return List.of();
        }
        SubMonitor sub = SubMonitor.convert(monitor, "Checking Conan package updates", models.size() * 10);
        CatalogSnapshot catalogSnap = (!forceRemoteRefresh && catalogService != null)
                ? catalogService.getSnapshot()
                : null;
        boolean preferCatalog = catalogSnap != null
                && catalogSnap.fetchedAtEpochMs() > 0L
                && catalogSnap.fetchedAtEpochMs() >= lastForcedRefreshEpochMs;

        Map<String, List<String>> runQueryCache = new HashMap<>();
        List<ConanPackageUpdate> allUpdates = new ArrayList<>();
        boolean queriedAnyRemote = false;

        for (ConanProjectModel model : models) {
            if (sub.isCanceled()) {
                break;
            }
            if (checkProjectUpdates(
                    model,
                    forceRemoteRefresh,
                    preferCatalog ? catalogSnap : null,
                    runQueryCache,
                    allUpdates,
                    sub.split(10))) {
                queriedAnyRemote = true;
            }
        }

        if (!runQueryCache.isEmpty()) {
            cachedRemoteVersions.putAll(runQueryCache);
        }
        if (queriedAnyRemote) {
            long now = System.currentTimeMillis();
            lastRemoteQueryEpochMs = now;
            if (forceRemoteRefresh) {
                lastForcedRefreshEpochMs = now;
            }
        }
        return allUpdates;
    }

    /**
     * Statically detects direct and transitive dependency version conflicts across the given
     * workspace Conan projects (and locally cached Conan recipes).
     */
    public List<ConanDependencyConflict> detectConflicts(List<ConanProjectModel> models) {
        return ConanConflictDetector.detectWorkspaceConflicts(models, catalogService);
    }

    private boolean checkProjectUpdates(
            ConanProjectModel model,
            boolean forceRemoteRefresh,
            CatalogSnapshot catalogSnap,
            Map<String, List<String>> runQueryCache,
            List<ConanPackageUpdate> outUpdates,
            IProgressMonitor monitor) {
        if (model == null || model.getProject() == null) {
            return false;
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
            return false;
        }

        List<ConanRemote> enabledRemotes = remoteManager.getProjectRemotes(project).stream()
                .filter(ConanRemote::isEnabled)
                .toList();
        List<String> remoteNames = enabledRemotes.stream()
                .map(ConanRemote::getName)
                .toList();
        Map<String, ConanRemote> remotesByName = new HashMap<>();
        for (ConanRemote remote : enabledRemotes) {
            remotesByName.putIfAbsent(remote.getName(), remote);
        }
        ConanProjectConfig projectCfg = ConanPreferenceStore.loadProjectConfig(project);
        String targetId = projectCfg.buildTargetId() != null ? projectCfg.buildTargetId() : "";

        int totalReqs = targets.stream()
                .mapToInt(t -> t.recipeInfo().requirements().size())
                .sum();
        SubMonitor sub = SubMonitor.convert(monitor, "Checking Conan package updates for " + project.getName(),
                Math.max(1, totalReqs));

        CatalogSnapshot localCacheSnap = catalogService != null ? catalogService.getSnapshot() : null;
        Function<ConanRequirement, String> installedLookup = req ->
                resolveInstalledVersion(model, req, localCacheSnap);

        boolean[] queriedRemote = { false };
        for (RecipeTarget target : targets) {
            if (sub.isCanceled()) {
                break;
            }
            outUpdates.addAll(evaluateRecipeUpdates(
                    project,
                    target.recipeFile(),
                    target.recipeInfo(),
                    remoteNames,
                    (pkgName, remoteName) -> {
                        if (sub.isCanceled()) {
                            return List.of();
                        }
                        String cacheKey = buildQueryCacheKey(pkgName, remotesByName.get(remoteName), remoteName, targetId);
                        List<String> inRun = runQueryCache.get(cacheKey);
                        if (inRun != null) {
                            return inRun;
                        }
                        if (!forceRemoteRefresh) {
                            // 1. Reuse already-collected ConanPackageCatalogService snapshot when available
                            Optional<List<String>> fromCatalog = lookupInCatalogSnapshot(catalogSnap, pkgName, remoteName);
                            if (fromCatalog.isPresent()) {
                                return fromCatalog.get();
                            }
                            // 2. Reuse results cached from a previous update check
                            List<String> fromPrev = cachedRemoteVersions.get(cacheKey);
                            if (fromPrev != null) {
                                return fromPrev;
                            }
                        }
                        sub.subTask("Checking " + pkgName + " ("
                                + (target.recipeFile() != null ? target.recipeFile().getProjectRelativePath() : "")
                                + ") on " + remoteName + "...");
                        List<String> fetched = queryRemoteVersions(project, pkgName, remoteName, sub.newChild(0));
                        runQueryCache.put(cacheKey, fetched);
                        queriedRemote[0] = true;
                        return fetched;
                    },
                    installedLookup,
                    () -> sub.worked(1),
                    sub::isCanceled));
        }
        return queriedRemote[0];
    }

    private static String resolveInstalledVersion(
            ConanProjectModel model,
            ConanRequirement req,
            CatalogSnapshot catalogSnap) {
        if (req == null) {
            return null;
        }
        ConanVersionRange range = ConanVersionRange.parse(req.version());
        if (range.getFormatKind() == ConanVersionRange.FormatKind.EXACT) {
            return req.version();
        }
        // 1. Prefer version resolved in the project's Conan CLI dependency graph (when available)
        if (model != null && model.isGraphResolvedFromCli() && model.getDependencyRoot() != null) {
            String fromGraph = findResolvedVersionInGraph(model.getDependencyRoot(), req.name(), range);
            if (fromGraph != null) {
                return fromGraph;
            }
        }
        // 2. Otherwise use the highest matching version already installed in the local Conan cache
        if (catalogSnap != null) {
            Optional<List<String>> localVersions = lookupInCatalogSnapshot(
                    catalogSnap, req.name(), ConanPackageCatalogService.LOCAL_CACHE_REPO);
            if (localVersions.isPresent() && !localVersions.get().isEmpty()) {
                return ConanPackageCatalogService.resolveInstalledVersionForRequirement(req, localVersions.get());
            }
        }
        return null;
    }

    private static String findResolvedVersionInGraph(
            ConanDependencyNode node,
            String packageName,
            ConanVersionRange range) {
        if (node == null) {
            return null;
        }
        if (packageName.equalsIgnoreCase(node.getName())
                && node.getVersion() != null && !node.getVersion().isBlank()) {
            SemVer sv = SemVer.parse(node.getVersion());
            if (sv != null && range.matches(sv)) {
                return node.getVersion();
            }
        }
        for (ConanDependencyNode child : node.getChildren()) {
            String found = findResolvedVersionInGraph(child, packageName, range);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /**
     * Looks up cached versions for {@code (packageName, remoteName)} in a collected
     * {@link CatalogSnapshot}. Returns {@link Optional#empty()} if the remote has not been
     * collected yet, or {@code Optional.of(List.of())} if the remote was collected and does
     * not contain {@code packageName}.
     */
    public static Optional<List<String>> lookupInCatalogSnapshot(
            CatalogSnapshot snapshot,
            String packageName,
            String remoteName) {
        if (snapshot == null
                || snapshot.fetchedAtEpochMs() <= 0L
                || packageName == null || packageName.isBlank()
                || remoteName == null || remoteName.isBlank()
                || snapshot.packagesByRepository() == null) {
            return Optional.empty();
        }
        Map<String, List<String>> repoPkgs = snapshot.packagesByRepository().get(remoteName);
        if (repoPkgs == null) {
            for (Map.Entry<String, Map<String, List<String>>> entry : snapshot.packagesByRepository().entrySet()) {
                if (remoteName.equalsIgnoreCase(entry.getKey())) {
                    repoPkgs = entry.getValue();
                    break;
                }
            }
        }
        if (repoPkgs == null) {
            return Optional.empty();
        }
        List<String> direct = repoPkgs.get(packageName);
        if (direct != null) {
            return Optional.of(direct);
        }
        for (Map.Entry<String, List<String>> entry : repoPkgs.entrySet()) {
            if (packageName.equalsIgnoreCase(entry.getKey())) {
                return Optional.of(entry.getValue() != null ? entry.getValue() : List.of());
            }
        }
        return Optional.of(List.of());
    }

    /**
     * Builds a catalog-first version lookup that serves versions from {@code catalogSnap} or
     * {@code persistentCache} without invoking {@code rawLookup} unless {@code forceRemoteRefresh}
     * is {@code true} or data has not yet been collected.
     */
    public static BiFunction<String, String, List<String>> buildCachedVersionLookup(
            CatalogSnapshot catalogSnap,
            Map<String, List<String>> persistentCache,
            boolean forceRemoteRefresh,
            BiFunction<String, String, List<String>> rawLookup) {
        Map<String, List<String>> runCache = new HashMap<>();
        return (pkgName, remoteName) -> {
            String key = buildQueryCacheKey(pkgName, null, remoteName, "");
            List<String> inRun = runCache.get(key);
            if (inRun != null) {
                return inRun;
            }
            if (!forceRemoteRefresh) {
                Optional<List<String>> fromCatalog = lookupInCatalogSnapshot(catalogSnap, pkgName, remoteName);
                if (fromCatalog.isPresent()) {
                    return fromCatalog.get();
                }
                if (persistentCache != null) {
                    List<String> fromPrev = persistentCache.get(key);
                    if (fromPrev != null) {
                        return fromPrev;
                    }
                }
            }
            List<String> fetched = rawLookup.apply(pkgName, remoteName);
            List<String> safe = fetched != null ? List.copyOf(fetched) : List.of();
            runCache.put(key, safe);
            if (persistentCache != null) {
                persistentCache.put(key, safe);
            }
            return safe;
        };
    }

    static String buildQueryCacheKey(String packageName, ConanRemote remote, String fallbackRemoteName, String buildTargetId) {
        String pkg = packageName != null ? packageName.trim().toLowerCase() : "";
        String rName = remote != null && remote.getName() != null
                ? remote.getName().trim()
                : (fallbackRemoteName != null ? fallbackRemoteName.trim() : "");
        String rUrl = remote != null && remote.getUrl() != null ? remote.getUrl().trim() : "";
        String target = buildTargetId != null ? buildTargetId.trim() : "";
        return pkg + "@" + rName + "|" + rUrl + "|" + target;
    }

    /**
     * Wraps a {@code (packageName, remoteName)} version lookup with a shared in-memory cache so
     * repeated queries across multiple projects/recipes execute at most once per refresh.
     */
    public static BiFunction<String, String, List<String>> memoizeVersionLookup(
            BiFunction<String, String, List<String>> rawLookup) {
        Map<String, List<String>> cache = new HashMap<>();
        return (pkgName, remoteName) -> {
            String key = buildQueryCacheKey(pkgName, null, remoteName, "");
            return cache.computeIfAbsent(key, _ -> rawLookup.apply(pkgName, remoteName));
        };
    }

    public static List<ConanPackageUpdate> evaluateRecipeUpdates(
            IProject project,
            IFile recipeFile,
            ConanRecipeInfo recipeInfo,
            List<String> remoteNames,
            BiFunction<String, String, List<String>> versionLookup) {
        return evaluateRecipeUpdates(
                project, recipeFile, recipeInfo, remoteNames, versionLookup, _ -> null, () -> {}, () -> false);
    }

    public static List<ConanPackageUpdate> evaluateRecipeUpdates(
            IProject project,
            IFile recipeFile,
            ConanRecipeInfo recipeInfo,
            List<String> remoteNames,
            BiFunction<String, String, List<String>> versionLookup,
            Function<ConanRequirement, String> installedVersionLookup) {
        return evaluateRecipeUpdates(
                project, recipeFile, recipeInfo, remoteNames, versionLookup,
                installedVersionLookup != null ? installedVersionLookup : _ -> null,
                () -> {}, () -> false);
    }

    private static List<ConanPackageUpdate> evaluateRecipeUpdates(
            IProject project,
            IFile recipeFile,
            ConanRecipeInfo recipeInfo,
            List<String> remoteNames,
            BiFunction<String, String, List<String>> versionLookup,
            Function<ConanRequirement, String> installedVersionLookup,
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

            String installedVersion = installedVersionLookup != null ? installedVersionLookup.apply(req) : null;
            ConanVersionRange.EvaluationResult eval = range.evaluate(new ArrayList<>(allVersions), installedVersion);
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
