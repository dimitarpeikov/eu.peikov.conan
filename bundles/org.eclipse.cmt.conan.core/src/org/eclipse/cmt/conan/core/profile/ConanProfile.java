package org.eclipse.cmt.conan.core.profile;

import java.nio.file.Path;

public final class ConanProfile {

    public enum Scope {
        GLOBAL,
        PROJECT
    }

    private final String name;
    private final Scope scope;
    private final Path filePath;
    private String content;

    public ConanProfile(String name, Scope scope, Path filePath, String content) {
        this.name = name;
        this.scope = scope;
        this.filePath = filePath;
        this.content = content != null ? content : "";
    }

    public String getName() {
        return name;
    }

    public Scope getScope() {
        return scope;
    }

    public Path getFilePath() {
        return filePath;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content != null ? content : "";
    }

    /**
     * Returns the identifier to pass to Conan CLI (-pr:h / -pr:b):
     * name for global profiles, absolute path for project-local profiles.
     */
    public String getCliReference() {
        return scope == Scope.PROJECT && filePath != null ? filePath.toAbsolutePath().toString() : name;
    }

    @Override
    public String toString() {
        return scope == Scope.PROJECT ? name + " [project]" : name;
    }
}
