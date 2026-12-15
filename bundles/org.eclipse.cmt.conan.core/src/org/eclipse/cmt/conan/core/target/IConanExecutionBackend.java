package org.eclipse.cmt.conan.core.target;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.core.runtime.IProgressMonitor;

/**
 * Extension point interface for custom local/remote execution backends (e.g., OpenSSH, Eclipse Remote, Docker/Podman).
 */
public interface IConanExecutionBackend {

    boolean supports(BuildTarget target);

    ConanCommandResult execute(
            BuildTarget target,
            String workingDirectory,
            List<String> command,
            Map<String, String> environment,
            IProgressMonitor monitor) throws IOException;

    void syncProjectToTarget(
            BuildTarget target,
            Path localProjectDir,
            String remoteProjectDir,
            IProgressMonitor monitor) throws IOException;
}
