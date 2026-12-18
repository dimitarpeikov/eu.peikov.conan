package eu.peikov.conan.core.model;

@FunctionalInterface
public interface IConanWorkspaceListener {
    void onWorkspaceModelsChanged();
}
