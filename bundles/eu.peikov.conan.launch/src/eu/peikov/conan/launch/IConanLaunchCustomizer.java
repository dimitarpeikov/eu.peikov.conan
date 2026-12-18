package eu.peikov.conan.launch;

import java.util.List;

import eu.peikov.conan.core.target.BuildTarget;
import org.eclipse.core.resources.IProject;

/**
 * Extension hook allowing external plugins to customize remote launch commands or GDB init scripts.
 */
public interface IConanLaunchCustomizer {

    default void customizeRemoteRunCommand(IProject project, BuildTarget target, List<String> command) {
    }

    default void customizeGdbInitCommands(IProject project, BuildTarget target, List<String> gdbCommands) {
    }
}
