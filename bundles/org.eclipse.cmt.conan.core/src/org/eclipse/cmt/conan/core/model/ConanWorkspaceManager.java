package org.eclipse.cmt.conan.core.model;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCliService;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.cli.ConanInstallOptions;
import org.eclipse.cmt.conan.core.env.PythonEnvironment;
import org.eclipse.cmt.conan.core.env.PythonVenvManager;
import org.eclipse.cmt.conan.core.json.ConanJson;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.profile.ConanProfileManager;
import org.eclipse.cmt.conan.core.remote.ConanRemote;
import org.eclipse.cmt.conan.core.remote.ConanRemoteManager;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResourceChangeEvent;
import org.eclipse.core.resources.IResourceChangeListener;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;

/**
 * Tracks all Conan projects in the Eclipse workspace and resolves their dependency trees.
 * Makes workspace projects and dependency trees accessible to configuration pages, views, and editors.
 */
public class ConanWorkspaceManager {

    private final ConanCliService cliService;
    private final PythonVenvManager venvManager;
    private final ConanProfileManager profileManager;
    private final ConanRemoteManager remoteManager;

    private final Map<String, ConanProjectModel> models = new ConcurrentHashMap<>();
    private final List<IConanWorkspaceListener> listeners = new CopyOnWriteArrayList<>();
    private final IResourceChangeListener resourceListener;

    public ConanWorkspaceManager(
            ConanCliService cliService,
            PythonVenvManager venvManager,
            ConanProfileManager profileManager,
            ConanRemoteManager remoteManager) {
        this.cliService = cliService;
        this.venvManager = venvManager;
        this.profileManager = profileManager;
        this.remoteManager = remoteManager;

        this.resourceListener = event -> {
            if (event.getType() == IResourceChangeEvent.POST_CHANGE) {
                refreshLight();
            }
        };
        try {
            IWorkspace workspace = ResourcesPlugin.getWorkspace();
            workspace.addResourceChangeListener(resourceListener, IResourceChangeEvent.POST_CHANGE);
        } catch (Exception ignored) {
            // Headless unit test without workspace
        }
    }

    public void dispose() {
        try {
            ResourcesPlugin.getWorkspace().removeResourceChangeListener(resourceListener);
        } catch (Exception ignored) {
        }
        listeners.clear();
        models.clear();
    }

    public void addListener(IConanWorkspaceListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public void removeListener(IConanWorkspaceListener listener) {
        listeners.remove(listener);
    }

    public List<IProject> getConanProjects() {
        List<IProject> result = new ArrayList<>();
        try {
            for (IProject project : ResourcesPlugin.getWorkspace().getRoot().getProjects()) {
                if (isConanProject(project)) {
                    result.add(project);
                }
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    public static boolean isConanProject(IProject project) {
        if (project == null || !project.isOpen()) {
            return false;
        }
        try {
            if (project.hasNature(ConanCorePlugin.CONAN_NATURE_ID)) {
                return true;
            }
        } catch (CoreException ignored) {
        }
        return findRecipeFile(project) != null;
    }

    public static IFile findRecipeFile(IProject project) {
        if (project == null || !project.isOpen()) {
            return null;
        }
        IFile py = project.getFile("conanfile.py");
        if (py.exists()) {
            return py;
        }
        IFile txt = project.getFile("conanfile.txt");
        if (txt.exists()) {
            return txt;
        }
        return null;
    }

    /**
     * Locates the sub-project recipe under {@code test_package/} (preferring {@code conanfile.py}).
     */
    public static IFile findTestPackageRecipeFile(IProject project) {
        if (project == null || !project.isOpen()) {
            return null;
        }
        IFile py = project.getFile("test_package/conanfile.py");
        if (py.exists()) {
            return py;
        }
        IFile txt = project.getFile("test_package/conanfile.txt");
        if (txt.exists()) {
            return txt;
        }
        return null;
    }

    /**
     * Returns all Conan recipes in the project: the main recipe and, when present,
     * the {@code test_package/} sub-project recipe.
     */
    public static List<IFile> findAllRecipeFiles(IProject project) {
        List<IFile> recipes = new ArrayList<>();
        IFile mainRecipe = findRecipeFile(project);
        if (mainRecipe != null) {
            recipes.add(mainRecipe);
        }
        IFile testPkgRecipe = findTestPackageRecipeFile(project);
        if (testPkgRecipe != null) {
            recipes.add(testPkgRecipe);
        }
        return recipes;
    }

    public static boolean isTestPackageRecipe(IFile recipeFile) {
        if (recipeFile == null || recipeFile.getProjectRelativePath() == null) {
            return false;
        }
        String rel = recipeFile.getProjectRelativePath().toString();
        return rel.startsWith("test_package/");
    }

    public static ConanRecipeInfo parseRecipeFile(IFile recipeFile) {
        if (recipeFile == null || !recipeFile.exists()) {
            return new ConanRecipeInfo("", "", "", List.of(), List.of(), "");
        }
        try (InputStream in = recipeFile.getContents()) {
            String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return ConanRecipeParser.parse(recipeFile.getName(), content);
        } catch (IOException | CoreException e) {
            ConanCorePlugin.logWarning("Failed reading recipe " + recipeFile.getFullPath(), e);
            return new ConanRecipeInfo(recipeFile.getName(), "", "", List.of(), List.of(), "");
        }
    }

    public List<ConanProjectModel> getAllModels() {
        if (models.isEmpty()) {
            refreshLight();
        }
        return new ArrayList<>(models.values());
    }

    public ConanProjectModel getModel(IProject project) {
        if (project == null) {
            return null;
        }
        return models.computeIfAbsent(project.getName(), k -> buildLightModel(project));
    }

    /**
     * Fast refresh using parsed recipes (no external CLI invocation).
     */
    public void refreshLight() {
        Set<String> seen = new HashSet<>();
        for (IProject project : getConanProjects()) {
            seen.add(project.getName());
            ConanProjectModel existing = models.get(project.getName());
            ConanProjectModel updated = buildLightModel(project);
            if (existing != null && existing.isGraphResolvedFromCli()) {
                // Keep resolved graph if recipe hasn't changed, otherwise overwrite
                models.put(project.getName(), updated);
            } else {
                models.put(project.getName(), updated);
            }
        }
        models.keySet().removeIf(k -> !seen.contains(k));
        fireChanged();
    }

    /**
     * Full dependency tree resolution via Conan 2.x CLI (`conan graph info . --format=json`).
     */
    public ConanProjectModel resolveDependencyGraph(IProject project, IProgressMonitor monitor) {
        ConanProjectModel light = buildLightModel(project);
        if (project == null || project.getLocation() == null || light.getRecipeFile() == null) {
            return light;
        }
        try {
            Path dir = project.getLocation().toFile().toPath();
            ConanInstallOptions opts = ConanInstallOptions.fromConfig(light.getConfig());
            ConanCommandResult result = cliService.graphInfo(project, dir, opts, monitor);
            if (result.isSuccess() && !result.stdout().isBlank()) {
                ConanDependencyNode root = parseConan2GraphJson(result.stdout(), project.getName());
                if (root != null) {
                    ConanProjectModel full = new ConanProjectModel(
                            project,
                            light.getRecipeFile(),
                            light.getRecipeInfo(),
                            root,
                            light.getConfig(),
                            light.getActiveEnvironment(),
                            light.getRemotes(),
                            true);
                    models.put(project.getName(), full);
                    fireChanged();
                    return full;
                }
            }
        } catch (Exception e) {
            ConanCorePlugin.logWarning("Conan graph info failed for " + project.getName() + "; falling back to recipe parse", e);
        }
        models.put(project.getName(), light);
        fireChanged();
        return light;
    }

    public ConanProjectModel buildLightModel(IProject project) {
        IFile recipeFile = findRecipeFile(project);
        ConanRecipeInfo recipeInfo = parseRecipeFile(recipeFile);

        ConanDependencyNode root = new ConanDependencyNode(
                "0",
                recipeInfo.packageName().isBlank() ? project.getName() : recipeInfo.packageName() + "/" + recipeInfo.packageVersion(),
                recipeInfo.packageName().isBlank() ? project.getName() : recipeInfo.packageName(),
                recipeInfo.packageVersion(),
                "host",
                "workspace");

        for (int i = 0; i < recipeInfo.requirements().size(); i++) {
            ConanRequirement req = recipeInfo.requirements().get(i);
            String ctx = req.kind() == ConanRequirement.Kind.TOOL_REQUIRES ? "build" : "host";
            root.addChild(new ConanDependencyNode(
                    String.valueOf(i + 1),
                    req.fullReference(),
                    req.name(),
                    req.version(),
                    ctx,
                    "declared"));
        }

        IFile testPkgRecipe = findTestPackageRecipeFile(project);
        if (testPkgRecipe != null) {
            ConanRecipeInfo testInfo = parseRecipeFile(testPkgRecipe);
            if (!testInfo.requirements().isEmpty()) {
                ConanDependencyNode testNode = new ConanDependencyNode(
                        "test_package",
                        "test_package/" + testPkgRecipe.getName(),
                        "test_package",
                        "",
                        "test",
                        "subproject");
                for (int i = 0; i < testInfo.requirements().size(); i++) {
                    ConanRequirement req = testInfo.requirements().get(i);
                    String ctx = req.kind() == ConanRequirement.Kind.TOOL_REQUIRES ? "build" : "test";
                    testNode.addChild(new ConanDependencyNode(
                            "tp-" + (i + 1),
                            req.fullReference(),
                            req.name(),
                            req.version(),
                            ctx,
                            "declared"));
                }
                root.addChild(testNode);
            }
        }

        ConanProjectConfig config = ConanPreferenceStore.loadProjectConfig(project);
        PythonEnvironment activeEnv = venvManager.getActiveEnvironment(project).orElse(null);
        List<ConanRemote> remotes = remoteManager.getProjectRemotes(project);

        return new ConanProjectModel(project, recipeFile, recipeInfo, root, config, activeEnv, remotes, false);
    }

    /**
     * Parses Conan 2.x `conan graph info . --format=json` JSON into a dependency tree.
     */
    public static ConanDependencyNode parseConan2GraphJson(String json, String fallbackProjectName) {
        int jsonStart = json.indexOf('{');
        if (jsonStart < 0) {
            return null;
        }
        Map<String, Object> rootObj = ConanJson.parseObject(json.substring(jsonStart));
        Map<String, Object> graph = ConanJson.asObject(rootObj.get("graph"));
        Map<String, Object> nodesMap = ConanJson.asObject(graph.get("nodes"));
        if (nodesMap.isEmpty()) {
            return null;
        }

        Map<String, Map<String, Object>> rawNodes = new HashMap<>();
        for (Map.Entry<String, Object> entry : nodesMap.entrySet()) {
            rawNodes.put(entry.getKey(), ConanJson.asObject(entry.getValue()));
        }

        return buildTreeNode("0", rawNodes, new HashSet<>(), fallbackProjectName);
    }

    private static ConanDependencyNode buildTreeNode(
            String nodeId,
            Map<String, Map<String, Object>> rawNodes,
            Set<String> visitedPath,
            String fallbackName) {
        Map<String, Object> raw = rawNodes.get(nodeId);
        if (raw == null) {
            return null;
        }
        String ref = ConanJson.asString(raw.get("ref"), "");
        String name = ConanJson.asString(raw.get("name"), "");
        String version = ConanJson.asString(raw.get("version"), "");
        if (name.isBlank() && !ref.isBlank() && ref.contains("/")) {
            int slash = ref.indexOf('/');
            name = ref.substring(0, slash);
            String rest = ref.substring(slash + 1);
            int hash = rest.indexOf('#');
            version = hash >= 0 ? rest.substring(0, hash) : rest;
        }
        if (name.isBlank()) {
            name = fallbackName;
        }
        String context = ConanJson.asString(raw.get("context"), "host");
        String binary = ConanJson.asString(raw.get("binary"), "");

        ConanDependencyNode node = new ConanDependencyNode(nodeId, ref, name, version, context, binary);
        if (!visitedPath.add(nodeId)) {
            return node;
        }

        Map<String, Object> deps = ConanJson.asObject(raw.get("dependencies"));
        for (String depId : deps.keySet()) {
            ConanDependencyNode child = buildTreeNode(depId, rawNodes, new HashSet<>(visitedPath), depId);
            if (child != null) {
                node.addChild(child);
            }
        }
        return node;
    }

    public ConanProfileManager getProfileManager() {
        return profileManager;
    }

    private void fireChanged() {
        for (IConanWorkspaceListener listener : listeners) {
            try {
                listener.onWorkspaceModelsChanged();
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Workspace listener failed", e);
            }
        }
    }
}
