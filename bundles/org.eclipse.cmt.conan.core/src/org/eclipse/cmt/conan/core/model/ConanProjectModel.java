package org.eclipse.cmt.conan.core.model;

import java.util.List;

import org.eclipse.cmt.conan.core.env.PythonEnvironment;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.remote.ConanRemote;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;

public final class ConanProjectModel {

    private final IProject project;
    private final IFile recipeFile;
    private final ConanRecipeInfo recipeInfo;
    private final ConanDependencyNode dependencyRoot;
    private final ConanProjectConfig config;
    private final PythonEnvironment activeEnvironment;
    private final List<ConanRemote> remotes;
    private final boolean graphResolvedFromCli;

    public ConanProjectModel(
            IProject project,
            IFile recipeFile,
            ConanRecipeInfo recipeInfo,
            ConanDependencyNode dependencyRoot,
            ConanProjectConfig config,
            PythonEnvironment activeEnvironment,
            List<ConanRemote> remotes,
            boolean graphResolvedFromCli) {
        this.project = project;
        this.recipeFile = recipeFile;
        this.recipeInfo = recipeInfo;
        this.dependencyRoot = dependencyRoot;
        this.config = config;
        this.activeEnvironment = activeEnvironment;
        this.remotes = remotes != null ? remotes : List.of();
        this.graphResolvedFromCli = graphResolvedFromCli;
    }

    public IProject getProject() {
        return project;
    }

    public IFile getRecipeFile() {
        return recipeFile;
    }

    public ConanRecipeInfo getRecipeInfo() {
        return recipeInfo;
    }

    public ConanDependencyNode getDependencyRoot() {
        return dependencyRoot;
    }

    public ConanProjectConfig getConfig() {
        return config;
    }

    public PythonEnvironment getActiveEnvironment() {
        return activeEnvironment;
    }

    public List<ConanRemote> getRemotes() {
        return remotes;
    }

    public boolean isGraphResolvedFromCli() {
        return graphResolvedFromCli;
    }

    public String getPackageIdentifier() {
        if (recipeInfo != null && !recipeInfo.packageName().isBlank()) {
            String ver = recipeInfo.packageVersion().isBlank() ? "0.1.0" : recipeInfo.packageVersion();
            return recipeInfo.packageName() + "/" + ver;
        }
        return project.getName() + "/0.1.0";
    }
}
