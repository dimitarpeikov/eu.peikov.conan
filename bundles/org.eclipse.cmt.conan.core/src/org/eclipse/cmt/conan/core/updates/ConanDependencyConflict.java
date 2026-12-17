package org.eclipse.cmt.conan.core.updates;

import java.util.List;
import java.util.stream.Collectors;

import org.eclipse.cmt.conan.core.model.ConanRequirement;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;

/**
 * Represents a dependency version incompatibility detected within a project's direct and
 * transitive Conan dependency graph (for example, {@code ar_classic_canif} requiring
 * {@code fmt/[<13.0>=12.2]} while its dependency {@code ar_classic_canif_config} pins
 * {@code fmt/11.0.2}).
 */
public record ConanDependencyConflict(
        IProject rootProject,
        String rootProjectName,
        String packageName,
        Kind kind,
        List<ConstraintSource> constraints,
        String suggestedVersionSpec,
        String summary) {

    public enum Kind {
        /** Two or more recipes in the dependency graph declare incompatible version constraints. */
        VERSION_CONFLICT,
        /** Workspace recipes are compatible, but the package cached in local Conan cache still declares a conflicting requirement. */
        CACHE_STALE_CONFLICT
    }

    public record ConstraintSource(
            IProject project,
            IFile recipeFile,
            ConanRequirement requirement,
            String ownerName,
            String ownerVersion,
            String versionSpec,
            boolean fromLocalCache,
            List<String> dependencyPath) {

        public String displayOwner() {
            String base = (ownerVersion != null && !ownerVersion.isBlank())
                    ? ownerName + "/" + ownerVersion
                    : ownerName;
            return fromLocalCache ? base + " (cached)" : base;
        }

        public String displayConstraint() {
            if (dependencyPath != null && dependencyPath.size() > 2) {
                String chain = String.join(" -> ", dependencyPath);
                return displayOwner() + ": " + versionSpec + " [" + chain + "]";
            }
            return displayOwner() + ": " + versionSpec;
        }

        public boolean isEditableWorkspaceRecipe() {
            return !fromLocalCache && recipeFile != null && recipeFile.exists() && requirement != null;
        }
    }

    public String formatConstraintsSummary() {
        if (constraints == null || constraints.isEmpty()) {
            return "";
        }
        return constraints.stream()
                .map(ConstraintSource::displayConstraint)
                .collect(Collectors.joining("  vs  "));
    }

    public String formatKindLabel() {
        return switch (kind) {
            case VERSION_CONFLICT -> "VERSION CONFLICT";
            case CACHE_STALE_CONFLICT -> "CACHE STALE";
        };
    }

    /**
     * Returns all editable workspace constraint sources that differ from {@code suggestedVersionSpec}.
     */
    public List<ConstraintSource> getOutdatedWorkspaceConstraints() {
        if (constraints == null || suggestedVersionSpec == null || suggestedVersionSpec.isBlank()) {
            return List.of();
        }
        return constraints.stream()
                .filter(ConstraintSource::isEditableWorkspaceRecipe)
                .filter(c -> !suggestedVersionSpec.equals(c.versionSpec()))
                .toList();
    }
}
