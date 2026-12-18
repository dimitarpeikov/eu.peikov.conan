package eu.peikov.conan.core.env;

import java.util.List;

/**
 * Extension point interface for contributing Python / virtual environment discovery
 * (e.g., PyDev, Conda, Poetry, or custom enterprise toolchains).
 */
public interface IPythonEnvironmentProvider {
    List<PythonEnvironment> discoverEnvironments();
}
