package org.eclipse.cmt.conan.core.updates;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCliService;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.json.ConanJson;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.model.ConanRecipeInfo;
import org.eclipse.cmt.conan.core.model.ConanRequirement;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceConstants;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.remote.ConanRemote;
import org.eclipse.cmt.conan.core.remote.ConanRemoteManager;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.SubMonitor;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;

/**
 * Collects, caches, and periodically refreshes the catalog of Conan packages and available
 * versions across all configured remote repositories and the local Conan cache.
 * <p>
 * Supports manual refresh (button) and scheduled automatic refresh (default once every 24 hours,
 * configurable in Preferences &gt; Conan C++).
 */
public class ConanPackageCatalogService {

    public static final String LOCAL_CACHE_REPO = "Local Cache";

    public interface ICatalogListener {
        void onCatalogUpdated(CatalogSnapshot snapshot);

        default void onPackageMetadataUpdated(String packageName, PackageMetadata metadata) {
        }
    }

    public record PackageMetadata(
            String description,
            String license,
            String homepage,
            String url,
            String packageType,
            List<String> topics) {

        public static PackageMetadata empty() {
            return new PackageMetadata("", "", "", "", "", List.of());
        }

        public boolean isEmpty() {
            return (description == null || description.isBlank())
                    && (license == null || license.isBlank())
                    && (homepage == null || homepage.isBlank())
                    && (url == null || url.isBlank())
                    && (packageType == null || packageType.isBlank())
                    && (topics == null || topics.isEmpty());
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("description", description != null ? description : "");
            map.put("license", license != null ? license : "");
            map.put("homepage", homepage != null ? homepage : "");
            map.put("url", url != null ? url : "");
            map.put("packageType", packageType != null ? packageType : "");
            map.put("topics", topics != null ? topics : List.of());
            return map;
        }

        public static PackageMetadata fromMap(Map<String, Object> map) {
            if (map == null || map.isEmpty()) {
                return empty();
            }
            List<String> topics = new ArrayList<>();
            for (Object t : ConanJson.asArray(map.get("topics"))) {
                String s = ConanJson.asString(t, "").trim();
                if (!s.isEmpty()) {
                    topics.add(s);
                }
            }
            return new PackageMetadata(
                    ConanJson.asString(map.get("description"), "").trim(),
                    ConanJson.asString(map.get("license"), "").trim(),
                    ConanJson.asString(map.get("homepage"), "").trim(),
                    ConanJson.asString(map.get("url"), "").trim(),
                    ConanJson.asString(map.get("packageType"), "").trim(),
                    topics);
        }
    }

    public record CatalogSnapshot(
            long fetchedAtEpochMs,
            Map<String, Map<String, List<String>>> packagesByRepository,
            Map<String, PackageMetadata> metadataByPackage) {

        public CatalogSnapshot(long fetchedAtEpochMs, Map<String, Map<String, List<String>>> packagesByRepository) {
            this(fetchedAtEpochMs, packagesByRepository, Map.of());
        }

        public static CatalogSnapshot empty() {
            return new CatalogSnapshot(0L, Map.of(), Map.of());
        }

        public PackageMetadata getMetadata(String packageName) {
            if (packageName == null || packageName.isBlank() || metadataByPackage == null) {
                return PackageMetadata.empty();
            }
            PackageMetadata direct = metadataByPackage.get(packageName);
            if (direct != null) {
                return direct;
            }
            for (Map.Entry<String, PackageMetadata> e : metadataByPackage.entrySet()) {
                if (e.getKey().equalsIgnoreCase(packageName)) {
                    return e.getValue();
                }
            }
            return PackageMetadata.empty();
        }

        /**
         * Returns a map of {@code packageName -> (repositoryName -> sortedVersions)} across all repositories.
         */
        public Map<String, Map<String, List<String>>> packagesByName() {
            Map<String, Map<String, List<String>>> byPkg = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (Map.Entry<String, Map<String, List<String>>> repoEntry : packagesByRepository.entrySet()) {
                String repo = repoEntry.getKey();
                for (Map.Entry<String, List<String>> pkgEntry : repoEntry.getValue().entrySet()) {
                    byPkg.computeIfAbsent(pkgEntry.getKey(), _ -> new LinkedHashMap<>())
                            .put(repo, pkgEntry.getValue());
                }
            }
            return byPkg;
        }

        public List<String> getMergedVersionsForPackage(String packageName) {
            if (packageName == null || packageName.isBlank()) {
                return List.of();
            }
            Set<String> merged = new LinkedHashSet<>();
            for (Map<String, List<String>> repoPkgs : packagesByRepository.values()) {
                List<String> versions = repoPkgs.get(packageName);
                if (versions != null) {
                    merged.addAll(versions);
                }
            }
            return ConanVersionRange.sortVersionStringsDescending(new ArrayList<>(merged));
        }

        public Set<String> getAllPackageNames() {
            Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (Map<String, List<String>> repoPkgs : packagesByRepository.values()) {
                names.addAll(repoPkgs.keySet());
            }
            return names;
        }
    }

    public record ProjectRequirementUsage(
            IProject project,
            IFile recipeFile,
            ConanRequirement requirement,
            String installedVersion) {
    }

    public record PackageWorkspaceStatus(
            ConanVersionRange.UpdateIndication indication,
            String latestInRange,
            String latestOverall,
            List<ProjectRequirementUsage> usages,
            List<ConanVersionRange.VersionProposal> proposals) {

        public boolean isUsedInWorkspace() {
            return usages != null && !usages.isEmpty();
        }
    }

    private final ConanCliService cliService;
    private final ConanRemoteManager remoteManager;
    private final ConanWorkspaceManager workspaceManager;
    private final Path cacheFile;

    private final List<ICatalogListener> listeners = new CopyOnWriteArrayList<>();
    private final Map<String, Long> recentOnDemandLookups = new ConcurrentHashMap<>();
    private volatile CatalogSnapshot snapshot = CatalogSnapshot.empty();
    private volatile Job scheduledRefreshJob;

    private static final long ON_DEMAND_COOLDOWN_MS = 60_000L;

    public ConanPackageCatalogService(
            ConanCliService cliService,
            ConanRemoteManager remoteManager,
            ConanWorkspaceManager workspaceManager,
            Path stateDir) {
        this.cliService = cliService;
        this.remoteManager = remoteManager;
        this.workspaceManager = workspaceManager;
        this.cacheFile = stateDir != null ? stateDir.resolve("package-catalog.json") : null;
        loadPersistedSnapshot();
    }

    public CatalogSnapshot getSnapshot() {
        return snapshot;
    }

    public void addListener(ICatalogListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public void removeListener(ICatalogListener listener) {
        listeners.remove(listener);
    }

    public boolean isAutoRefreshEnabled() {
        return ConanPreferenceStore.getGlobalPreferences()
                .getBoolean(ConanPreferenceConstants.PREF_CATALOG_AUTO_REFRESH_ENABLED, true);
    }

    public int getRefreshPeriodHours() {
        int hours = ConanPreferenceStore.getGlobalPreferences()
                .getInt(ConanPreferenceConstants.PREF_CATALOG_REFRESH_PERIOD_HOURS,
                        ConanPreferenceConstants.DEFAULT_CATALOG_REFRESH_PERIOD_HOURS);
        return Math.max(1, hours);
    }

    public long getLastRefreshEpochMs() {
        long fromSnapshot = snapshot.fetchedAtEpochMs();
        if (fromSnapshot > 0L) {
            return fromSnapshot;
        }
        return ConanPreferenceStore.getGlobalPreferences()
                .getLong(ConanPreferenceConstants.PREF_CATALOG_LAST_REFRESH_MS, 0L);
    }

    /**
     * Schedules (or reschedules) the background periodic repository refresh job according to
     * global preferences (default once every 24 hours).
     */
    public synchronized void reschedulePeriodicRefresh() {
        if (scheduledRefreshJob != null) {
            scheduledRefreshJob.cancel();
            scheduledRefreshJob = null;
        }
        if (!isAutoRefreshEnabled()) {
            return;
        }
        long periodMs = getRefreshPeriodHours() * 3_600_000L;
        long delayMs = computeNextRefreshDelayMs(System.currentTimeMillis(), getLastRefreshEpochMs(), periodMs, 8_000L);

        Job job = new Job("Scheduled Conan Package Catalog Refresh") {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    if (isAutoRefreshEnabled() && !monitor.isCanceled()) {
                        refreshAll(monitor);
                    }
                } catch (Exception e) {
                    ConanCorePlugin.logWarning("Scheduled Conan catalog refresh failed", e);
                } finally {
                    if (isAutoRefreshEnabled() && !monitor.isCanceled()) {
                        long nextPeriodMs = getRefreshPeriodHours() * 3_600_000L;
                        schedule(nextPeriodMs);
                    }
                }
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.setPriority(Job.LONG);
        this.scheduledRefreshJob = job;
        job.schedule(delayMs);
    }

    public synchronized void dispose() {
        if (scheduledRefreshJob != null) {
            scheduledRefreshJob.cancel();
            scheduledRefreshJob = null;
        }
        listeners.clear();
    }

    public static long computeNextRefreshDelayMs(
            long nowEpochMs,
            long lastRefreshEpochMs,
            long periodMs,
            long minStartupDelayMs) {
        if (periodMs <= 0L) {
            return Math.max(1000L, minStartupDelayMs);
        }
        if (lastRefreshEpochMs <= 0L) {
            return Math.max(1000L, minStartupDelayMs);
        }
        long elapsed = nowEpochMs - lastRefreshEpochMs;
        if (elapsed >= periodMs) {
            return Math.max(1000L, minStartupDelayMs);
        }
        return Math.max(minStartupDelayMs, periodMs - elapsed);
    }

    /**
     * Refreshes the full catalog from local Conan cache and all enabled configured remotes.
     */
    public CatalogSnapshot refreshAll(IProgressMonitor monitor) {
        List<ConanRemote> remotes = collectEnabledRemotes();
        Set<String> workspacePackages = collectWorkspacePackageNames();

        SubMonitor sub = SubMonitor.convert(monitor, "Refreshing Conan package catalog", Math.max(1, remotes.size() + 1));
        Map<String, Map<String, List<String>>> byRepo = new LinkedHashMap<>();

        // 1. Local Conan cache
        sub.subTask("Listing packages in Local Conan Cache...");
        try {
            ConanCommandResult localRes = cliService.listRemotePackagesQuiet(null, "*/*", "", sub.split(1));
            if (localRes.isSuccess() && !localRes.stdout().isBlank()) {
                Map<String, Map<String, List<String>>> parsed = parseConan2CatalogJson(localRes.stdout(), LOCAL_CACHE_REPO);
                Map<String, List<String>> localPkgs = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                for (Map<String, List<String>> entry : parsed.values()) {
                    mergePackages(localPkgs, entry);
                }
                if (!localPkgs.isEmpty()) {
                    byRepo.put(LOCAL_CACHE_REPO, localPkgs);
                }
                ConanCorePlugin core = ConanCorePlugin.getDefault();
                if (core != null) {
                    core.fireOutput("[Catalog] " + LOCAL_CACHE_REPO + ": " + localPkgs.size() + " package(s)", false);
                }
            }
        } catch (Exception e) {
            ConanCorePlugin.logWarning("Failed listing local Conan cache packages", e);
        }

        // 2. Complete package list from every enabled remote (including conancenter)
        for (ConanRemote remote : remotes) {
            if (sub.isCanceled()) {
                break;
            }
            sub.subTask("Querying complete package list from '" + remote.getName() + "'...");
            Map<String, List<String>> repoPkgs = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            boolean queriedAll = false;

            try {
                ConanCommandResult res = cliService.listRemotePackagesQuiet(null, "*/*", remote.getName(), sub.split(1));
                if (res.isSuccess() && !res.stdout().isBlank()) {
                    Map<String, Map<String, List<String>>> parsed = parseConan2CatalogJson(res.stdout(), remote.getName());
                    for (Map<String, List<String>> m : parsed.values()) {
                        mergePackages(repoPkgs, m);
                    }
                    queriedAll = true;
                }
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Failed listing all packages on remote '" + remote.getName() + "'", e);
            }

            // Fallback only if wildcard listing is disabled or failed on a restricted remote
            if (!queriedAll) {
                Set<String> targets = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                targets.addAll(workspacePackages);
                Map<String, List<String>> localPkgs = byRepo.get(LOCAL_CACHE_REPO);
                if (localPkgs != null) {
                    targets.addAll(localPkgs.keySet());
                }
                if (targets.isEmpty()) {
                    targets.addAll(List.of("fmt", "spdlog", "nlohmann_json", "gtest", "benchmark", "catch2"));
                }
                for (String pkg : targets) {
                    if (sub.isCanceled()) {
                        break;
                    }
                    try {
                        ConanCommandResult res = cliService.listRemotePackagesQuiet(null, pkg + "/*", remote.getName(), sub.newChild(0));
                        if (res.isSuccess() && !res.stdout().isBlank()) {
                            List<String> vers = ConanUpdateService.parseConan2ListVersions(res.stdout(), pkg);
                            if (!vers.isEmpty()) {
                                repoPkgs.put(pkg, ConanVersionRange.sortVersionStringsDescending(vers));
                            }
                        }
                    } catch (Exception e) {
                        ConanCorePlugin.logWarning("Failed querying " + pkg + " on " + remote.getName(), e);
                    }
                }
            }

            byRepo.put(remote.getName(), repoPkgs);
            ConanCorePlugin core = ConanCorePlugin.getDefault();
            if (core != null) {
                core.fireOutput("[Catalog] " + remote.getName() + ": " + repoPkgs.size() + " package(s)", false);
            }
        }

        Map<String, PackageMetadata> metadata = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (snapshot.metadataByPackage() != null) {
            metadata.putAll(snapshot.metadataByPackage());
        }
        scanLocalCacheMetadata(resolveConanHome(), metadata);

        long now = System.currentTimeMillis();
        CatalogSnapshot updated = new CatalogSnapshot(now, byRepo, metadata);
        updateSnapshot(updated);
        return updated;
    }

    /**
     * Returns cached metadata for {@code packageName}, or fetches it on demand by inspecting
     * the recipe (from local cache first, or via {@code conan download --only-recipe} + {@code conan inspect})
     * and persisting it into the catalog snapshot.
     */
    public PackageMetadata fetchPackageMetadata(
            String packageName,
            String version,
            String preferredRemote,
            IProgressMonitor monitor) {
        if (packageName == null || packageName.isBlank()) {
            return PackageMetadata.empty();
        }
        String pkg = extractBarePackageName(packageName);
        PackageMetadata existing = snapshot.getMetadata(pkg);
        if (!existing.isEmpty() && !existing.description().isBlank()) {
            return existing;
        }

        String targetVer = (version != null && !version.isBlank())
                ? version.trim()
                : snapshot.getMergedVersionsForPackage(pkg).stream().findFirst().orElse("");
        if (targetVer.isEmpty()) {
            return existing;
        }
        String ref = pkg + "/" + targetVer;

        PackageMetadata fetched = inspectFromLocalCache(ref, monitor);
        if (fetched.isEmpty()) {
            List<String> candidateRemotes = new ArrayList<>();
            if (preferredRemote != null && !preferredRemote.isBlank() && !LOCAL_CACHE_REPO.equals(preferredRemote)) {
                candidateRemotes.add(preferredRemote);
            }
            for (ConanRemote r : collectEnabledRemotes()) {
                if (!candidateRemotes.contains(r.getName())) {
                    candidateRemotes.add(r.getName());
                }
            }
            for (String remote : candidateRemotes) {
                if (monitor != null && monitor.isCanceled()) {
                    break;
                }
                try {
                    ConanCommandResult dl = cliService.downloadRecipeOnlyQuiet(ref, remote, monitor);
                    if (dl.isSuccess()) {
                        fetched = inspectFromLocalCache(ref, monitor);
                        if (!fetched.isEmpty()) {
                            break;
                        }
                    }
                } catch (Exception e) {
                    ConanCorePlugin.logWarning("Failed downloading recipe-only metadata for " + ref + " from " + remote, e);
                }
            }
        }

        if (!fetched.isEmpty()) {
            Map<String, PackageMetadata> updatedMeta = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            if (snapshot.metadataByPackage() != null) {
                updatedMeta.putAll(snapshot.metadataByPackage());
            }
            updatedMeta.put(pkg, fetched);
            CatalogSnapshot updated = new CatalogSnapshot(
                    snapshot.fetchedAtEpochMs() > 0L ? snapshot.fetchedAtEpochMs() : System.currentTimeMillis(),
                    snapshot.packagesByRepository(),
                    updatedMeta);
            updateSnapshotMetadataOnly(updated, pkg, fetched);
            return fetched;
        }
        return existing;
    }

    /**
     * Resolves the actual recipe file ({@code conanfile.py} or {@code conanfile.txt}) belonging to
     * {@code packageName}/{@code version} itself (never a consumer project that merely depends on it):
     * <ol>
     *   <li>Queries the local Conan cache via {@code conan cache path <pkg>/<version>}</li>
     *   <li>If not cached yet, downloads only the recipe ({@code conan download --only-recipe}) from
     *       {@code preferredRemotes} or enabled configured remotes and resolves its cache path</li>
     *   <li>Falls back to scanning {@code <CONAN_HOME>/p/&ast;/e/} for a matching {@code name} &amp; {@code version}</li>
     *   <li>Falls back to a workspace project whose own recipe defines {@code packageName}/{@code version}</li>
     * </ol>
     */
    public Optional<Path> resolvePackageRecipeFile(
            String packageName,
            String version,
            String preferredRemotes,
            IProgressMonitor monitor) {
        if (packageName == null || packageName.isBlank()) {
            return Optional.empty();
        }
        String pkg = extractBarePackageName(packageName);
        if (pkg.isEmpty()) {
            return Optional.empty();
        }
        String targetVer = (version != null && !version.isBlank())
                ? version.trim()
                : snapshot.getMergedVersionsForPackage(pkg).stream().findFirst().orElse("");

        if (!targetVer.isEmpty()) {
            String ref = pkg + "/" + targetVer;

            Optional<Path> cached = resolveCachedRecipePath(ref, monitor);
            if (cached.isPresent()) {
                return cached;
            }

            List<String> candidateRemotes = new ArrayList<>();
            if (preferredRemotes != null && !preferredRemotes.isBlank()) {
                for (String token : preferredRemotes.split(",")) {
                    String remote = token.trim();
                    if (!remote.isEmpty()
                            && !LOCAL_CACHE_REPO.equals(remote)
                            && !"(not cached)".equalsIgnoreCase(remote)
                            && !candidateRemotes.contains(remote)) {
                        candidateRemotes.add(remote);
                    }
                }
            }
            for (ConanRemote r : collectEnabledRemotes()) {
                if (!candidateRemotes.contains(r.getName())) {
                    candidateRemotes.add(r.getName());
                }
            }

            for (String remote : candidateRemotes) {
                if (monitor != null && monitor.isCanceled()) {
                    break;
                }
                try {
                    ConanCommandResult dl = cliService.downloadRecipeOnlyQuiet(ref, remote, monitor);
                    if (dl.isSuccess()) {
                        Optional<Path> downloaded = resolveCachedRecipePath(ref, monitor);
                        if (downloaded.isPresent()) {
                            return downloaded;
                        }
                    }
                } catch (Exception e) {
                    ConanCorePlugin.logWarning("Failed downloading recipe for " + ref + " from " + remote, e);
                }
            }
        }

        Optional<Path> scanned = findCachedRecipeInConanHome(resolveConanHome(), pkg, targetVer);
        if (scanned.isPresent()) {
            return scanned;
        }

        return findWorkspaceOwnedRecipeFile(pkg, targetVer);
    }

    private Optional<Path> resolveCachedRecipePath(String ref, IProgressMonitor monitor) {
        if (cliService == null || ref == null || ref.isBlank()) {
            return Optional.empty();
        }
        List<String> refsToTry = ref.contains("#")
                ? List.of(ref)
                : List.of(ref, ref + "#latest");
        for (String candidate : refsToTry) {
            try {
                ConanCommandResult pathRes = cliService.cachePathQuiet(candidate, monitor);
                if (pathRes.isSuccess() && !pathRes.stdout().isBlank()) {
                    Optional<Path> resolved = extractRecipePathFromCacheOutput(pathRes.stdout());
                    if (resolved.isPresent()) {
                        return resolved;
                    }
                }
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Failed resolving Conan cache path for " + candidate, e);
            }
        }
        return Optional.empty();
    }

    public static Optional<Path> extractRecipePathFromCacheOutput(String stdout) {
        if (stdout == null || stdout.isBlank()) {
            return Optional.empty();
        }
        for (String rawLine : stdout.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            try {
                Path candidate = Path.of(line);
                if (Files.isRegularFile(candidate)) {
                    return Optional.of(candidate);
                }
                if (Files.isDirectory(candidate)) {
                    Path py = candidate.resolve("conanfile.py");
                    if (Files.isRegularFile(py)) {
                        return Optional.of(py);
                    }
                    Path txt = candidate.resolve("conanfile.txt");
                    if (Files.isRegularFile(txt)) {
                        return Optional.of(txt);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return Optional.empty();
    }

    /**
     * Scans {@code <conanHome>/p/&ast;/e/} for a cached recipe whose {@code name} matches {@code packageName}
     * (and whose {@code version} matches {@code version} when provided). When multiple versions or
     * recipe revisions exist in the cache, selects the highest SemVer (breaking ties by newest
     * modification timestamp).
     */
    public static Optional<Path> findCachedRecipeInConanHome(Path conanHome, String packageName, String version) {
        if (conanHome == null || packageName == null || packageName.isBlank()) {
            return Optional.empty();
        }
        String targetVer = version != null ? version.trim() : "";
        ConanVersionRange range = targetVer.isEmpty() ? null : ConanVersionRange.parse(targetVer);
        if (range != null && range.isValid()) {
            return findBestMatchingCachedRecipeInConanHome(conanHome, packageName, range);
        }
        return findBestMatchingCachedRecipeInConanHome(conanHome, packageName, null, targetVer);
    }

    /**
     * Scans {@code <conanHome>/p/&ast;/e/} for all cached recipes matching {@code packageName} and
     * {@code range} (when non-null), returning the highest matching SemVer recipe (tie-broken by
     * newest file modification time, mirroring Conan 2's {@code #latest} resolution).
     */
    public static Optional<Path> findBestMatchingCachedRecipeInConanHome(
            Path conanHome,
            String packageName,
            ConanVersionRange range) {
        return findBestMatchingCachedRecipeInConanHome(conanHome, packageName, range, "");
    }

    private static Optional<Path> findBestMatchingCachedRecipeInConanHome(
            Path conanHome,
            String packageName,
            ConanVersionRange range,
            String exactVersionString) {
        if (conanHome == null || packageName == null || packageName.isBlank()) {
            return Optional.empty();
        }
        Path pkgsDir = conanHome.resolve("p");
        if (!Files.isDirectory(pkgsDir)) {
            return Optional.empty();
        }
        String targetPkg = packageName.trim();
        Path bestPath = null;
        SemVer bestSemVer = null;
        long bestMtime = Long.MIN_VALUE;

        try (Stream<Path> dirs = Files.list(pkgsDir)) {
            for (Path entry : dirs.toList()) {
                Path recipe = entry.resolve("e").resolve("conanfile.py");
                if (!Files.isRegularFile(recipe)) {
                    continue;
                }
                try {
                    String content = Files.readString(recipe, StandardCharsets.UTF_8);
                    String name = extractPythonStringField(content, "name");
                    if (!targetPkg.equalsIgnoreCase(name)) {
                        continue;
                    }
                    String recipeVer = extractPythonStringField(content, "version");
                    SemVer parsedVer = SemVer.parse(recipeVer);

                    if (exactVersionString != null && !exactVersionString.isEmpty()) {
                        if (!exactVersionString.equals(recipeVer)) {
                            continue;
                        }
                    } else if (range != null && range.isValid()) {
                        if (parsedVer != null) {
                            if (!range.matches(parsedVer)) {
                                continue;
                            }
                        } else if (!range.getRaw().equals(recipeVer)) {
                            continue;
                        }
                    }

                    long mtime = Files.getLastModifiedTime(recipe).toMillis();
                    boolean isBetter = false;
                    if (bestPath == null) {
                        isBetter = true;
                    } else if (parsedVer != null && bestSemVer != null) {
                        int cmp = parsedVer.compareTo(bestSemVer);
                        isBetter = cmp > 0 || (cmp == 0 && mtime > bestMtime);
                    } else if (parsedVer != null) {
                        isBetter = true;
                    } else if (bestSemVer == null && mtime > bestMtime) {
                        isBetter = true;
                    }

                    if (isBetter) {
                        bestPath = recipe;
                        bestSemVer = parsedVer;
                        bestMtime = mtime;
                    }
                } catch (IOException ignored) {
                }
            }
        } catch (IOException ignored) {
        }
        return Optional.ofNullable(bestPath);
    }

    private Optional<Path> findWorkspaceOwnedRecipeFile(String packageName, String version) {
        if (workspaceManager == null || packageName == null || packageName.isBlank()) {
            return Optional.empty();
        }
        String targetVer = version != null ? version.trim() : "";
        for (ConanProjectModel model : workspaceManager.getAllModels()) {
            if (model == null || model.getRecipeFile() == null || !model.getRecipeFile().exists()
                    || model.getRecipeFile().getLocation() == null) {
                continue;
            }
            ConanRecipeInfo info = model.getRecipeInfo();
            String ownName = (info != null && info.packageName() != null && !info.packageName().isBlank())
                    ? info.packageName()
                    : model.getProject().getName();
            if (!packageName.equalsIgnoreCase(ownName)) {
                continue;
            }
            String ownVer = (info != null && info.packageVersion() != null) ? info.packageVersion().trim() : "";
            if (targetVer.isEmpty() || targetVer.equals(ownVer)) {
                return Optional.of(model.getRecipeFile().getLocation().toFile().toPath());
            }
        }
        return Optional.empty();
    }

    private PackageMetadata inspectFromLocalCache(String ref, IProgressMonitor monitor) {
        try {
            ConanCommandResult pathRes = cliService.cachePathQuiet(ref, monitor);
            if (!pathRes.isSuccess() || pathRes.stdout().isBlank()) {
                return PackageMetadata.empty();
            }
            String firstLine = pathRes.stdout().lines().map(String::trim).filter(l -> !l.isEmpty()).findFirst().orElse("");
            if (firstLine.isEmpty()) {
                return PackageMetadata.empty();
            }
            Path exportDir = Path.of(firstLine);
            Path conanfile = Files.isDirectory(exportDir) ? exportDir.resolve("conanfile.py") : exportDir;
            if (Files.isRegularFile(conanfile)) {
                String content = Files.readString(conanfile, StandardCharsets.UTF_8);
                PackageMetadata fast = parseConanfilePyMetadata(content);
                if (!fast.description().isBlank()) {
                    return fast;
                }
            }
            ConanCommandResult inspectRes = cliService.inspectRecipeQuiet(exportDir, monitor);
            if (inspectRes.isSuccess() && !inspectRes.stdout().isBlank()) {
                return parseConanInspectJson(inspectRes.stdout());
            }
        } catch (Exception e) {
            ConanCorePlugin.logWarning("Failed inspecting cached Conan recipe " + ref, e);
        }
        return PackageMetadata.empty();
    }

    private static Path resolveConanHome() {
        String pref = ConanPreferenceStore.getGlobalPreferences().get(ConanPreferenceConstants.PREF_CONAN_HOME, "");
        if (!pref.isBlank()) {
            return Path.of(pref.trim());
        }
        String env = System.getenv("CONAN_HOME");
        if (env != null && !env.isBlank()) {
            return Path.of(env.trim());
        }
        return Path.of(System.getProperty("user.home"), ".conan2");
    }

    /**
     * Fast pure-Java scan of locally cached recipes under {@code <CONAN_HOME>/p/&ast;/e/conanfile.py}
     * to immediately populate package descriptions, licenses, homepages, and topics.
     */
    public static void scanLocalCacheMetadata(Path conanHome, Map<String, PackageMetadata> target) {
        if (conanHome == null || target == null) {
            return;
        }
        Path pkgsDir = conanHome.resolve("p");
        if (!Files.isDirectory(pkgsDir)) {
            return;
        }
        try (Stream<Path> dirs = Files.list(pkgsDir)) {
            for (Path entry : dirs.toList()) {
                Path recipe = entry.resolve("e").resolve("conanfile.py");
                if (!Files.isRegularFile(recipe)) {
                    continue;
                }
                try {
                    String content = Files.readString(recipe, StandardCharsets.UTF_8);
                    String pkgName = extractPythonStringField(content, "name");
                    if (!pkgName.isBlank()) {
                        PackageMetadata meta = parseConanfilePyMetadata(content);
                        if (!meta.isEmpty()) {
                            target.putIfAbsent(pkgName, meta);
                        }
                    }
                } catch (IOException ignored) {
                }
            }
        } catch (IOException ignored) {
        }
    }

    public static PackageMetadata parseConanInspectJson(String json) {
        if (json == null || json.isBlank()) {
            return PackageMetadata.empty();
        }
        int start = json.indexOf('{');
        if (start < 0) {
            return PackageMetadata.empty();
        }
        Map<String, Object> obj = ConanJson.parseObject(json.substring(start));
        String description = ConanJson.asString(obj.get("description"), "").trim();
        Object licObj = obj.get("license");
        String license;
        if (licObj instanceof List<?> list) {
            license = list.stream().map(v -> ConanJson.asString(v, "").trim()).filter(s -> !s.isEmpty())
                    .reduce((a, b) -> a + ", " + b).orElse("");
        } else {
            license = ConanJson.asString(licObj, "").trim();
        }
        String homepage = ConanJson.asString(obj.get("homepage"), "").trim();
        String url = ConanJson.asString(obj.get("url"), "").trim();
        String pkgType = ConanJson.asString(obj.get("package_type"), "").trim();
        List<String> topics = new ArrayList<>();
        for (Object t : ConanJson.asArray(obj.get("topics"))) {
            String s = ConanJson.asString(t, "").trim();
            if (!s.isEmpty()) {
                topics.add(s);
            }
        }
        return new PackageMetadata(description, license, homepage, url, pkgType, topics);
    }

    public static PackageMetadata parseConanfilePyMetadata(String content) {
        if (content == null || content.isBlank()) {
            return PackageMetadata.empty();
        }
        String description = extractPythonStringField(content, "description");
        String license = extractPythonStringOrTupleField(content, "license");
        String homepage = extractPythonStringField(content, "homepage");
        String url = extractPythonStringField(content, "url");
        String pkgType = extractPythonStringField(content, "package_type");
        List<String> topics = extractPythonTupleStrings(content, "topics");
        return new PackageMetadata(description, license, homepage, url, pkgType, topics);
    }

    private static String extractPythonStringField(String content, String fieldName) {
        // 1. Parenthesized multiline string concatenation: description = (\n "part1 "\n "part2"\n)
        Pattern parenPat = Pattern.compile("(?m)^\\s*" + Pattern.quote(fieldName) + "\\s*=\\s*\\(([^)]*)\\)");
        Matcher pm = parenPat.matcher(content);
        if (pm.find()) {
            StringBuilder sb = new StringBuilder();
            Matcher qm = Pattern.compile("[\"']([^\"']*)[\"']").matcher(pm.group(1));
            while (qm.find()) {
                sb.append(qm.group(1));
            }
            String joined = sb.toString().replaceAll("\\s+", " ").trim();
            if (!joined.isEmpty()) {
                return joined;
            }
        }
        // 2. Single-line quoted string: description = "..." or '...'
        Pattern singlePat = Pattern.compile("(?m)^\\s*" + Pattern.quote(fieldName) + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");
        Matcher sm = singlePat.matcher(content);
        if (sm.find()) {
            String val = sm.group(1) != null ? sm.group(1) : sm.group(2);
            return val != null ? val.trim() : "";
        }
        return "";
    }

    private static String extractPythonStringOrTupleField(String content, String fieldName) {
        String single = extractPythonStringField(content, fieldName);
        if (!single.isEmpty()) {
            return single;
        }
        List<String> tuple = extractPythonTupleStrings(content, fieldName);
        return String.join(", ", tuple);
    }

    private static List<String> extractPythonTupleStrings(String content, String fieldName) {
        Pattern pat = Pattern.compile("(?m)^\\s*" + Pattern.quote(fieldName) + "\\s*=\\s*[\\(\\[]?([^\\n\\)\\]]*)[\\)\\]]?");
        Matcher m = pat.matcher(content);
        if (!m.find()) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        Matcher qm = Pattern.compile("[\"']([^\"']+)[\"']").matcher(m.group(1));
        while (qm.find()) {
            String v = qm.group(1).trim();
            if (!v.isEmpty()) {
                items.add(v);
            }
        }
        return items;
    }

    /**
     * Returns available versions for {@code packageName} from the cached catalog, or queries
     * configured Conan repositories on demand when {@code allowRemoteFetch} is true and the
     * package is not yet cached (throttled per package to avoid repeated remote calls while typing).
     */
    public List<String> getOrFetchPackageVersions(
            String packageName,
            boolean allowRemoteFetch,
            IProgressMonitor monitor) {
        if (packageName == null || packageName.isBlank()) {
            return List.of();
        }
        String pkg = extractBarePackageName(packageName);
        if (pkg.isEmpty()) {
            return List.of();
        }
        List<String> cached = snapshot.getMergedVersionsForPackage(pkg);
        if (!cached.isEmpty() || !allowRemoteFetch) {
            return cached;
        }
        long now = System.currentTimeMillis();
        Long lastAttempt = recentOnDemandLookups.get(pkg.toLowerCase());
        if (lastAttempt != null && (now - lastAttempt) < ON_DEMAND_COOLDOWN_MS) {
            return List.of();
        }
        recentOnDemandLookups.put(pkg.toLowerCase(), now);
        return queryAndCachePackageVersions(pkg, monitor);
    }

    public static String extractBarePackageName(String packageOrPattern) {
        if (packageOrPattern == null) {
            return "";
        }
        String trimmed = packageOrPattern.trim();
        int slash = trimmed.indexOf('/');
        return (slash >= 0 ? trimmed.substring(0, slash) : trimmed).trim();
    }

    public static String normalizeCatalogQueryPattern(String packageOrPattern) {
        if (packageOrPattern == null || packageOrPattern.isBlank()) {
            return "";
        }
        String trimmed = packageOrPattern.trim();
        int slash = trimmed.indexOf('/');
        if (slash > 0) {
            String pkg = trimmed.substring(0, slash).trim();
            return pkg.isEmpty() ? trimmed : pkg + "/*";
        }
        return trimmed + "/*";
    }

    /**
     * Queries remotes for a specific package or wildcard pattern (e.g. {@code fmt} or {@code boost*})
     * and merges the results into the live catalog snapshot.
     */
    public List<String> queryAndCachePackageVersions(String packageOrPattern, IProgressMonitor monitor) {
        if (packageOrPattern == null || packageOrPattern.isBlank()) {
            return List.of();
        }
        String trimmed = packageOrPattern.trim();
        String pattern = normalizeCatalogQueryPattern(trimmed);
        List<ConanRemote> remotes = collectEnabledRemotes();
        SubMonitor sub = SubMonitor.convert(monitor, "Searching Conan repositories for " + trimmed, Math.max(1, remotes.size() + 1));

        Map<String, Map<String, List<String>>> merged = deepCopy(snapshot.packagesByRepository());
        Set<String> foundForExactPkg = new LinkedHashSet<>();

        // Local cache
        try {
            ConanCommandResult localRes = cliService.listRemotePackagesQuiet(null, pattern, "", sub.split(1));
            if (localRes.isSuccess() && !localRes.stdout().isBlank()) {
                Map<String, Map<String, List<String>>> parsed = parseConan2CatalogJson(localRes.stdout(), LOCAL_CACHE_REPO);
                Map<String, List<String>> repoMap = merged.computeIfAbsent(LOCAL_CACHE_REPO, _ -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER));
                for (Map<String, List<String>> m : parsed.values()) {
                    mergePackages(repoMap, m);
                }
            }
        } catch (Exception ignored) {
        }

        for (ConanRemote remote : remotes) {
            if (sub.isCanceled()) {
                break;
            }
            try {
                ConanCommandResult res = cliService.listRemotePackagesQuiet(null, pattern, remote.getName(), sub.split(1));
                if (res.isSuccess() && !res.stdout().isBlank()) {
                    Map<String, Map<String, List<String>>> parsed = parseConan2CatalogJson(res.stdout(), remote.getName());
                    Map<String, List<String>> repoMap = merged.computeIfAbsent(remote.getName(), _ -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER));
                    for (Map<String, List<String>> m : parsed.values()) {
                        mergePackages(repoMap, m);
                    }
                }
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Failed searching " + pattern + " on " + remote.getName(), e);
            }
        }

        long ts = snapshot.fetchedAtEpochMs() > 0L ? snapshot.fetchedAtEpochMs() : System.currentTimeMillis();
        CatalogSnapshot updated = new CatalogSnapshot(ts, merged, snapshot.metadataByPackage());
        updateSnapshot(updated);

        String barePkg = extractBarePackageName(trimmed);
        foundForExactPkg.addAll(updated.getMergedVersionsForPackage(barePkg));
        return ConanVersionRange.sortVersionStringsDescending(new ArrayList<>(foundForExactPkg));
    }

    /**
     * Collects all Conan requirements declared across open workspace Conan projects
     * (including {@code test_package/} recipes), grouped by package name.
     */
    public Map<String, List<ProjectRequirementUsage>> collectWorkspaceUsages() {
        Map<String, List<ProjectRequirementUsage>> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (workspaceManager == null) {
            return result;
        }
        Map<String, List<String>> localCache = snapshot.packagesByRepository().getOrDefault(LOCAL_CACHE_REPO, Map.of());

        for (IProject project : workspaceManager.getConanProjects()) {
            if (project == null || !project.isOpen()) {
                continue;
            }
            for (IFile recipeFile : ConanWorkspaceManager.findAllRecipeFiles(project)) {
                ConanRecipeInfo info = ConanWorkspaceManager.parseRecipeFile(recipeFile);
                for (ConanRequirement req : info.requirements()) {
                    String installed = resolveInstalledVersionForRequirement(req, localCache.get(req.name()));
                    result.computeIfAbsent(req.name(), _ -> new ArrayList<>())
                            .add(new ProjectRequirementUsage(project, recipeFile, req, installed));
                }
            }
        }
        return result;
    }

    public static String resolveInstalledVersionForRequirement(ConanRequirement req, List<String> localCachedVersions) {
        if (req == null) {
            return null;
        }
        ConanVersionRange range = ConanVersionRange.parse(req.version());
        if (range.getFormatKind() == ConanVersionRange.FormatKind.EXACT) {
            return req.version();
        }
        if (localCachedVersions != null && !localCachedVersions.isEmpty()) {
            // Find highest matching version already in local cache
            for (SemVer sv : ConanVersionRange.sortVersionsDescending(localCachedVersions, false)) {
                if (range.matches(sv)) {
                    return sv.getRaw();
                }
            }
        }
        return null;
    }

    /**
     * Evaluates the workspace update status (Indication A: outside range, Indication B: in range)
     * for a package given its available versions and all workspace usages.
     */
    public static PackageWorkspaceStatus evaluatePackageWorkspaceStatus(
            List<String> availableVersions,
            List<ProjectRequirementUsage> usages) {
        if (usages == null || usages.isEmpty()) {
            List<SemVer> sorted = ConanVersionRange.sortVersionsDescending(availableVersions, false);
            String latest = sorted.isEmpty() ? null : sorted.get(0).getRaw();
            return new PackageWorkspaceStatus(
                    ConanVersionRange.UpdateIndication.UP_TO_DATE,
                    null,
                    latest,
                    List.of(),
                    List.of());
        }

        boolean anyInRange = false;
        boolean anyOutsideRange = false;
        String bestInRange = null;
        String bestOverall = null;
        Map<String, ConanVersionRange.VersionProposal> mergedProposals = new LinkedHashMap<>();

        for (ProjectRequirementUsage usage : usages) {
            ConanVersionRange range = ConanVersionRange.parse(usage.requirement().version());
            ConanVersionRange.EvaluationResult eval = range.evaluate(availableVersions, usage.installedVersion());
            if (eval.hasInRangeUpdate()) {
                anyInRange = true;
            }
            if (eval.hasOutsideRangeRelease()) {
                anyOutsideRange = true;
            }
            if (eval.latestInRange() != null) {
                if (bestInRange == null || compareSemVerStrings(eval.latestInRange(), bestInRange) > 0) {
                    bestInRange = eval.latestInRange();
                }
            }
            if (eval.latestOverall() != null) {
                if (bestOverall == null || compareSemVerStrings(eval.latestOverall(), bestOverall) > 0) {
                    bestOverall = eval.latestOverall();
                }
            }
            for (ConanVersionRange.VersionProposal p : eval.proposals()) {
                mergedProposals.putIfAbsent(p.versionSpec(), p);
            }
        }

        ConanVersionRange.UpdateIndication indication;
        if (anyInRange && anyOutsideRange) {
            indication = ConanVersionRange.UpdateIndication.BOTH_IN_AND_OUTSIDE_RANGE;
        } else if (anyInRange) {
            indication = ConanVersionRange.UpdateIndication.NEW_IN_RANGE;
        } else if (anyOutsideRange) {
            indication = ConanVersionRange.UpdateIndication.NEW_OUTSIDE_RANGE;
        } else {
            indication = ConanVersionRange.UpdateIndication.UP_TO_DATE;
        }

        return new PackageWorkspaceStatus(
                indication,
                bestInRange,
                bestOverall,
                usages,
                new ArrayList<>(mergedProposals.values()));
    }

    private static int compareSemVerStrings(String a, String b) {
        SemVer sa = SemVer.parse(a);
        SemVer sb = SemVer.parse(b);
        if (sa != null && sb != null) {
            return sa.compareTo(sb);
        }
        return a.compareTo(b);
    }

    /**
     * Parses Conan 2.x {@code conan list} JSON output into
     * {@code repositoryName -> (packageName -> sortedVersions)}.
     */
    public static Map<String, Map<String, List<String>>> parseConan2CatalogJson(String json, String fallbackRepoName) {
        Map<String, Map<String, List<String>>> result = new LinkedHashMap<>();
        if (json == null || json.isBlank()) {
            return result;
        }
        int start = json.indexOf('{');
        if (start < 0) {
            return result;
        }
        Map<String, Object> root = ConanJson.parseObject(json.substring(start));
        for (Map.Entry<String, Object> repoEntry : root.entrySet()) {
            String rawRepo = repoEntry.getKey();
            String repoName = ("Local Cache".equalsIgnoreCase(rawRepo) || rawRepo.isBlank())
                    ? (fallbackRepoName != null && !fallbackRepoName.isBlank() ? fallbackRepoName : LOCAL_CACHE_REPO)
                    : rawRepo;
            Map<String, Object> remoteObj = ConanJson.asObject(repoEntry.getValue());
            Map<String, Set<String>> pkgSets = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

            for (String refKey : remoteObj.keySet()) {
                if ("error".equals(refKey)) {
                    continue;
                }
                int slash = refKey.indexOf('/');
                if (slash <= 0 || slash >= refKey.length() - 1) {
                    continue;
                }
                String pkg = refKey.substring(0, slash).trim();
                String rest = refKey.substring(slash + 1).trim();
                int at = rest.indexOf('@');
                if (at >= 0) {
                    rest = rest.substring(0, at);
                }
                int hash = rest.indexOf('#');
                if (hash >= 0) {
                    rest = rest.substring(0, hash);
                }
                String ver = rest.trim();
                if (!pkg.isEmpty() && !ver.isEmpty()) {
                    pkgSets.computeIfAbsent(pkg, _ -> new LinkedHashSet<>()).add(ver);
                }
            }

            if (!pkgSets.isEmpty()) {
                Map<String, List<String>> sortedPkgs = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                for (Map.Entry<String, Set<String>> e : pkgSets.entrySet()) {
                    sortedPkgs.put(e.getKey(), ConanVersionRange.sortVersionStringsDescending(new ArrayList<>(e.getValue())));
                }
                result.put(repoName, sortedPkgs);
            }
        }
        return result;
    }

    public static String serializeSnapshot(CatalogSnapshot snap) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("fetchedAtEpochMs", snap.fetchedAtEpochMs());
        Map<String, Object> repos = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, List<String>>> repoEntry : snap.packagesByRepository().entrySet()) {
            Map<String, Object> pkgs = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> pkgEntry : repoEntry.getValue().entrySet()) {
                pkgs.put(pkgEntry.getKey(), pkgEntry.getValue());
            }
            repos.put(repoEntry.getKey(), pkgs);
        }
        root.put("repositories", repos);
        if (snap.metadataByPackage() != null && !snap.metadataByPackage().isEmpty()) {
            Map<String, Object> metaMap = new LinkedHashMap<>();
            for (Map.Entry<String, PackageMetadata> e : snap.metadataByPackage().entrySet()) {
                if (e.getValue() != null && !e.getValue().isEmpty()) {
                    metaMap.put(e.getKey(), e.getValue().toMap());
                }
            }
            root.put("metadata", metaMap);
        }
        return ConanJson.stringify(root);
    }

    public static CatalogSnapshot deserializeSnapshot(String json) {
        if (json == null || json.isBlank()) {
            return CatalogSnapshot.empty();
        }
        try {
            Map<String, Object> root = ConanJson.parseObject(json);
            long fetchedAt = root.get("fetchedAtEpochMs") instanceof Number n ? n.longValue() : 0L;
            Map<String, Object> reposObj = ConanJson.asObject(root.get("repositories"));
            Map<String, Map<String, List<String>>> byRepo = new LinkedHashMap<>();
            for (Map.Entry<String, Object> repoEntry : reposObj.entrySet()) {
                Map<String, Object> pkgsObj = ConanJson.asObject(repoEntry.getValue());
                Map<String, List<String>> pkgs = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                for (Map.Entry<String, Object> pkgEntry : pkgsObj.entrySet()) {
                    List<String> versions = new ArrayList<>();
                    for (Object v : ConanJson.asArray(pkgEntry.getValue())) {
                        String s = ConanJson.asString(v, "");
                        if (!s.isBlank()) {
                            versions.add(s);
                        }
                    }
                    if (!versions.isEmpty()) {
                        pkgs.put(pkgEntry.getKey(), ConanVersionRange.sortVersionStringsDescending(versions));
                    }
                }
                if (!pkgs.isEmpty() || !LOCAL_CACHE_REPO.equals(repoEntry.getKey())) {
                    byRepo.put(repoEntry.getKey(), pkgs);
                }
            }
            Map<String, PackageMetadata> metadata = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            Map<String, Object> metaObj = ConanJson.asObject(root.get("metadata"));
            for (Map.Entry<String, Object> me : metaObj.entrySet()) {
                PackageMetadata pm = PackageMetadata.fromMap(ConanJson.asObject(me.getValue()));
                if (!pm.isEmpty()) {
                    metadata.put(me.getKey(), pm);
                }
            }
            return new CatalogSnapshot(fetchedAt, byRepo, metadata);
        } catch (Exception e) {
            ConanCorePlugin.logWarning("Failed deserializing Conan package catalog snapshot", e);
            return CatalogSnapshot.empty();
        }
    }

    private void updateSnapshot(CatalogSnapshot updated) {
        this.snapshot = updated;
        persistSnapshot(updated);
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        prefs.putLong(ConanPreferenceConstants.PREF_CATALOG_LAST_REFRESH_MS, updated.fetchedAtEpochMs());
        ConanPreferenceStore.flush(prefs);
        for (ICatalogListener listener : listeners) {
            try {
                listener.onCatalogUpdated(updated);
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Catalog listener failed", e);
            }
        }
    }

    private void updateSnapshotMetadataOnly(CatalogSnapshot updated, String packageName, PackageMetadata metadata) {
        this.snapshot = updated;
        persistSnapshot(updated);
        for (ICatalogListener listener : listeners) {
            try {
                listener.onPackageMetadataUpdated(packageName, metadata);
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Catalog metadata listener failed", e);
            }
        }
    }

    private void loadPersistedSnapshot() {
        if (cacheFile == null || !Files.isRegularFile(cacheFile)) {
            return;
        }
        try {
            String json = Files.readString(cacheFile, StandardCharsets.UTF_8);
            CatalogSnapshot loaded = deserializeSnapshot(json);
            if (loaded != null) {
                this.snapshot = loaded;
            }
        } catch (IOException e) {
            ConanCorePlugin.logWarning("Failed reading persisted Conan package catalog", e);
        }
    }

    private void persistSnapshot(CatalogSnapshot snap) {
        if (cacheFile == null) {
            return;
        }
        try {
            Files.createDirectories(cacheFile.getParent());
            Files.writeString(cacheFile, serializeSnapshot(snap), StandardCharsets.UTF_8);
        } catch (IOException e) {
            ConanCorePlugin.logWarning("Failed persisting Conan package catalog", e);
        }
    }

    private List<ConanRemote> collectEnabledRemotes() {
        Map<String, ConanRemote> byName = new LinkedHashMap<>();
        for (ConanRemote r : remoteManager.getGlobalRemotes()) {
            if (r.isEnabled()) {
                byName.putIfAbsent(r.getName(), r);
            }
        }
        if (workspaceManager != null) {
            for (IProject project : workspaceManager.getConanProjects()) {
                for (ConanRemote r : remoteManager.getProjectRemotes(project)) {
                    if (r.isEnabled()) {
                        byName.putIfAbsent(r.getName(), r);
                    }
                }
            }
        }
        return new ArrayList<>(byName.values());
    }

    private Set<String> collectWorkspacePackageNames() {
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (workspaceManager == null) {
            return names;
        }
        for (IProject project : workspaceManager.getConanProjects()) {
            if (project == null || !project.isOpen()) {
                continue;
            }
            for (IFile recipeFile : ConanWorkspaceManager.findAllRecipeFiles(project)) {
                ConanRecipeInfo info = ConanWorkspaceManager.parseRecipeFile(recipeFile);
                for (ConanRequirement req : info.requirements()) {
                    if (req.name() != null && !req.name().isBlank()) {
                        names.add(req.name());
                    }
                }
            }
        }
        return names;
    }

    private static void mergePackages(Map<String, List<String>> target, Map<String, List<String>> additions) {
        for (Map.Entry<String, List<String>> entry : additions.entrySet()) {
            Set<String> combined = new LinkedHashSet<>(target.getOrDefault(entry.getKey(), Collections.emptyList()));
            combined.addAll(entry.getValue());
            target.put(entry.getKey(), ConanVersionRange.sortVersionStringsDescending(new ArrayList<>(combined)));
        }
    }

    private static Map<String, Map<String, List<String>>> deepCopy(Map<String, Map<String, List<String>>> source) {
        Map<String, Map<String, List<String>>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, List<String>>> e : source.entrySet()) {
            Map<String, List<String>> inner = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (Map.Entry<String, List<String>> pe : e.getValue().entrySet()) {
                inner.put(pe.getKey(), new ArrayList<>(pe.getValue()));
            }
            copy.put(e.getKey(), inner);
        }
        return copy;
    }
}
