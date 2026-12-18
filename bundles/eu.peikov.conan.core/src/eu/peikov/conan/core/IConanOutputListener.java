package eu.peikov.conan.core;

@FunctionalInterface
public interface IConanOutputListener {
    void onOutput(String line, boolean isError);
}
