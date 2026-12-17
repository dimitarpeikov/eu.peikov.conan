package org.eclipse.cmt.conan.core.updates;

import java.util.List;

import org.eclipse.cmt.conan.core.model.ConanRequirement;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;

public record ConanPackageUpdate(
        IProject project,
        IFile recipeFile,
        ConanRequirement requirement,
        String currentVersion,
        String latestVersion,
        String latestInRangeVersion,
        List<String> availableVersions,
        String sourceRemote,
        SemVer.ChangeType changeType,
        ConanVersionRange.UpdateIndication indication) {

    public ConanPackageUpdate(
            IProject project,
            IFile recipeFile,
            ConanRequirement requirement,
            String currentVersion,
            String latestVersion,
            List<String> availableVersions,
            String sourceRemote,
            SemVer.ChangeType changeType) {
        this(project, recipeFile, requirement, currentVersion, latestVersion, null,
                availableVersions, sourceRemote, changeType, ConanVersionRange.UpdateIndication.NEW_OUTSIDE_RANGE);
    }
}
