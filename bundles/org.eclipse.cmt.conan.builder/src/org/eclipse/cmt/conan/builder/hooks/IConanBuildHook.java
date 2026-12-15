package org.eclipse.cmt.conan.builder.hooks;

import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.cli.ConanInstallOptions;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IProgressMonitor;

/**
 * Extension point interface allowing plugins to hook into the Conan builder lifecycle.
 */
public interface IConanBuildHook {

    default void preInstall(IProject project, ConanInstallOptions options, IProgressMonitor monitor) {
    }

    default void postInstall(IProject project, ConanCommandResult result, IProgressMonitor monitor) {
    }

    default void onBuildError(IProject project, Throwable error, IProgressMonitor monitor) {
    }
}
