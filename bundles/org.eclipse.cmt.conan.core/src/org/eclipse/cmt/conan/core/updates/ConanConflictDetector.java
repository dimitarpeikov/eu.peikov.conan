package org.eclipse.cmt.conan.core.updates;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.model.ConanRecipeInfo;
import org.eclipse.cmt.conan.core.model.ConanRecipeParser;
import org.eclipse.cmt.conan.core.model.ConanRequirement;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceConstants;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.updates.ConanDependencyConflict.ConstraintSource;
import org.eclipse.cmt.conan.core.updates.ConanDependencyConflict.Kind;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;

/**
 * Statically detects transitive dependency version conflicts across workspace Conan projects
 * (and locally cached Conan recipes) using {@link ConanVersionRange} compatibility analysis.
 */
public final class ConanConflictDetector {

    /**
     * Eclipse-independent recipe node used for pure graph traversal and unit testing.
     */
    public record RecipeNode(
            IProject project,
            IFile recipeFile,
            String packageName,
            String packageVersion,
            ConanRecipeInfo recipeInfo,
            boolean fromLocalCache) {
    }

    /**
     * Represents a proposed requirement version change for pre-upgrade what-if impact analysis.
     */
    public record ProposedUpgrade(
            String projectOrPackageName,
            String dependencyPackageName,
            String newVersionSpec) {
    }

    /**
     * Result of simulating proposed upgrades across the full workspace dependency graph.
     */
    public record UpgradeImpact(
            List<ConanDependencyConflict> resultingConflicts,
            List<ConstraintSource> additionalImpactedConstraints) {

        public boolean hasConflicts() {
            return resultingConflicts != null && !resultingConflicts.isEmpty();
        }
    }

    private ConanConflictDetector() {
    }

    /**
     * Detects transitive version conflicts across all given Eclipse workspace Conan projects,
     * consulting {@code catalogService} for known available versions and local Conan cache recipes.
     */
    public static List<ConanDependencyConflict> detectWorkspaceConflicts(
            List<ConanProjectModel> models,
            ConanPackageCatalogService catalogService) {
        if (models == null || models.isEmpty()) {
            return List.of();
        }
        List<RecipeNode> workspaceNodes = new ArrayList<>();
        for (ConanProjectModel m : models) {
            if (m == null || m.getProject() == null || m.getRecipeInfo() == null) {
                continue;
            }
            ConanRecipeInfo info = m.getRecipeInfo();
            String pkgName = (info.packageName() != null && !info.packageName().isBlank())
                    ? info.packageName().trim()
                    : m.getProject().getName();
            String pkgVer = info.packageVersion() != null ? info.packageVersion().trim() : "";
            workspaceNodes.add(new RecipeNode(m.getProject(), m.getRecipeFile(), pkgName, pkgVer, info, false));
        }

        Function<String, List<String>> versionsLookup = pkg -> {
            if (catalogService == null || catalogService.getSnapshot() == null) {
                return List.of();
            }
            return catalogService.getSnapshot().getMergedVersionsForPackage(pkg);
        };

        Path conanHome = resolveConanHome();
        return detectConflicts(workspaceNodes, versionsLookup, conanHome);
    }

    /**
     * Detects workspace dependency conflicts while substituting {@code liveContent} for the
     * currently edited recipe {@code editedFile} (enabling instant conflict detection while typing
     * in the editor, before saving or building).
     */
    public static List<ConanDependencyConflict> detectWorkspaceConflictsWithLiveBuffer(
            IFile editedFile,
            String liveContent,
            List<ConanProjectModel> models,
            ConanPackageCatalogService catalogService) {
        if (editedFile == null || models == null || models.isEmpty()) {
            return List.of();
        }
        ConanRecipeInfo liveInfo = ConanRecipeParser.parse(editedFile.getName(), liveContent);
        List<RecipeNode> workspaceNodes = new ArrayList<>();
        boolean replacedEdited = false;

        for (ConanProjectModel m : models) {
            if (m == null || m.getProject() == null) {
                continue;
            }
            boolean isEdited = m.getRecipeFile() != null && m.getRecipeFile().equals(editedFile);
            ConanRecipeInfo info = isEdited ? liveInfo : m.getRecipeInfo();
            if (info == null) {
                continue;
            }
            if (isEdited) {
                replacedEdited = true;
            }
            String pkgName = (info.packageName() != null && !info.packageName().isBlank())
                    ? info.packageName().trim()
                    : m.getProject().getName();
            String pkgVer = info.packageVersion() != null ? info.packageVersion().trim() : "";
            workspaceNodes.add(new RecipeNode(
                    m.getProject(),
                    isEdited ? editedFile : m.getRecipeFile(),
                    pkgName,
                    pkgVer,
                    info,
                    false));
        }

        if (!replacedEdited && editedFile.getProject() != null && liveInfo != null) {
            String pkgName = (liveInfo.packageName() != null && !liveInfo.packageName().isBlank())
                    ? liveInfo.packageName().trim()
                    : editedFile.getProject().getName();
            String pkgVer = liveInfo.packageVersion() != null ? liveInfo.packageVersion().trim() : "";
            workspaceNodes.add(new RecipeNode(editedFile.getProject(), editedFile, pkgName, pkgVer, liveInfo, false));
        }

        Function<String, List<String>> versionsLookup = pkg -> {
            if (catalogService == null || catalogService.getSnapshot() == null) {
                return List.of();
            }
            return catalogService.getSnapshot().getMergedVersionsForPackage(pkg);
        };

        return detectConflicts(workspaceNodes, versionsLookup, resolveConanHome());
    }

    /**
     * Simulates applying {@code proposedUpgrades} across workspace models (without modifying any
     * files on disk) and reports all conflicts that would arise in the workspace dependency graph,
     * along with the other workspace recipe constraints that would need to be aligned.
     */
    public static UpgradeImpact simulateWorkspaceUpgrades(
            List<ConanProjectModel> models,
            List<ProposedUpgrade> proposedUpgrades,
            ConanPackageCatalogService catalogService) {
        if (models == null || models.isEmpty() || proposedUpgrades == null || proposedUpgrades.isEmpty()) {
            return new UpgradeImpact(List.of(), List.of());
        }
        List<RecipeNode> workspaceNodes = new ArrayList<>();
        for (ConanProjectModel m : models) {
            if (m == null || m.getProject() == null || m.getRecipeInfo() == null) {
                continue;
            }
            ConanRecipeInfo info = m.getRecipeInfo();
            String pkgName = (info.packageName() != null && !info.packageName().isBlank())
                    ? info.packageName().trim()
                    : m.getProject().getName();
            String pkgVer = info.packageVersion() != null ? info.packageVersion().trim() : "";
            workspaceNodes.add(new RecipeNode(m.getProject(), m.getRecipeFile(), pkgName, pkgVer, info, false));
        }
        Function<String, List<String>> versionsLookup = pkg -> {
            if (catalogService == null || catalogService.getSnapshot() == null) {
                return List.of();
            }
            return catalogService.getSnapshot().getMergedVersionsForPackage(pkg);
        };
        return simulateUpgrades(workspaceNodes, proposedUpgrades, versionsLookup, null);
    }

    /**
     * Pure in-memory what-if simulation of {@code proposedUpgrades} across {@code workspaceNodes}.
     */
    public static UpgradeImpact simulateUpgrades(
            List<RecipeNode> workspaceNodes,
            List<ProposedUpgrade> proposedUpgrades,
            Function<String, List<String>> availableVersionsLookup,
            Path conanHome) {
        if (workspaceNodes == null || workspaceNodes.isEmpty()
                || proposedUpgrades == null || proposedUpgrades.isEmpty()) {
            return new UpgradeImpact(List.of(), List.of());
        }

        // Index proposed upgrades by (project/package, dependencyName)
        Map<String, String> overrides = new LinkedHashMap<>();
        Set<String> upgradedDeps = new LinkedHashSet<>();
        for (ProposedUpgrade pu : proposedUpgrades) {
            if (pu == null || pu.projectOrPackageName() == null || pu.dependencyPackageName() == null
                    || pu.newVersionSpec() == null || pu.newVersionSpec().isBlank()) {
                continue;
            }
            overrides.put(
                    pu.projectOrPackageName().trim().toLowerCase() + "|" + pu.dependencyPackageName().trim().toLowerCase(),
                    pu.newVersionSpec().trim());
            upgradedDeps.add(pu.dependencyPackageName().trim().toLowerCase());
        }

        List<RecipeNode> simulatedNodes = new ArrayList<>(workspaceNodes.size());
        for (RecipeNode node : workspaceNodes) {
            String projName = node.project() != null ? node.project().getName() : node.packageName();
            List<ConanRequirement> updatedReqs = new ArrayList<>();
            boolean changed = false;
            if (node.recipeInfo() != null && node.recipeInfo().requirements() != null) {
                for (ConanRequirement req : node.recipeInfo().requirements()) {
                    String depLower = req.name().toLowerCase();
                    String newSpec = overrides.get(projName.toLowerCase() + "|" + depLower);
                    if (newSpec == null && node.packageName() != null) {
                        newSpec = overrides.get(node.packageName().toLowerCase() + "|" + depLower);
                    }
                    if (newSpec != null && !newSpec.equals(req.version())) {
                        updatedReqs.add(req.withVersion(newSpec));
                        changed = true;
                    } else {
                        updatedReqs.add(req);
                    }
                }
            }
            if (changed && node.recipeInfo() != null) {
                ConanRecipeInfo orig = node.recipeInfo();
                ConanRecipeInfo nextInfo = new ConanRecipeInfo(
                        orig.fileName(),
                        orig.packageName(),
                        orig.packageVersion(),
                        List.copyOf(updatedReqs),
                        orig.generators(),
                        orig.layout());
                simulatedNodes.add(new RecipeNode(
                        node.project(), node.recipeFile(), node.packageName(), node.packageVersion(), nextInfo, node.fromLocalCache()));
            } else {
                simulatedNodes.add(node);
            }
        }

        List<ConanDependencyConflict> allResulting = detectConflicts(simulatedNodes, availableVersionsLookup, conanHome);
        List<ConanDependencyConflict> relevant = allResulting.stream()
                .filter(c -> c.kind() == Kind.VERSION_CONFLICT && upgradedDeps.contains(c.packageName().toLowerCase()))
                .toList();

        // Collect all non-upgraded workspace constraints that would conflict with the proposed upgrades
        Map<String, ConstraintSource> impacted = new LinkedHashMap<>();
        for (ConanDependencyConflict conflict : relevant) {
            for (ConstraintSource src : conflict.constraints()) {
                if (src.fromLocalCache()) {
                    continue;
                }
                String overrideKey = src.ownerName().toLowerCase() + "|" + conflict.packageName().toLowerCase();
                if (overrides.containsKey(overrideKey)) {
                    continue;
                }
                if (conflict.suggestedVersionSpec() != null
                        && !conflict.suggestedVersionSpec().isBlank()
                        && !conflict.suggestedVersionSpec().equals(src.versionSpec())) {
                    impacted.putIfAbsent(overrideKey, src);
                }
            }
        }

        return new UpgradeImpact(relevant, new ArrayList<>(impacted.values()));
    }

    /**
     * Orders Eclipse {@link IProject}s in bottom-up topological dependency order (leaves first,
     * downstream consumers last) so {@code conan create} publishes upstream packages first.
     */
    public static List<IProject> computeTopologicalProjects(
            List<ConanProjectModel> allModels,
            Set<IProject> targetProjects) {
        if (targetProjects == null || targetProjects.isEmpty()) {
            return List.of();
        }
        List<RecipeNode> nodes = new ArrayList<>();
        if (allModels != null) {
            for (ConanProjectModel m : allModels) {
                if (m == null || m.getProject() == null || m.getRecipeInfo() == null) {
                    continue;
                }
                ConanRecipeInfo info = m.getRecipeInfo();
                String pkgName = (info.packageName() != null && !info.packageName().isBlank())
                        ? info.packageName().trim()
                        : m.getProject().getName();
                String pkgVer = info.packageVersion() != null ? info.packageVersion().trim() : "";
                nodes.add(new RecipeNode(m.getProject(), m.getRecipeFile(), pkgName, pkgVer, info, false));
            }
        }
        Map<String, IProject> byName = new LinkedHashMap<>();
        for (IProject p : targetProjects) {
            if (p != null) {
                byName.put(p.getName(), p);
            }
        }
        List<String> orderedNames = computeTopologicalCreateOrder(nodes, byName.keySet());
        List<IProject> result = new ArrayList<>(orderedNames.size());
        for (String name : orderedNames) {
            IProject p = byName.get(name);
            if (p != null) {
                result.add(p);
            }
        }
        return result;
    }

    /**
     * Orders {@code targetNames} in bottom-up topological dependency order (leaf libraries first,
     * downstream consumers last) so multi-layer {@code conan create} / build operations publish
     * upstream packages before their consumers.
     */
    public static List<String> computeTopologicalCreateOrder(
            List<RecipeNode> allWorkspaceNodes,
            Set<String> targetNames) {
        if (targetNames == null || targetNames.isEmpty()) {
            return List.of();
        }
        Map<String, RecipeNode> byLowerName = new LinkedHashMap<>();
        if (allWorkspaceNodes != null) {
            for (RecipeNode n : allWorkspaceNodes) {
                if (n.packageName() != null && !n.packageName().isBlank()) {
                    byLowerName.putIfAbsent(n.packageName().toLowerCase(), n);
                }
                if (n.project() != null) {
                    byLowerName.putIfAbsent(n.project().getName().toLowerCase(), n);
                }
            }
        }

        Map<String, String> canonicalTargetByLower = new LinkedHashMap<>();
        for (String t : targetNames) {
            if (t != null && !t.isBlank()) {
                canonicalTargetByLower.putIfAbsent(t.toLowerCase(), t);
            }
        }

        List<String> ordered = new ArrayList<>();
        Set<String> visited = new LinkedHashSet<>();
        Set<String> visiting = new LinkedHashSet<>();

        for (String lowerKey : canonicalTargetByLower.keySet()) {
            dfsTopological(lowerKey, byLowerName, canonicalTargetByLower, visited, visiting, ordered);
        }
        return ordered;
    }

    private static void dfsTopological(
            String lowerKey,
            Map<String, RecipeNode> byLowerName,
            Map<String, String> canonicalTargetByLower,
            Set<String> visited,
            Set<String> visiting,
            List<String> ordered) {
        if (visited.contains(lowerKey) || !visiting.add(lowerKey)) {
            return;
        }
        RecipeNode node = byLowerName.get(lowerKey);
        if (node != null && node.recipeInfo() != null && node.recipeInfo().requirements() != null) {
            for (ConanRequirement req : node.recipeInfo().requirements()) {
                if (req.kind() != ConanRequirement.Kind.REQUIRES) {
                    continue;
                }
                String depLower = req.name().toLowerCase();
                if (byLowerName.containsKey(depLower)) {
                    dfsTopological(depLower, byLowerName, canonicalTargetByLower, visited, visiting, ordered);
                }
            }
        }
        visiting.remove(lowerKey);
        visited.add(lowerKey);
        if (canonicalTargetByLower.containsKey(lowerKey)) {
            ordered.add(canonicalTargetByLower.get(lowerKey));
        }
    }

    /**
     * Detects dependency version conflicts (both direct/transitive workspace conflicts and
     * stale-local-cache conflicts) across {@code workspaceNodes}.
     */
    public static List<ConanDependencyConflict> detectConflicts(
            List<RecipeNode> workspaceNodes,
            Function<String, List<String>> availableVersionsLookup,
            Path conanHome) {
        if (workspaceNodes == null || workspaceNodes.isEmpty()) {
            return List.of();
        }

        Map<String, List<RecipeNode>> workspaceByPkg = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (RecipeNode node : workspaceNodes) {
            if (node.packageName() != null && !node.packageName().isBlank()) {
                workspaceByPkg.computeIfAbsent(node.packageName(), _ -> new ArrayList<>()).add(node);
            }
        }

        Map<String, Optional<RecipeNode>> cachedRecipeMemo = new LinkedHashMap<>();
        List<ConanDependencyConflict> conflicts = new ArrayList<>();

        for (RecipeNode root : workspaceNodes) {
            conflicts.addAll(detectConflictsForRoot(
                    root, workspaceByPkg, availableVersionsLookup, conanHome, cachedRecipeMemo));
        }
        return conflicts;
    }

    private static List<ConanDependencyConflict> detectConflictsForRoot(
            RecipeNode root,
            Map<String, List<RecipeNode>> workspaceByPkg,
            Function<String, List<String>> availableVersionsLookup,
            Path conanHome,
            Map<String, Optional<RecipeNode>> cachedRecipeMemo) {
        Map<String, List<ConstraintSource>> constraintsByPkg = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        // Track workspace dependencies traversed so we can also check whether their cached recipe is stale
        List<CachedCheckCandidate> workspaceDepsTraversed = new ArrayList<>();

        record QueueEntry(RecipeNode node, List<String> path) {
        }

        Deque<QueueEntry> queue = new ArrayDeque<>();
        Set<String> visitedNodes = new LinkedHashSet<>();
        String rootLabel = root.project() != null ? root.project().getName() : root.packageName();
        queue.add(new QueueEntry(root, List.of(rootLabel)));
        visitedNodes.add(root.packageName().toLowerCase() + "@" + root.packageVersion());

        while (!queue.isEmpty()) {
            QueueEntry current = queue.poll();
            RecipeNode node = current.node();
            if (node.recipeInfo() == null || node.recipeInfo().requirements() == null) {
                continue;
            }
            for (ConanRequirement req : node.recipeInfo().requirements()) {
                if (req.kind() != ConanRequirement.Kind.REQUIRES) {
                    continue;
                }
                String depName = req.name();
                String depSpec = req.version();
                if (depName == null || depName.isBlank() || depSpec == null || depSpec.isBlank()) {
                    continue;
                }
                ConanVersionRange depRange = ConanVersionRange.parse(depSpec);
                if (!depRange.isValid()) {
                    continue;
                }

                constraintsByPkg.computeIfAbsent(depName, _ -> new ArrayList<>())
                        .add(new ConstraintSource(
                                node.project(),
                                node.recipeFile(),
                                req,
                                node.project() != null ? node.project().getName() : node.packageName(),
                                node.packageVersion(),
                                depSpec,
                                node.fromLocalCache(),
                                current.path()));

                // 1. Follow matching open workspace project first
                RecipeNode matchedWs = findMatchingWorkspaceNode(workspaceByPkg.get(depName), depRange);
                if (matchedWs != null) {
                    String visitKey = matchedWs.packageName().toLowerCase() + "@" + matchedWs.packageVersion();
                    List<String> nextPath = appendPath(current.path(),
                            matchedWs.packageName() + (matchedWs.packageVersion().isBlank() ? "" : "/" + matchedWs.packageVersion()));
                    workspaceDepsTraversed.add(new CachedCheckCandidate(matchedWs, depRange, nextPath));
                    if (visitedNodes.add(visitKey)) {
                        queue.add(new QueueEntry(matchedWs, nextPath));
                    }
                    continue;
                }

                // 2. Otherwise follow locally cached recipe in <CONAN_HOME> if available
                if (conanHome != null) {
                    Optional<RecipeNode> cached = resolveCachedNode(
                            conanHome, depName, depRange, availableVersionsLookup, cachedRecipeMemo);
                    if (cached.isPresent()) {
                        RecipeNode cn = cached.get();
                        String visitKey = "cache:" + cn.packageName().toLowerCase() + "@" + cn.packageVersion();
                        if (visitedNodes.add(visitKey)) {
                            List<String> nextPath = appendPath(current.path(),
                                    cn.packageName() + (cn.packageVersion().isBlank() ? "" : "/" + cn.packageVersion()));
                            queue.add(new QueueEntry(cn, nextPath));
                        }
                    }
                }
            }
        }

        List<ConanDependencyConflict> found = new ArrayList<>();
        Set<String> conflictedPackages = new LinkedHashSet<>();

        for (Map.Entry<String, List<ConstraintSource>> entry : constraintsByPkg.entrySet()) {
            String pkgName = entry.getKey();
            List<ConstraintSource> sources = deduplicateSources(entry.getValue());
            if (sources.size() < 2) {
                continue;
            }
            List<ConanVersionRange> ranges = sources.stream()
                    .map(s -> ConanVersionRange.parse(s.versionSpec()))
                    .filter(ConanVersionRange::isValid)
                    .toList();
            if (ranges.size() < 2) {
                continue;
            }
            List<String> available = availableVersionsLookup != null
                    ? availableVersionsLookup.apply(pkgName)
                    : List.of();
            if (!areConstraintsCompatible(ranges, available)) {
                conflictedPackages.add(pkgName.toLowerCase());
                String suggested = suggestAlignedSpec(sources, available);
                String summary = buildConflictSummary(rootLabel, pkgName, sources, suggested);
                found.add(new ConanDependencyConflict(
                        root.project(),
                        rootLabel,
                        pkgName,
                        Kind.VERSION_CONFLICT,
                        sources,
                        suggested,
                        summary));
            }
        }

        // Check for CACHE_STALE_CONFLICT: workspace recipes are compatible, but cached package in ~/.conan2 is stale
        if (conanHome != null && !workspaceDepsTraversed.isEmpty()) {
            for (CachedCheckCandidate cand : workspaceDepsTraversed) {
                RecipeNode wsDep = cand.workspaceNode();
                Optional<RecipeNode> cachedOpt = resolveCachedNode(
                        conanHome, wsDep.packageName(), cand.parentRange(), availableVersionsLookup, cachedRecipeMemo);
                if (cachedOpt.isEmpty()) {
                    continue;
                }
                RecipeNode cachedDep = cachedOpt.get();
                if (cachedDep.recipeInfo() == null) {
                    continue;
                }
                for (ConanRequirement cachedReq : cachedDep.recipeInfo().requirements()) {
                    if (cachedReq.kind() != ConanRequirement.Kind.REQUIRES) {
                        continue;
                    }
                    String targetPkg = cachedReq.name();
                    if (conflictedPackages.contains(targetPkg.toLowerCase())) {
                        continue;
                    }
                    List<ConstraintSource> existingSources = constraintsByPkg.get(targetPkg);
                    if (existingSources == null || existingSources.isEmpty()) {
                        continue;
                    }
                    ConanVersionRange cachedRange = ConanVersionRange.parse(cachedReq.version());
                    if (!cachedRange.isValid()) {
                        continue;
                    }
                    List<ConanVersionRange> combinedRanges = new ArrayList<>();
                    List<ConstraintSource> combinedSources = new ArrayList<>();
                    for (ConstraintSource s : existingSources) {
                        // Compare root / non-wsDep constraints against the stale cached recipe constraint
                        if (!s.ownerName().equalsIgnoreCase(wsDep.packageName())) {
                            ConanVersionRange r = ConanVersionRange.parse(s.versionSpec());
                            if (r.isValid()) {
                                combinedRanges.add(r);
                                combinedSources.add(s);
                            }
                        }
                    }
                    if (combinedRanges.isEmpty()) {
                        continue;
                    }
                    combinedRanges.add(cachedRange);
                    combinedSources.add(new ConstraintSource(
                            wsDep.project(),
                            wsDep.recipeFile(),
                            null,
                            wsDep.packageName(),
                            cachedDep.packageVersion(),
                            cachedReq.version(),
                            true,
                            cand.path()));
                    List<String> available = availableVersionsLookup != null
                            ? availableVersionsLookup.apply(targetPkg)
                            : List.of();
                    if (!areConstraintsCompatible(combinedRanges, available)) {
                        conflictedPackages.add(targetPkg.toLowerCase());
                        String msg = "Cached " + wsDep.packageName()
                                + (cachedDep.packageVersion().isBlank() ? "" : "/" + cachedDep.packageVersion())
                                + " still requires " + targetPkg + "/" + cachedReq.version()
                                + " (run 'conan create' on '" + wsDep.packageName() + "' to refresh cache).";
                        found.add(new ConanDependencyConflict(
                                root.project(),
                                rootLabel,
                                targetPkg,
                                Kind.CACHE_STALE_CONFLICT,
                                List.copyOf(combinedSources),
                                "",
                                msg));
                    }
                }
            }
        }

        return found;
    }

    private record CachedCheckCandidate(RecipeNode workspaceNode, ConanVersionRange parentRange, List<String> path) {
    }

    /**
     * Checks whether all given {@link ConanVersionRange} constraints can be simultaneously satisfied:
     * <ul>
     *   <li>If concrete {@code availableVersions} are known, verifies that at least one available
     *       version matches every constraint.</li>
     *   <li>Always checks pairwise analytical compatibility (exact vs range, and disjoint bounds),
     *       so conflicts are caught immediately even offline before fetching registry catalogs.</li>
     * </ul>
     */
    public static boolean areConstraintsCompatible(
            List<ConanVersionRange> ranges,
            List<String> availableVersions) {
        if (ranges == null || ranges.size() < 2) {
            return true;
        }
        // 1. Pairwise analytical check (works even without availableVersions)
        for (int i = 0; i < ranges.size(); i++) {
            for (int j = i + 1; j < ranges.size(); j++) {
                if (!arePairwiseCompatible(ranges.get(i), ranges.get(j))) {
                    return false;
                }
            }
        }
        // 2. Concrete version intersection check when available versions are known
        if (availableVersions != null && !availableVersions.isEmpty()) {
            List<SemVer> parsedVersions = new ArrayList<>();
            for (String v : availableVersions) {
                SemVer sv = SemVer.parse(v);
                if (sv != null) {
                    parsedVersions.add(sv);
                }
            }
            if (!parsedVersions.isEmpty()) {
                for (SemVer candidate : parsedVersions) {
                    boolean allMatch = true;
                    for (ConanVersionRange r : ranges) {
                        if (!r.matches(candidate)) {
                            allMatch = false;
                            break;
                        }
                    }
                    if (allMatch) {
                        return true;
                    }
                }
                return false;
            }
        }
        return true;
    }

    public static boolean arePairwiseCompatible(ConanVersionRange a, ConanVersionRange b) {
        if (a == null || b == null || !a.isValid() || !b.isValid()) {
            return true;
        }
        if (a.getFormatKind() == ConanVersionRange.FormatKind.EXACT && a.getExactVersion() != null) {
            return b.matches(a.getExactVersion());
        }
        if (b.getFormatKind() == ConanVersionRange.FormatKind.EXACT && b.getExactVersion() != null) {
            return a.matches(b.getExactVersion());
        }
        // Both are ranges: check disjoint lower/upper bounds
        SemVer aLow = a.getLowerBound();
        SemVer aHigh = a.getUpperBound();
        SemVer bLow = b.getLowerBound();
        SemVer bHigh = b.getUpperBound();

        if (aHigh != null && bLow != null) {
            int cmp = aHigh.compareTo(bLow);
            if (cmp < 0 || (cmp == 0 && a.isUpperBoundExclusive())) {
                return false;
            }
        }
        if (bHigh != null && aLow != null) {
            int cmp = bHigh.compareTo(aLow);
            if (cmp < 0 || (cmp == 0 && b.isUpperBoundExclusive())) {
                return false;
            }
        }
        return true;
    }

    private static String suggestAlignedSpec(List<ConstraintSource> sources, List<String> availableVersions) {
        ConstraintSource best = null;
        SemVer bestAnchor = null;
        for (ConstraintSource s : sources) {
            ConanVersionRange r = ConanVersionRange.parse(s.versionSpec());
            if (!r.isValid()) {
                continue;
            }
            SemVer anchor = null;
            if (availableVersions != null && !availableVersions.isEmpty()) {
                for (SemVer sv : ConanVersionRange.sortVersionsDescending(availableVersions, false)) {
                    if (r.matches(sv)) {
                        anchor = sv;
                        break;
                    }
                }
            }
            if (anchor == null) {
                anchor = r.getExactVersion() != null ? r.getExactVersion() : r.getLowerBound();
            }
            if (best == null
                    || (anchor != null && (bestAnchor == null || anchor.compareTo(bestAnchor) > 0))
                    || (anchor != null && anchor.equals(bestAnchor) && r.isRange())) {
                best = s;
                bestAnchor = anchor;
            }
        }
        return best != null ? best.versionSpec() : "";
    }

    private static String buildConflictSummary(
            String rootLabel,
            String pkgName,
            List<ConstraintSource> sources,
            String suggestedSpec) {
        StringBuilder sb = new StringBuilder();
        sb.append(rootLabel).append(" has incompatible '").append(pkgName).append("' constraints: ");
        for (int i = 0; i < sources.size(); i++) {
            if (i > 0) {
                sb.append(" vs ");
            }
            sb.append(sources.get(i).displayConstraint());
        }
        if (suggestedSpec != null && !suggestedSpec.isBlank()) {
            sb.append(" (align to ").append(suggestedSpec).append(')');
        }
        return sb.toString();
    }

    private static RecipeNode findMatchingWorkspaceNode(List<RecipeNode> candidates, ConanVersionRange range) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        for (RecipeNode candidate : candidates) {
            if (candidate.packageVersion() == null || candidate.packageVersion().isBlank()) {
                return candidate;
            }
            SemVer sv = SemVer.parse(candidate.packageVersion());
            if (sv == null || range.matches(sv)) {
                return candidate;
            }
        }
        return null;
    }

    private static Optional<RecipeNode> resolveCachedNode(
            Path conanHome,
            String pkgName,
            ConanVersionRange range,
            Function<String, List<String>> availableVersionsLookup,
            Map<String, Optional<RecipeNode>> memo) {
        String key = pkgName.toLowerCase() + "@" + range.getRaw();
        return memo.computeIfAbsent(key, _ -> {
            // Select the highest matching SemVer (and latest revision) directly from <CONAN_HOME>/p/*/e/,
            // mirroring Conan 2's version-range resolution so older cached versions never trigger false conflicts.
            Optional<Path> recipePath = ConanPackageCatalogService.findBestMatchingCachedRecipeInConanHome(
                    conanHome, pkgName, range);
            if (recipePath.isEmpty()) {
                return Optional.empty();
            }
            try {
                String content = Files.readString(recipePath.get(), StandardCharsets.UTF_8);
                ConanRecipeInfo info = ConanRecipeParser.parsePython(content);
                String ver = info.packageVersion() != null ? info.packageVersion().trim() : "";
                if (!ver.isBlank()) {
                    SemVer sv = SemVer.parse(ver);
                    if (sv != null && !range.matches(sv)) {
                        return Optional.empty();
                    }
                }
                return Optional.of(new RecipeNode(null, null, pkgName, ver, info, true));
            } catch (IOException ignored) {
                return Optional.empty();
            }
        });
    }

    private static List<ConstraintSource> deduplicateSources(List<ConstraintSource> sources) {
        Map<String, ConstraintSource> seen = new LinkedHashMap<>();
        for (ConstraintSource s : sources) {
            String key = s.ownerName().toLowerCase() + "|" + s.versionSpec() + "|" + s.fromLocalCache();
            seen.putIfAbsent(key, s);
        }
        return new ArrayList<>(seen.values());
    }

    private static List<String> appendPath(List<String> path, String next) {
        List<String> copy = new ArrayList<>(path.size() + 1);
        copy.addAll(path);
        copy.add(next);
        return List.copyOf(copy);
    }

    private static Path resolveConanHome() {
        try {
            String pref = ConanPreferenceStore.getGlobalPreferences().get(ConanPreferenceConstants.PREF_CONAN_HOME, "");
            if (pref != null && !pref.isBlank()) {
                return Path.of(pref.trim());
            }
        } catch (Exception ignored) {
        }
        String env = System.getenv("CONAN_HOME");
        if (env != null && !env.isBlank()) {
            return Path.of(env.trim());
        }
        return Path.of(System.getProperty("user.home"), ".conan2");
    }
}
