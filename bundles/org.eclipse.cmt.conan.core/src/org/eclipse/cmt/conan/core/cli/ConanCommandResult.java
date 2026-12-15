package org.eclipse.cmt.conan.core.cli;

import java.time.Duration;
import java.util.List;

public record ConanCommandResult(
        int exitCode,
        String stdout,
        String stderr,
        List<String> command,
        Duration duration) {

    public boolean isSuccess() {
        return exitCode == 0;
    }

    public String combinedOutput() {
        if (stderr == null || stderr.isBlank()) {
            return stdout == null ? "" : stdout;
        }
        if (stdout == null || stdout.isBlank()) {
            return stderr;
        }
        return stdout + "\n" + stderr;
    }
}
