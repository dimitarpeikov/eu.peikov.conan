package org.eclipse.cmt.conan.core.model;

@FunctionalInterface
public interface IConanWorkspaceListener {
    void onWorkspaceModelsChanged();
}
