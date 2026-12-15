package org.eclipse.cmt.conan.core.extensions;

import java.nio.file.Path;

import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IProgressMonitor;

/**
 * Extension hook invoked by the Conan builder after conan install succeeds,
 * allowing build systems (CMake, Meson, CDT Managed Build, etc.) to consume generated toolchain/deps files.
 */
public interface IConanBuildIntegration {

    String getName();

    boolean supports(IProject project, Path outputDirectory);

    void apply(IProject project, Path outputDirectory, ConanCommandResult installResult, IProgressMonitor monitor);
}
