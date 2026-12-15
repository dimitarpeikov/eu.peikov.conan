package org.eclipse.cmt.conan.core.model;

import java.util.List;

public record ConanRecipeInfo(
        String fileName,
        String packageName,
        String packageVersion,
        List<ConanRequirement> requirements,
        List<String> generators,
        String layout) {

    public boolean isPythonRecipe() {
        return "conanfile.py".equals(fileName);
    }
}
